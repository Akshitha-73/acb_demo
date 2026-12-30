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
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * The only place that changes the stage or status of a registered case. Registration sets the first stage.
 * One stage at a time, skipping the stages that do not apply. The rules are in docs/decisions.md.
 */
@Service
public class WorkflowService {
    static final String INVESTIGATION = "INVESTIGATION";

    /** The current stage is where the case is. A case can be at a stage that does not apply to it, if it was there before these rules. */
    public record Stage(UUID id, String code, String name, int sequence, boolean applies, boolean current) {
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final CaseAccess access;
    private final AuditLog audit;
    private final AssignmentService assignment;
    private final ObjectMapper json;
    private final Clock clock;

    public WorkflowService(NamedParameterJdbcTemplate jdbc, CaseAccess access, AuditLog audit, AssignmentService assignment, ObjectMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
        this.assignment = assignment;
        this.json = json;
        this.clock = clock;
    }

    /** All stages in order. Complaint and Receipt apply only if the case has a linked complaint. */
    public List<Stage> stages(UUID caseId) {
        return jdbc.query("""
                select s.stage_id, s.code, s.name, s.sequence_no, s.stage_id = c.current_stage_id is_current,
                       not exists (select 1 from workflow.stages_not_used n where n.case_type = t.code and n.stage_code = s.code)
                       and (s.code not in ('COMPLAINT', 'RECEIPT') or exists (select 1 from casework.case_complaints l where l.case_id = c.case_id)) applies
                from casework.cases c join ref.case_types t using (case_type_id) cross join ref.lifecycle_stages s
                where c.case_id = :id and s.is_active order by s.sequence_no
                """, Map.of("id", caseId), (r, i) -> new Stage(r.getObject("stage_id", UUID.class), r.getString("code"), r.getString("name"), r.getInt("sequence_no"), r.getBoolean("applies"), r.getBoolean("is_current")));
    }

    static Optional<Stage> current(List<Stage> stages) {
        return stages.stream().filter(Stage::current).findFirst();
    }

    static Optional<Stage> next(List<Stage> stages) {
        int now = current(stages).map(Stage::sequence).orElse(0);
        return stages.stream().filter(s -> s.applies() && s.sequence() > now).findFirst();
    }

    static Optional<Stage> previous(List<Stage> stages) {
        int now = current(stages).map(Stage::sequence).orElse(0);
        return stages.stream().filter(s -> s.applies() && s.sequence() < now).reduce((a, b) -> b);
    }

