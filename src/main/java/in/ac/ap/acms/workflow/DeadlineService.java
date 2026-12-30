package in.ac.ap.acms.workflow;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.registration.FieldReader;
import in.ac.ap.acms.registration.InvalidForm;
import in.ac.ap.acms.workflow.NotificationService.Code;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Types;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Due dates: reminders before them, one escalation after them, and what a supervisor can do about it.
 * Only dates set in this workflow count, so the old demo cases stay silent. The rules are in docs/decisions.md.
 */
@Service
public class DeadlineService {
    private static final Logger log = LoggerFactory.getLogger(DeadlineService.class);
    /** The officer's own due date, a step of the investigation, or a task. */
    static final String OFFICER = "officer", TASK = "task", MANUAL = "manual";
    private static final int REGISTER_AGAIN_DAYS = 3;

    record Deadline(String code, UUID taskId, LocalDate dueOn, int remindDays, List<UUID> responsible) {
        String key(UUID caseId) {
            return code + ":" + (taskId == null ? caseId : taskId) + ":" + dueOn;
        }
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final CaseAccess access;
    private final AssignmentService assignment;
    private final WorkflowService workflow;
    private final NotificationService notifications;
    private final AuditLog audit;
    private final Clock clock;

    DeadlineService(NamedParameterJdbcTemplate jdbc, TransactionTemplate transaction, CaseAccess access, AssignmentService assignment, WorkflowService workflow, NotificationService notifications, AuditLog audit, Clock clock) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.access = access;
        this.assignment = assignment;
        this.workflow = workflow;
        this.notifications = notifications;
        this.audit = audit;
        this.clock = clock;
    }

    // ---------- The check ----------

    /** Every case in its own transaction, so one that fails does not stop the others. Safe to run at any time and twice at once. */
    public void checkAll() {
        List<UUID> cases = jdbc.queryForList("""
                select case_id from casework.case_assignments where status = 'active' and effective_to is null and (due_on is not null or is_suggestion)
                union select case_id from workflow.tasks where created_in_app and status <> 'completed' and set_aside_at is null
                union select case_id from workflow.closure_requests where reopened_at is null and set_aside_at is null and (status = 'pending' or status = 'approved' and outcome = 'register_case')
                union select case_id from workflow.escalations where status = 'open' and source_key is not null
                """, Map.of(), UUID.class);
        for (UUID caseId : cases) {
            try {
                transaction.executeWithoutResult(status -> check(caseId));
            } catch (RuntimeException e) {
                log.error("The due dates of case {} could not be checked", caseId, e);
            }
        }
    }

    /** One case now, before a workflow rule looks at it, so that the rule does not repeat what is sent here. */
    public void checkCase(UUID caseId) {
        transaction.executeWithoutResult(status -> check(caseId));
    }

    /** One case. The caller has a transaction. */
    void check(UUID caseId) {
        lock(caseId);
        LocalDate today = today();
        for (Deadline d : deadlines(caseId)) {
            if (d.dueOn().isBefore(today)) {
                d.responsible().forEach(to -> notifications.once(to, caseId, d.taskId(), Code.OVERDUE, d.code(), d.dueOn(), "overdue:" + d.key(caseId)));
                escalate(caseId, d);
            } else if (!today.isBefore(d.dueOn().minusDays(d.remindDays())))
                for (UUID to : d.responsible())
                    if (notifications.once(to, caseId, d.taskId(), Code.DUE_SOON, d.code(), d.dueOn(), "due:" + d.key(caseId)))
                        audit.record(null, "reminder", "case", caseId, caseId, null, Map.of("deadline", d.code(), "dueOn", d.dueOn().toString(), "to", name(to)), "Reminder before the due date");
        }
        settle(caseId);
        remindToRegister(caseId, today);
    }

