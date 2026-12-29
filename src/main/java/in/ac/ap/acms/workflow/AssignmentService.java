package in.ac.ap.acms.workflow;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.registration.FieldReader;
import in.ac.ap.acms.registration.InvalidForm;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.sql.Types;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

/** Who investigates a case. The only place that confirms or replaces the officer. The rules are in docs/decisions.md. */
@Service
public class AssignmentService {
    public record Officer(UUID assignmentId, UUID userId, String name, boolean active, boolean suggestion, OffsetDateTime assignedAt, LocalDate dueOn, String instructions) {
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final CaseAccess access;
    private final NotificationService notifications;
    private final AuditLog audit;
    private final ObjectMapper json;
    private final Clock clock;

    public AssignmentService(NamedParameterJdbcTemplate jdbc, CaseAccess access, NotificationService notifications, AuditLog audit, ObjectMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.notifications = notifications;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
    }

    public Optional<Officer> current(UUID caseId) {
        return jdbc.query("""
                select a.assignment_id, a.user_id, u.display_name, u.is_active, a.is_suggestion, a.assigned_at, a.due_on, a.instructions
                from casework.case_assignments a join iam.users u using (user_id)
                where a.case_id = :id and a.effective_to is null and a.status = 'active' order by a.assigned_at desc limit 1
                """, Map.of("id", caseId), (r, i) -> new Officer(r.getObject("assignment_id", UUID.class), r.getObject("user_id", UUID.class), r.getString("display_name"),
                r.getBoolean("is_active"), r.getBoolean("is_suggestion"), r.getObject("assigned_at", OffsetDateTime.class), r.getObject("due_on", LocalDate.class), r.getString("instructions"))).stream().findFirst();
    }

    /** The names of the officer's recorded supervisors. */
    List<String> supervisors(UUID officerId) {
        return jdbc.queryForList("""
                select u.display_name from iam.user_supervisors s join iam.users u on u.user_id = s.supervisor_id and u.is_active
                where s.user_id = :id and s.valid_from <= now() and (s.valid_to is null or s.valid_to > now()) order by 1
                """, Map.of("id", officerId), String.class);
    }

    /** Work on a case starts when a senior officer has confirmed the officer, and that officer has a recorded supervisor. */
    public void requireStarted(UUID caseId) {
        Officer officer = current(caseId).orElseThrow(AssignmentService::notConfirmed);
        if (officer.suggestion()) throw notConfirmed();
        requireSupervisor(officer.userId(), officer.name());
    }

    public boolean hasStarted(UUID caseId) {
        return current(caseId).filter(o -> !o.suggestion() && !supervisors(o.userId()).isEmpty()).isPresent();
    }

    private static Problem notConfirmed() {
        return new Problem(HttpStatus.CONFLICT, "assignment_pending", "A senior officer must confirm the investigating officer first");
    }

    private void requireSupervisor(UUID officerId, String name) {
        if (supervisors(officerId).isEmpty())
            throw new Problem(HttpStatus.CONFLICT, "supervisor_missing", "No supervisor is recorded for " + name + ". An administrator can record one in Access & audit.", Map.of("name", name));
    }

    public boolean canAssign(UUID userId, UUID caseId) {
        if (!access.canReadCase(userId, caseId)) return false;
        List<CaseAccess.Person> seniors = access.seniorOfficers(caseId);
        return seniors.isEmpty() ? access.hasRank(userId, "DG", "ADG") && current(caseId).filter(o -> o.userId().equals(userId)).isEmpty() : seniors.stream().anyMatch(s -> s.userId().equals(userId));
    }

    /** What the assignment form shows. The number of cases counts only those the assigning officer can open. */
    Map<String, Object> form(UUID userId, UUID caseId) {
        Map<String, Object> result = new LinkedHashMap<>();
        Optional<Officer> now = current(caseId);
        result.put("from", now.map(o -> o.assignmentId().toString()).orElse(""));
        result.put("officerId", now.map(o -> o.userId().toString()).orElse(""));
        result.put("officers", candidates(userId, caseId));
        result.put("openTasks", now.map(o -> openTasks(caseId, o.userId())).orElse(List.of()));
        result.put("evidenceHeld", now.map(o -> evidenceHeld(caseId, o.userId())).orElse(List.of()));
        return result;
    }