    /** Everything the case page shows about the workflow. The caller has checked that the user can read the case, and records the view. */
    public Map<String, Object> view(UUID userId, UUID caseId) {
        LocalDate today = LocalDate.now(clock.withZone(FieldReader.INDIA));
        List<Stage> stages = stages(caseId);
        Stage now = current(stages).orElse(null);
        boolean closed = access.isClosed(caseId);
        Closure closure = closure(caseId).orElse(null);
        Map<UUID, Map<String, Object>> visits = new HashMap<>();
        // The latest visit to each stage. A case that was moved back has more than one.
        jdbc.queryForList("select distinct on (stage_id) stage_id, status, started_at, completed_at, due_at, notes from workflow.case_stages where case_id = :id order by stage_id, (status = 'in_progress') desc, started_at desc nulls last",
                Map.of("id", caseId)).forEach(v -> visits.put((UUID) v.get("stage_id"), v));

        Map<String, Object> result = new LinkedHashMap<>();
        List<Map<String, Object>> shown = new ArrayList<>();
        for (Stage s : stages) {
            Map<String, Object> visit = visits.getOrDefault(s.id(), Map.of()), row = new LinkedHashMap<>();
            boolean before = now != null && s.sequence() < now.sequence();
            row.put("code", s.code());
            row.put("state", s.current() ? closed ? "done" : "current" : !s.applies() || closed && !before ? "not_applicable" : before ? "done" : "pending");
            row.put("startedOn", s.current() || before ? day(visit.get("started_at")) : null);
            row.put("completedOn", before || s.current() && closed ? day(visit.get("completed_at")) : null);
            shown.add(row);
        }
        result.put("stages", shown);

        Map<String, Object> visit = now == null ? Map.of() : visits.getOrDefault(now.id(), Map.of()), stage = new LinkedHashMap<>();
        LocalDate started = day(visit.get("started_at")), due = day(visit.get("due_at"));
        stage.put("code", now == null ? null : now.code());
        stage.put("closed", closed);
        stage.put("doesNotApply", now != null && !now.applies());
        stage.put("days", started == null || closed ? null : Math.max(0, ChronoUnit.DAYS.between(started, today)));
        stage.put("dueOn", closed ? null : due);
        stage.put("overdue", !closed && due != null && due.isBefore(today));
        result.put("stage", stage);

        Optional<AssignmentService.Officer> officer = assignment.current(caseId);
        List<String> supervisors = officer.map(o -> assignment.supervisors(o.userId())).orElse(List.of());
        boolean confirmed = officer.filter(o -> !o.suggestion()).isPresent();
        result.put("officer", officer.map(o -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", o.name());
            row.put("inactive", !o.active() && !closed);
            row.put("suggestion", o.suggestion());
            row.put("since", day(o.assignedAt()));
            row.put("dueOn", o.dueOn());
            row.put("overdue", o.dueOn() != null && o.dueOn().isBefore(today) && isInvestigationRunning(caseId));
            row.put("instructions", o.instructions());
            row.put("supervisors", supervisors);
            return row;
        }).orElse(null));

        result.put("steps", steps(caseId).stream().map(step -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("code", step.code());
            row.put("state", step.state());
            row.put("startedOn", step.startedOn());
            row.put("completedOn", step.completedOn());
            row.put("dueOn", step.dueOn());
            row.put("overdue", step.state().equals("current") && step.dueOn() != null && step.dueOn().isBefore(today));
            return row;
        }).toList());
        result.put("canFinishEvidence", access.canEditCase(userId, caseId) && confirmed && !supervisors.isEmpty() && canFinishEvidence(caseId));

        boolean mayMove = access.canEditCase(userId, caseId) && confirmed && !supervisors.isEmpty() && now != null && !now.code().equals(INVESTIGATION);
        Map<String, Object> moves = new LinkedHashMap<>();
        moves.put("from", now == null ? null : now.code());
        moves.put("forward", mayMove ? next(stages).map(Stage::code).orElse(null) : null);
        moves.put("back", mayMove && access.isSeniorOfficer(userId) ? previous(stages).map(Stage::code).filter(code -> !code.equals(INVESTIGATION)).orElse(null) : null);
        moves.put("today", today);
        result.put("moves", moves);