    /** Everything on this case that has a due date now, and who has to act. */
    List<Deadline> deadlines(UUID caseId) {
        List<Deadline> result = new ArrayList<>();
        AssignmentService.Officer officer = assignment.current(caseId).orElse(null);
        boolean dated = officer != null && !officer.suggestion() && officer.dueOn() != null;
        List<UUID> seniors = access.seniorOfficers(caseId).stream().map(CaseAccess.Person::userId).toList();
        if (seniors.isEmpty()) seniors = access.directors().stream().map(CaseAccess.Person::userId).toList();
        for (WorkflowService.Step step : workflow.steps(caseId)) {
            if (!step.state().equals("current") || step.dueOn() == null) continue;
            switch (step.code()) {
                case "assignment" -> {
                    if (officer != null && officer.suggestion()) result.add(new Deadline(step.code(), null, step.dueOn(), step.remindDays(), seniors));
                }
                case "closure" -> result.add(new Deadline(step.code(), null, step.dueOn(), step.remindDays(), access.closureApprovers(caseId).stream().map(CaseAccess.Person::userId).toList()));
                default -> {
                    if (dated) result.add(new Deadline(step.code(), null, step.dueOn(), step.remindDays(), List.of(officer.userId())));
                }
            }
        }
        // The officer's own date is for the investigation. It stops once closure has been asked for.
        if (dated && workflow.isInvestigationRunning(caseId)) result.add(new Deadline(OFFICER, null, officer.dueOn(), 3, List.of(officer.userId())));
        jdbc.query("""
                select task_id, (due_at at time zone 'Asia/Kolkata')::date due_on, assigned_user_id from workflow.tasks join casework.cases c using (case_id)
                where case_id = :id and created_in_app and set_aside_at is null and workflow.tasks.status <> 'completed' and due_at is not null and assigned_user_id is not null and c.status not in ('closed', 'disposed') order by due_at
                """, Map.of("id", caseId), r -> {
            result.add(new Deadline(TASK, r.getObject("task_id", UUID.class), r.getObject("due_on", LocalDate.class), 3, List.of(r.getObject("assigned_user_id", UUID.class))));
        });
        return result;
    }

    /** Once for each missed date, and never while an earlier one for the same thing is still open. */
    private void escalate(UUID caseId, Deadline d) {
        UUID to = supervisorFor(caseId, d.responsible());
        if (to == null) return;
        UUID from = d.responsible().isEmpty() ? null : d.responsible().getFirst();
        if (save(caseId, d.taskId(), d.code(), "overdue", from, to, null, d.dueOn(), d.key(caseId)) == null) return;
        notifications.once(to, caseId, d.taskId(), Code.ESCALATED, d.code(), d.dueOn(), "escalated:" + d.key(caseId));
        event(caseId, "escalated", d.code(), name(to), null, d.dueOn(), null);
        audit.record(null, "escalate", "case", caseId, caseId, null, Map.of("deadline", d.code(), "dueOn", d.dueOn().toString(), "to", name(to)), "Overdue: sent once to the supervisor");
    }

    private UUID save(UUID caseId, UUID taskId, String deadline, String reasonCode, UUID from, UUID to, String reason, LocalDate dueOn, String key) {
        return jdbc.queryForList("""
                insert into workflow.escalations(case_id, task_id, deadline, reason_code, escalated_from, escalated_to, reason, due_on, source_key)
                values (:case, :task, :deadline, :code, :from, :to, :reason, :due, :key) on conflict do nothing returning escalation_id
                """, new MapSqlParameterSource("case", caseId).addValue("task", taskId, Types.OTHER).addValue("deadline", deadline).addValue("code", reasonCode).addValue("from", from, Types.OTHER).addValue("to", to)
                .addValue("reason", reason, Types.VARCHAR).addValue("due", dueOn, Types.DATE).addValue("key", key), UUID.class).stream().findFirst().orElse(null);
    }