    /** Officers of the case's own unit, without the person who is choosing. */
    private List<Map<String, Object>> candidates(UUID userId, UUID caseId) {
        return jdbc.queryForList(CaseAccess.WITH_VISIBLE_CASES + """
                select o.user_id::text id, o.display_name name,
                       (select string_agg(r.name, ', ' order by r.name) from iam.user_roles ur join iam.roles r using (role_id)
                        where ur.user_id = o.user_id and ur.valid_from <= now() and (ur.valid_to is null or ur.valid_to > now())) rank,
                       (select count(distinct a.case_id) from casework.case_assignments a join visible_cases using (case_id) join casework.cases x using (case_id)
                        where a.user_id = o.user_id and a.status = 'active' and a.effective_to is null and x.status not in ('closed', 'disposed')) cases,
                       exists (select 1 from iam.user_supervisors s join iam.users b on b.user_id = s.supervisor_id and b.is_active
                               where s.user_id = o.user_id and s.valid_from <= now() and (s.valid_to is null or s.valid_to > now())) "hasSupervisor"
                from """ + " " + CaseAccess.REGISTERING_OFFICERS + """
                 o join casework.cases c on c.primary_unit_id = o.home_unit_id where c.case_id = :id and o.user_id <> :userId order by cases, name
                """, Map.of("userId", userId, "id", caseId));
    }

    private List<String> openTasks(UUID caseId, UUID officerId) {
        return jdbc.queryForList("select title from workflow.tasks where case_id = :id and assigned_user_id = :officer and status <> 'completed' and set_aside_at is null order by created_at, title", Map.of("id", caseId, "officer", officerId), String.class);
    }

    private List<String> evidenceHeld(UUID caseId, UUID officerId) {
        return jdbc.queryForList("select coalesce(evidence_no, evidence_type) from docs.evidence_items where case_id = :id and current_custodian_id = :officer and custody_status <> 'withdrawn' order by 1", Map.of("id", caseId, "officer", officerId), String.class);
    }

    /**
     * Confirms the suggested officer, chooses another one, or gives the same officer a new due date and instructions.
     * data: from (the assignment the user was looking at), officerId, dueOn, instructions, and for a change of officer reason and handover.
     */
    @Transactional
    public void assign(UUID userId, UUID caseId, Map<String, Object> data) {
        assign(Actor.of(userId), caseId, data);
    }

    @Transactional
    void assign(Actor actor, UUID caseId, Map<String, Object> data) {
        UUID userId = actor.checked(), recorded = actor.recorded();
        if (!access.hasRank(userId, "DG", "ADG", "SP", "ADDITIONAL_SP", "DSP")) throw cannotAssign();
        access.requireReader(userId, caseId);
        String status = jdbc.queryForList("select status from casework.cases where case_id = :id for update", Map.of("id", caseId), String.class).getFirst();
        if (!canAssign(userId, caseId)) throw cannotAssign();
        if (Set.of("closed", "disposed").contains(status)) throw new Problem(HttpStatus.CONFLICT, "case_closed", "This case is closed");
        access.requireNotAwaitingClosure(caseId);
        Officer old = current(caseId).orElse(null);
        if (!Objects.toString(data.get("from"), "").equals(old == null ? "" : old.assignmentId().toString()))
            throw new Problem(HttpStatus.CONFLICT, "assignment_changed", "The officer has changed since you opened this page. Open the case again.");

        FieldReader form = new FieldReader(clock);
        UUID officerId = form.id("officerId", data.get("officerId"), true);
        LocalDate today = LocalDate.now(clock.withZone(FieldReader.INDIA)), dueOn = form.date("dueOn", data.get("dueOn"), true, false);
        String instructions = form.text("instructions", data.get("instructions"), true, 2000);
        boolean reassignment = old != null && !old.suggestion() && !old.userId().equals(officerId);
        String reason = actor.reason(form.text("reason", data.get("reason"), reassignment, 1000)), handover = form.text("handover", data.get("handover"), reassignment, FieldReader.LONG_TEXT);
        if (dueOn != null && dueOn.isBefore(today)) form.errors.put("dueOn", "date_in_past");
        Map<String, Object> chosen = officerId == null ? null : candidates(userId, caseId).stream().filter(o -> o.get("id").equals(officerId.toString())).findFirst().orElse(null);
        if (officerId != null && chosen == null) form.errors.put("officerId", "officer_not_allowed");
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        String name = (String) chosen.get("name");
        requireSupervisor(officerId, name);

        String event = reassignment ? "officer_reassigned" : old != null && !old.suggestion() ? "assignment_updated" : "officer_confirmed";
        MapSqlParameterSource values = new MapSqlParameterSource("id", caseId).addValue("officer", officerId).addValue("user", recorded).addValue("due", dueOn, Types.DATE).addValue("instructions", instructions)
                .addValue("reason", reason, Types.VARCHAR).addValue("event", event).addValue("from", old == null ? null : old.name(), Types.VARCHAR).addValue("to", name);
        jdbc.update("update casework.case_assignments set effective_to = now(), status = '" + (reassignment ? "reassigned" : "replaced") + "' where case_id = :id and effective_to is null and status = 'active'", values);
        jdbc.update("""
                insert into casework.case_assignments(case_id, user_id, assignment_role, assigned_unit_id, assigned_by, reason, due_on, instructions)
                select case_id, :officer, 'investigating_officer', primary_unit_id, :user, coalesce(:reason, 'Confirmed by a senior officer'), :due, :instructions from casework.cases where case_id = :id
                """, values);
        jdbc.update("update workflow.case_stages set owner_user_id = :officer where case_id = :id and status = 'in_progress'", values);
        jdbc.update("update casework.cases set updated_at = clock_timestamp(), updated_by = :user where case_id = :id", values);
        jdbc.update("insert into workflow.events(case_id, event_type, from_status, to_status, reason, actor_id) values (:id, :event, :from, :to, :reason, :user)", values);
        Map<String, Object> after = new LinkedHashMap<>(Map.of("officer", name, "dueOn", dueOn.toString(), "instructions", instructions));
        if (reassignment) after.put("handover", handOver(recorded, caseId, old.userId(), officerId, reason, handover));
        Map<String, Object> before = new LinkedHashMap<>();
        if (old != null) {
            before.put("officer", old.name());
            before.put("suggestion", old.suggestion());
            before.put("dueOn", Objects.toString(old.dueOn(), null));
            before.put("instructions", old.instructions());
        }
        audit.record(recorded, event, "case", caseId, caseId, before, after, reason == null ? "Investigating officer" : reason);
        // A new officer is an answer to every escalation about the old one.
        if (reassignment) jdbc.update("update workflow.escalations set status = 'resolved', resolved_at = now(), resolved_by = :user, resolution = 'The officer was changed' where case_id = :id and status = 'open' and source_key is not null and deadline <> 'closure'", values);
        notifications.tell(recorded, officerId, caseId, null, NotificationService.Code.ASSIGNED);
    }