        result.put("next", whoActsNext(caseId, stages, now, closed, closure, officer.orElse(null), supervisors));
        result.put("assign", !closed && assignment.canAssign(userId, caseId) ? assignment.form(userId, caseId) : null);
        result.put("history", jdbc.queryForList("""
                select to_char(e.occurred_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "time", e.event_type event, e.from_status "from", e.to_status "to", e.reason, e.details ->> 'date' date, u.display_name actor
                from workflow.events e left join iam.users u on u.user_id = e.actor_id
                where e.case_id = :id and e.event_type in ('stage_changed', 'stage_moved_back', 'officer_confirmed', 'officer_reassigned', 'assignment_updated',
                      'evidence_finished', 'escalated', 'date_extended', 'instructions_sent', 'closure_requested', 'closure_approved', 'closure_returned', 'case_reopened', 'demo_dates_set', 'demo_restarted', 'demo_closed', 'demo_assigned', 'demo_undone') order by e.occurred_at desc
                """, Map.of("id", caseId)));
        result.put("handovers", jdbc.query("""
                select h.recorded_at, f.display_name "from", o.display_name "to", h.reason, h.notes, h.open_tasks::text tasks, h.evidence_held::text evidence
                from casework.case_handovers h join iam.users f on f.user_id = h.from_user_id join iam.users o on o.user_id = h.to_user_id where h.case_id = :id order by h.recorded_at desc
                """, Map.of("id", caseId), (r, i) -> Map.of("on", day(r.getObject("recorded_at", OffsetDateTime.class)), "from", r.getString("from"), "to", r.getString("to"), "reason", r.getString("reason"),
                "notes", r.getString("notes"), "openTasks", json.readValue(r.getString("tasks"), List.class), "evidenceHeld", json.readValue(r.getString("evidence"), List.class))));
        return result;
    }

    // ---------- The four steps of the investigation ----------

    /** One step. It is worked out from the assignment, the stages and the closure, so it can never disagree with them. */
    public record Step(String code, String state, LocalDate startedOn, LocalDate completedOn, LocalDate dueOn, int remindDays) {
    }

    /** The newest closure request, unless reopening has undone it. */
    public record Closure(UUID id, String outcome, String status, UUID requestedBy, LocalDate requestedOn, LocalDate decidedOn, String comments) {
        boolean is(String status) {
            return this.status.equals(status);
        }
    }

    public Optional<Closure> closure(UUID caseId) {
        return jdbc.query("select * from (select * from workflow.closure_requests where case_id = :id and set_aside_at is null order by requested_at desc limit 1) q where reopened_at is null",
                Map.of("id", caseId), (r, i) -> new Closure(r.getObject("request_id", UUID.class), r.getString("outcome"), r.getString("status"), r.getObject("requested_by", UUID.class),
                        day(r.getObject("requested_at", OffsetDateTime.class)), day(r.getObject("decided_at", OffsetDateTime.class)), r.getString("comments"))).stream().findFirst();
    }

    /** Evidence is fixed while closure is being decided, and after it was approved, until the case is reopened. */
    public boolean isEvidenceLocked(UUID caseId) {
        return closure(caseId).filter(c -> !c.is("returned")).isPresent();
    }

    public void requireEvidenceOpen(UUID caseId) {
        access.requireNotAwaitingClosure(caseId);
        if (isEvidenceLocked(caseId)) throw new Problem(HttpStatus.CONFLICT, "investigation_locked", "The investigation is closed, so its evidence cannot be changed");
    }

    /** The enquiry was closed with "Register a case", and that case is not registered yet. */
    public boolean mustRegister(UUID caseId, Closure closure) {
        return closure != null && closure.is("approved") && closure.outcome().equals("register_case")
                && jdbc.queryForList("select 1 from casework.case_links where from_case_id = :id limit 1", Map.of("id", caseId)).isEmpty();
    }

    private boolean isPastInvestigation(UUID caseId) {
        List<Stage> stages = stages(caseId);
        int investigation = stages.stream().filter(s -> s.code().equals(INVESTIGATION)).findFirst().orElseThrow().sequence();
        return access.isClosed(caseId) || current(stages).filter(s -> s.sequence() > investigation).isPresent();
    }

    /** False once closure has been asked for, until it is returned. */
    boolean isInvestigationRunning(UUID caseId) {
        return !isPastInvestigation(caseId) && closure(caseId).filter(c -> c.is("pending")).isEmpty();
    }

    /** An officer from before this workflow has no due date. The time limits of such a case count from the day a senior officer sets one. */
    public List<Step> steps(UUID caseId) {
        Map<String, Object> facts = jdbc.queryForMap("""
                select coalesce(registered_at, opened_at, created_at)::timestamptz registered,
                       (select coalesce(min(assigned_at) filter (where due_on is not null), min(assigned_at)) from casework.case_assignments a where a.case_id = c.case_id and not a.is_suggestion) confirmed,
                       (select max(started_at) from workflow.case_stages v join ref.lifecycle_stages s using (stage_id) where v.case_id = c.case_id and s.code = 'INVESTIGATION') investigation,
                       (select min(occurred_at) from workflow.events e where e.case_id = c.case_id and e.event_type = 'evidence_finished'
                          and e.occurred_at > coalesce((select max(reopened_at) from workflow.closure_requests q where q.case_id = c.case_id), '-infinity')
                          and e.occurred_at > coalesce((select max(occurred_at) from workflow.events r where r.case_id = c.case_id and r.event_type = 'demo_restarted'), '-infinity')) evidence
                from casework.cases c where case_id = :id
                """, Map.of("id", caseId));
        boolean confirmed = assignment.current(caseId).filter(o -> !o.suggestion()).isPresent(), ended = isPastInvestigation(caseId);
        boolean investigating = current(stages(caseId)).filter(s -> s.code().equals(INVESTIGATION)).isPresent();
        Closure closure = closure(caseId).orElse(null);
        boolean asked = closure != null && !closure.is("returned"), decided = closure != null && closure.is("approved");
        LocalDate registeredOn = day(facts.get("registered")), confirmedOn = confirmed ? day(facts.get("confirmed")) : null;
        LocalDate enquiryOn = investigating || asked ? day(facts.get("investigation")) : null, evidenceOn = day(facts.get("evidence")), askedOn = asked ? closure.requestedOn() : null;
        if (evidenceOn == null) evidenceOn = askedOn;
        return List.of(step(caseId, "assignment", confirmed ? "done" : ended ? "ended" : "current", registeredOn, confirmedOn),
                step(caseId, "evidence", evidenceOn != null ? "done" : ended ? "ended" : confirmed ? "current" : "pending", confirmedOn, evidenceOn),
                step(caseId, "enquiry", asked ? "done" : ended ? "ended" : confirmed && enquiryOn != null ? "current" : "pending", enquiryOn, askedOn, confirmedOn),
                step(caseId, "closure", decided ? "done" : asked ? "current" : ended ? "ended" : "pending", askedOn, decided ? closure.decidedOn() : null));
    }

    /** The due date is the limit counted from the start, or the date a supervisor set after that. */
    private Step step(UUID caseId, String code, String state, LocalDate started, LocalDate completed) {
        return step(caseId, code, state, started, completed, started);
    }

    /** notBefore: the limit never counts from an earlier day than this. */
    private Step step(UUID caseId, String code, String state, LocalDate started, LocalDate completed, LocalDate notBefore) {
        if (state.equals("ended")) return new Step(code, state, null, null, null, 0);
        Map<String, Object> limit = jdbc.queryForMap("select days, remind_days from workflow.time_limits where step_code = :code", Map.of("code", code));
        LocalDate due = started == null ? null : jdbc.queryForList("select due_on from workflow.deadline_extensions where case_id = :id and step_code = :code and (set_at at time zone 'Asia/Kolkata')::date >= :started order by set_at desc limit 1",
                Map.of("id", caseId, "code", code, "started", started), LocalDate.class).stream().findFirst().orElse((notBefore != null && notBefore.isAfter(started) ? notBefore : started).plusDays((Integer) limit.get("days")));
        return new Step(code, state, started, completed, due, (Integer) limit.get("remind_days"));
    }

    private boolean canFinishEvidence(UUID caseId) {
        return steps(caseId).stream().anyMatch(s -> s.code().equals("evidence") && s.state().equals("current"));
    }

    /** The officer says that the evidence is collected. That ends the time limit of this step. More can still be added until closure. */
    @Transactional
    public void finishEvidence(UUID userId, UUID caseId, Map<String, Object> data) {
        access.requireEditor(userId, caseId);
        jdbc.queryForList("select 1 from casework.cases where case_id = :id for update", Map.of("id", caseId));
        assignment.requireStarted(caseId);
        if (!canFinishEvidence(caseId)) throw new Problem(HttpStatus.CONFLICT, "evidence_finished", "Evidence collection is already finished");
        FieldReader form = new FieldReader(clock);
        String note = form.text("note", data.get("note"), true, 1000);
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        jdbc.update("insert into workflow.events(case_id, event_type, reason, actor_id) values (:id, 'evidence_finished', :note, :user)", Map.of("id", caseId, "note", note, "user", userId));
        audit.record(userId, "evidence_finished", "case", caseId, caseId, null, Map.of("step", "evidence", "state", "done"), note);
    }

    /** What has to happen next, as a code with wording in labels.js, and who can do it. */
    private Map<String, Object> whoActsNext(UUID caseId, List<Stage> stages, Stage now, boolean closed, Closure closure, AssignmentService.Officer officer, List<String> supervisors) {
        if (mustRegister(caseId, closure) && officer != null) return Map.of("action", "register_case", "who", List.of(officer.name()));
        if (closed || now == null) return Map.of("action", "nothing", "who", List.of());
        if (officer != null && !officer.active()) return Map.of("action", "reassign", "who", access.seniorOfficers(caseId).stream().map(CaseAccess.Person::name).toList(), "officer", officer.name());
        if (officer != null && supervisors.isEmpty()) return Map.of("action", "record_supervisor", "who", List.of(), "officer", officer.name());
        if (officer == null || officer.suggestion()) return Map.of("action", "confirm_officer", "who", access.seniorOfficers(caseId).stream().map(CaseAccess.Person::name).toList());
        if (closure != null && closure.is("pending")) return Map.of("action", "review_closure", "who", access.closureApprovers(caseId).stream().map(CaseAccess.Person::name).toList());
        String action = now.code().equals(INVESTIGATION) ? closure != null && closure.is("returned") ? "closure_returned" : "investigate" : next(stages).isPresent() ? "move_forward" : "nothing";
        return Map.of("action", action, "who", action.equals("nothing") ? List.of() : List.of(officer.name()));
    }

    private static LocalDate day(Object time) {
        return switch (time) {
            case null -> null;
            case OffsetDateTime t -> t.atZoneSameInstant(FieldReader.INDIA).toLocalDate();
            case LocalDate d -> d;
            case java.sql.Timestamp t -> t.toInstant().atZone(FieldReader.INDIA).toLocalDate();
            default -> throw new IllegalArgumentException("Not a time: " + time.getClass());
        };
    }

    /**
     * data: move ("forward" or "back"), from (the code of the stage the user was looking at), and either date and note, or reason.
     * The target is never taken from the user, so there is no way to ask for a jump.
     */
    @Transactional
    public void move(UUID userId, UUID caseId, Map<String, Object> data) {
        access.requireEditor(userId, caseId);
        jdbc.queryForList("select 1 from casework.cases where case_id = :id for update", Map.of("id", caseId));
        boolean back = "back".equals(data.get("move"));
        if (!back && !"forward".equals(data.get("move"))) throw new Problem(HttpStatus.BAD_REQUEST, "one_stage_at_a_time", "A case moves one stage forward or back at a time");
        if (back && !access.isSeniorOfficer(userId)) throw new Problem(HttpStatus.FORBIDDEN, "senior_moves_back", "Only a DSP, Additional SP or SP can move a case back");
        List<Stage> stages = stages(caseId);
        Stage from = current(stages).orElseThrow(() -> new Problem(HttpStatus.CONFLICT, "no_stage", "This case has no stage"));
        if (!from.code().equals(data.get("from"))) throw new Problem(HttpStatus.CONFLICT, "stage_changed", "The stage has changed since you opened this page. Open the case again.");
        if (from.code().equals(INVESTIGATION)) throw new Problem(HttpStatus.CONFLICT, "investigation_needs_closure", "A case can leave Investigation only through approved closure");
        assignment.requireStarted(caseId);
        Stage to = (back ? previous(stages) : next(stages)).orElseThrow(() -> back
                ? new Problem(HttpStatus.CONFLICT, "first_stage", "This is the first stage of this case")
                : new Problem(HttpStatus.CONFLICT, "last_stage", "This is the last stage of this case"));
        if (to.code().equals(INVESTIGATION) && back) throw new Problem(HttpStatus.CONFLICT, "needs_reopening", "Only a DIG or above can reopen an investigation, with a reason");

        FieldReader form = new FieldReader(clock);
        String text = form.text(back ? "reason" : "note", data.get(back ? "reason" : "note"), true, 1000);
        LocalDate today = LocalDate.now(clock.withZone(FieldReader.INDIA)), date = back ? today : form.date("date", data.get("date"), true, true);
        OffsetDateTime started = jdbc.queryForList("select max(started_at) from workflow.case_stages where case_id = :id and stage_id = :stage",
                Map.of("id", caseId, "stage", from.id()), OffsetDateTime.class).getFirst();
        if (!back && form.errors.isEmpty() && started != null && date.isBefore(started.atZoneSameInstant(FieldReader.INDIA).toLocalDate())) form.errors.put("date", "before_stage_start");
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);

        // Today means now. An earlier day means its beginning, but never before the present stage began.
        OffsetDateTime at = date.equals(today) ? OffsetDateTime.now(clock) : date.atStartOfDay(FieldReader.INDIA).toOffsetDateTime();
        if (started != null && at.isBefore(started) && !date.equals(today)) at = started;
        enter(userId, caseId, from, to, at, date, text, back ? "stage_moved_back" : "stage_changed", back ? "stage_back" : "stage_change");
    }

    /** Ends the visit to one stage and starts the next. The caller has checked the rules and locked the case. */
    void enter(UUID userId, UUID caseId, Stage from, Stage to, OffsetDateTime at, LocalDate date, String text, String event, String action) {
        MapSqlParameterSource values = new MapSqlParameterSource("id", caseId).addValue("stage", to.id()).addValue("user", userId).addValue("text", text)
                .addValue("at", at, Types.TIMESTAMP_WITH_TIMEZONE).addValue("from", from.code()).addValue("to", to.code()).addValue("event", event)
                .addValue("date", date.toString());
        jdbc.update("update workflow.case_stages set status = 'completed', completed_at = :at where case_id = :id and status = 'in_progress'", values);
        jdbc.update("""
                update casework.cases set current_stage_id = :stage, updated_at = clock_timestamp(), updated_by = :user,
                    status = case :to when 'INVESTIGATION' then 'investigation' when 'CHARGESHEET_FILING' then 'chargesheet_preparation' when 'COURT_FILING' then 'court_filing'
                             when 'JUDGEMENT' then 'disposed' else 'registered' end,
                    closed_at = case when :to = 'JUDGEMENT' then cast(:at as timestamptz) end where case_id = :id
                """, values);
        jdbc.update("""
                insert into workflow.case_stages(case_id, step_id, stage_id, status, started_at, completed_at, due_at, owner_user_id, owner_unit_id, notes)
                select c.case_id, d.step_id, s.stage_id, case when s.is_terminal then 'completed' else 'in_progress' end, :at, case when s.is_terminal then cast(:at as timestamptz) end,
                       case when not s.is_terminal then cast(:at as timestamptz) + d.default_sla end,
                       (select a.user_id from casework.case_assignments a where a.case_id = c.case_id and a.effective_to is null and a.status = 'active' order by a.assigned_at desc limit 1),
                       c.primary_unit_id, :text
                from casework.cases c cross join ref.lifecycle_stages s
                left join lateral (select d.step_id, d.default_sla from workflow.definition_steps d join workflow.definitions w using (workflow_id)
                                   where d.stage_id = s.stage_id and (w.applies_to_case_type_id = c.case_type_id or w.applies_to_case_type_id is null) and w.is_active
                                   order by (w.applies_to_case_type_id is null), w.version desc, w.code limit 1) d on true
                where c.case_id = :id and s.stage_id = :stage
                """, values);
        jdbc.update("""
                insert into workflow.events(case_id, event_type, from_status, to_status, reason, details, actor_id)
                values (:id, :event, :from, :to, :text, jsonb_build_object('stage', cast(:to as text), 'date', cast(:date as text)), :user)
                """, values);
        audit.record(userId, action, "case", caseId, caseId, Map.of("stage", from.name()), Map.of("stage", to.name(), "date", date.toString()), text);
    }
}