    /** The recorded supervisor, if they can open the case. Otherwise a senior officer who can, and at last the DG or an ADG. */
    public UUID supervisorFor(UUID caseId, List<UUID> people) {
        List<UUID> found = people.isEmpty() ? List.of() : jdbc.queryForList("""
                select s.supervisor_id from iam.user_supervisors s join iam.users u on u.user_id = s.supervisor_id and u.is_active
                where s.user_id in (:people) and s.supervisor_id not in (:people) and s.valid_from <= now() and (s.valid_to is null or s.valid_to > now()) order by s.valid_from desc, u.display_name
                """, Map.of("people", people), UUID.class);
        return java.util.stream.Stream.of(found.stream().filter(p -> access.canReadCase(p, caseId)), access.seniorOfficers(caseId).stream().map(CaseAccess.Person::userId), access.directors().stream().map(CaseAccess.Person::userId))
                .flatMap(s -> s).filter(p -> !people.contains(p)).findFirst().orElse(null);
    }

    /** Ends the escalations of dates that are no longer missed: the work was finished, or the date was moved. */
    void settle(UUID caseId) {
        LocalDate today = today();
        List<String> missed = new ArrayList<>(List.of(""));
        deadlines(caseId).stream().filter(d -> d.dueOn().isBefore(today)).forEach(d -> missed.add(d.code() + ":" + (d.taskId() == null ? "" : d.taskId())));
        jdbc.update("""
                update workflow.escalations set status = 'resolved', resolved_at = now(), resolution = 'No longer overdue'
                where case_id = :id and status = 'open' and reason_code = 'overdue' and source_key is not null and deadline || ':' || coalesce(task_id::text, '') not in (:missed)
                """, Map.of("id", caseId, "missed", missed));
    }

    /** After an enquiry closed with "Register a case": again every few days, until the linked case is registered. */
    private void remindToRegister(UUID caseId, LocalDate today) {
        WorkflowService.Closure closure = workflow.closure(caseId).orElse(null);
        AssignmentService.Officer officer = assignment.current(caseId).orElse(null);
        if (closure == null || officer == null || !workflow.mustRegister(caseId, closure)) return;
        long times = ChronoUnit.DAYS.between(closure.decidedOn(), today) / REGISTER_AGAIN_DAYS;
        notifications.once(officer.userId(), caseId, null, Code.REGISTER_CASE, null, null, "register:" + closure.id() + ":" + times);
    }

    // ---------- What people do ----------