    private Map<String, Object> handOver(UUID userId, UUID caseId, UUID from, UUID to, String reason, String notes) {
        List<String> tasks = openTasks(caseId, from), evidence = evidenceHeld(caseId, from);
        // The old officer can no longer open the case, so the unfinished tasks go to the new one.
        jdbc.update("update workflow.tasks set assigned_user_id = :to where case_id = :id and assigned_user_id = :from and status <> 'completed'", Map.of("id", caseId, "from", from, "to", to));
        jdbc.update("""
                insert into casework.case_handovers(case_id, from_user_id, to_user_id, reason, notes, open_tasks, evidence_held, recorded_by)
                values (:id, :from, :to, :reason, :notes, cast(:tasks as jsonb), cast(:evidence as jsonb), :user)
                """, Map.of("id", caseId, "from", from, "to", to, "reason", reason, "notes", notes, "tasks", json.writeValueAsString(tasks), "evidence", json.writeValueAsString(evidence), "user", userId));
        // The new officer confirms each item. Until then the old one is still shown as the holder. Items on their way to the old officer go to the new one instead.
        Map<String, Object> values = Map.of("id", caseId, "from", from, "to", to, "user", userId, "notes", reason);
        List<UUID> redirected = jdbc.queryForList("""
                update docs.evidence_transfers t set status = 'cancelled', ended_at = now() from docs.evidence_items e
                where e.evidence_id = t.evidence_id and e.case_id = :id and t.to_user_id = :from and t.status = 'sent' returning t.evidence_id
                """, values, UUID.class);
        for (UUID item : redirected)
            jdbc.update("insert into docs.evidence_custody_events(evidence_id, event_type, from_custodian_id, to_custodian_id, recorded_by, notes) select evidence_id, 'transfer_cancelled', current_custodian_id, :from, :user, :notes from docs.evidence_items where evidence_id = :item",
                    Map.of("item", item, "from", from, "user", userId, "notes", reason));
        List<UUID> sent = jdbc.queryForList("""
                insert into docs.evidence_transfers(evidence_id, from_user_id, to_user_id, is_handover, sent_by)
                select e.evidence_id, e.current_custodian_id, :to, true, :user from docs.evidence_items e
                where e.case_id = :id and e.custody_status <> 'withdrawn' and (e.current_custodian_id = :from or e.evidence_id in (:redirected)) and e.current_custodian_id is distinct from :to
                  and not exists (select 1 from docs.evidence_transfers t where t.evidence_id = e.evidence_id and t.status = 'sent') returning evidence_id
                """, new MapSqlParameterSource(values).addValue("redirected", redirected.isEmpty() ? List.of(new UUID(0, 0)) : redirected), UUID.class);
        for (UUID item : sent)
            jdbc.update("insert into docs.evidence_custody_events(evidence_id, event_type, from_custodian_id, to_custodian_id, recorded_by, notes) select evidence_id, 'handover_sent', current_custodian_id, :to, :user, :notes from docs.evidence_items where evidence_id = :item",
                    Map.of("item", item, "to", to, "user", userId, "notes", reason));
        return Map.of("notes", notes, "openTasks", tasks, "evidenceHeld", evidence);
    }

    private static Problem cannotAssign() {
        return new Problem(HttpStatus.FORBIDDEN, "cannot_assign", "A DSP, Additional SP or SP of this unit assigns the officer. The DG or ADG can only do it if there is none. Nobody assigns a case to themselves.");
    }
}