    /** The escalations and the actions on the case page. The caller has checked that the user can read the case. */
    public Map<String, Object> view(UUID userId, UUID caseId) {
        List<Map<String, Object>> open = jdbc.queryForList("""
                select e.escalation_id::text id, e.deadline, e.due_on::text "dueOn", e.reason, f.display_name "from", o.display_name "to", e.escalated_to, k.title task, to_char(e.triggered_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "time"
                from workflow.escalations e left join iam.users f on f.user_id = e.escalated_from join iam.users o on o.user_id = e.escalated_to left join workflow.tasks k on k.task_id = e.task_id
                where e.case_id = :id and e.status = 'open' and e.source_key is not null order by e.triggered_at
                """, Map.of("id", caseId));
        for (Map<String, Object> e : open) e.put("canAnswer", userId.equals(e.remove("escalated_to")) || access.hasRank(userId, "DG", "ADG"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("escalations", open);
        result.put("canEscalate", access.canEditCase(userId, caseId) && assignment.hasStarted(caseId) && open.stream().noneMatch(e -> e.get("deadline").equals(MANUAL)));
        result.put("extend", deadlines(caseId).stream().filter(d -> d.taskId() == null && maySupervise(userId, caseId, d)).map(d -> Map.of("code", d.code(), "dueOn", d.dueOn().toString())).toList());
        return result;
    }

    /** The supervisor of the person who has to act. For a date of the senior officers themselves, someone above them. */
    private boolean maySupervise(UUID userId, UUID caseId, Deadline d) {
        if (d.responsible().contains(userId) || !access.canReadCase(userId, caseId)) return false;
        if (access.hasRank(userId, "DG", "ADG")) return true;
        if (access.isSeniorOfficer(userId) && !Set.of("assignment", "closure").contains(d.code())) return assignment.current(caseId).filter(o -> o.userId().equals(userId)).isEmpty();
        return !jdbc.queryForList("select 1 from workflow.escalations where case_id = :id and escalated_to = :user and status = 'open' and source_key is not null and deadline = :code",
                Map.of("id", caseId, "user", userId, "code", d.code())).isEmpty();
    }

    /** data: deadline, dueOn and reason. A task has its own form. */
    @Transactional
    public void extend(UUID userId, UUID caseId, Map<String, Object> data) {
        access.requireOpen(userId, caseId);
        lock(caseId);
        Deadline d = deadlines(caseId).stream().filter(x -> x.taskId() == null && x.code().equals(data.get("deadline"))).findFirst()
                .orElseThrow(() -> new Problem(HttpStatus.CONFLICT, "no_such_deadline", "This due date is not running now. Open the case again."));
        if (!maySupervise(userId, caseId, d)) throw new Problem(HttpStatus.FORBIDDEN, "cannot_extend", "Only a supervisor of the person who has to act can move this date");
        FieldReader form = new FieldReader(clock);
        LocalDate dueOn = form.date("dueOn", data.get("dueOn"), true, false);
        String reason = form.text("reason", data.get("reason"), true, 1000);
        if (dueOn != null && dueOn.isBefore(today())) form.errors.put("dueOn", "date_in_past");
        else if (dueOn != null && !dueOn.isAfter(d.dueOn())) form.errors.put("dueOn", "not_later");
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        if (d.code().equals(OFFICER)) jdbc.update("update casework.case_assignments set due_on = :due where case_id = :id and status = 'active' and effective_to is null", Map.of("due", dueOn, "id", caseId));
        else jdbc.update("insert into workflow.deadline_extensions(case_id, step_code, due_on, reason, set_by) values (:id, :code, :due, :reason, :user)", Map.of("id", caseId, "code", d.code(), "due", dueOn, "reason", reason, "user", userId));
        event(caseId, "date_extended", d.code(), null, reason, dueOn, userId);
        audit.record(userId, "extend_date", "case", caseId, caseId, Map.of("deadline", d.code(), "dueOn", d.dueOn().toString()), Map.of("deadline", d.code(), "dueOn", dueOn.toString()), reason);
        settle(caseId);
        d.responsible().forEach(to -> notifications.once(to, caseId, null, Code.DATE_CHANGED, d.code(), dueOn, "extended:" + d.code() + ":" + caseId + ":" + dueOn));
    }

    @Transactional
    public void escalateByHand(UUID userId, UUID caseId, Map<String, Object> data) {
        access.requireEditor(userId, caseId);
        lock(caseId);
        assignment.requireStarted(caseId);
        FieldReader form = new FieldReader(clock);
        String reason = form.text("reason", data.get("reason"), true, 1000);
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        UUID to = supervisorFor(caseId, List.of(userId));
        if (to == null) throw new Problem(HttpStatus.CONFLICT, "nobody_to_ask", "There is no supervisor who can open this case");
        UUID id = save(caseId, null, MANUAL, MANUAL, userId, to, reason, null, MANUAL + ":" + UUID.randomUUID());
        if (id == null) throw new Problem(HttpStatus.CONFLICT, "already_escalated", "This case is already waiting for an answer from the supervisor");
        notifications.once(to, caseId, null, Code.ESCALATED, MANUAL, null, "escalated:" + id);
        event(caseId, "escalated", MANUAL, name(to), reason, null, userId);
        audit.record(userId, "escalate", "case", caseId, caseId, null, Map.of("to", name(to)), reason);
    }

    /** The supervisor sends instructions, which ends the escalation. */
    @Transactional
    public void answer(UUID userId, UUID escalationId, Map<String, Object> data) {
        List<Map<String, Object>> found = jdbc.queryForList("select case_id, escalated_from, escalated_to, task_id, deadline, status from workflow.escalations where escalation_id = :id and source_key is not null for update", Map.of("id", escalationId));
        if (found.isEmpty() || !access.canReadCase(userId, (UUID) found.getFirst().get("case_id"))) throw new Problem(HttpStatus.NOT_FOUND, "escalation_not_found", "Escalation not found");
        Map<String, Object> e = found.getFirst();
        UUID caseId = (UUID) e.get("case_id"), from = (UUID) e.get("escalated_from");
        access.requireOpen(userId, caseId);
        if (!userId.equals(e.get("escalated_to")) && !access.hasRank(userId, "DG", "ADG")) throw new Problem(HttpStatus.FORBIDDEN, "not_your_escalation", "Only the supervisor it was sent to can answer");
        if (!e.get("status").equals("open")) throw new Problem(HttpStatus.CONFLICT, "escalation_ended", "This escalation has already ended");
        FieldReader form = new FieldReader(clock);
        String instructions = form.text("instructions", data.get("instructions"), true, 2000);
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        jdbc.update("update workflow.escalations set status = 'resolved', resolved_at = now(), resolved_by = :user, resolution = :text where escalation_id = :id", Map.of("user", userId, "text", instructions, "id", escalationId));
        event(caseId, "instructions_sent", (String) e.get("deadline"), from == null ? null : name(from), instructions, null, userId);
        audit.record(userId, "send_instructions", "case", caseId, caseId, null, Map.of("instructions", instructions), "Answer to an escalation");
        Set<UUID> to = new LinkedHashSet<>();
        if (from != null) to.add(from);
        assignment.current(caseId).ifPresent(o -> to.add(o.userId()));
        to.forEach(person -> notifications.tell(userId, person, caseId, (UUID) e.get("task_id"), Code.INSTRUCTIONS));
    }

    // ---------- Time limits ----------

    public List<Map<String, Object>> limits() {
        return jdbc.queryForList("select step_code code, days, remind_days \"remindDays\" from workflow.time_limits order by array_position(array['assignment', 'evidence', 'enquiry', 'closure'], step_code)", Map.of());
    }

    @Transactional
    public List<Map<String, Object>> changeLimit(UUID userId, String step, Map<String, Object> data) {
        List<Map<String, Object>> old = jdbc.queryForList("select days, remind_days \"remindDays\" from workflow.time_limits where step_code = :step for update", Map.of("step", step));
        if (old.isEmpty()) throw new Problem(HttpStatus.NOT_FOUND, "limit_not_found", "Time limit not found");
        FieldReader form = new FieldReader(clock);
        Integer days = days(form, "days", data.get("days"), 1), remind = days(form, "remindDays", data.get("remindDays"), 0);
        if (days != null && remind != null && remind >= days) form.errors.put("remindDays", "remind_too_early");
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        jdbc.update("update workflow.time_limits set days = :days, remind_days = :remind where step_code = :step", Map.of("days", days, "remind", remind, "step", step));
        audit.record(userId, "update", "time_limit", null, null, new LinkedHashMap<>(old.getFirst()), Map.of("step", step, "days", days, "remindDays", remind), "Time limit changed: " + step);
        return limits();
    }

    private static Integer days(FieldReader form, String at, Object value, int least) {
        String text = Objects.toString(value, "").strip();
        if (!text.matches("\\d{1,4}") || Integer.parseInt(text) < least || Integer.parseInt(text) > 1000) {
            form.errors.put(at, "whole_days");
            return null;
        }
        return Integer.valueOf(text);
    }

    // ---------- Helpers ----------

    private void lock(UUID caseId) {
        jdbc.queryForList("select 1 from casework.cases where case_id = :id for update", Map.of("id", caseId));
    }

    private void event(UUID caseId, String type, String from, String to, String reason, LocalDate date, UUID actor) {
        jdbc.update("insert into workflow.events(case_id, event_type, from_status, to_status, reason, details, actor_id) values (:id, :type, :from, :to, :reason, jsonb_strip_nulls(jsonb_build_object('date', cast(:date as text))), :actor)",
                new MapSqlParameterSource("id", caseId).addValue("type", type).addValue("from", from, Types.VARCHAR).addValue("to", to, Types.VARCHAR).addValue("reason", reason, Types.VARCHAR)
                        .addValue("date", Objects.toString(date, null), Types.VARCHAR).addValue("actor", actor, Types.OTHER));
    }

    private String name(UUID userId) {
        return jdbc.queryForObject("select display_name from iam.users where user_id = :id", Map.of("id", userId), String.class);
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(FieldReader.INDIA));
    }
}
