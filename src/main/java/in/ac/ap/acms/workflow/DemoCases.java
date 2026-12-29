package in.ac.ap.acms.workflow;

import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.demo.DemoProblem;
import in.ac.ap.acms.demo.DemoUsers;
import in.ac.ap.acms.registration.FieldReader;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * Prepares the sample cases of the demo. Only DemoCommand uses this, and only in demo mode.
 * Cases and tasks go through the same services as on the screen, checked with the rights of the officer who could do it there. The records name the system and who approved it, never that officer.
 */
public class DemoCases {
    /** The only case that can be put back. It has no evidence, so its closure can be practised from beginning to end. */
    static final String PRACTICE = "DEMO-013";

    /** daysAfter: the due date, counted from the demo day. listed: whether resetting the demo dates changes it. */
    private record Sample(String caseNo, int daysAfter, boolean listed) {
    }

    private record SampleTask(String caseNo, String title, String description, int daysAfter) {
    }

    private static final List<Sample> SAMPLES = List.of(
            new Sample(PRACTICE, -10, true), new Sample("DEMO-011", -5, true), new Sample("ACB/2026/00103", -2, true),
            new Sample("ACB/2026/00102", 1, true), new Sample("DEMO-014", 2, true), new Sample("ACB/2026/00108", 3, true),
            new Sample("ACB/2026/00105", 10, true), new Sample("ACB/2026/00107", 17, true), new Sample("ACB/2026/00104", 30, true), new Sample("ACB/2026/00106", 45, true),
            new Sample("ACB/2026/00101", 60, false), new Sample("DEMO-004", 60, false), new Sample("DEMO-008", 60, false));
    private static final List<SampleTask> TASKS = List.of(
            new SampleTask("DEMO-014", "Read the witness list again", "Fictional demo task. Check that every witness on the list has a statement.", 7),
            new SampleTask(PRACTICE, "List the papers of the enquiry", "Fictional demo task. Write down which papers about the purchase were seen.", 6),
            new SampleTask("ACB/2026/00108", "Compare the token register with the counter", "Fictional demo task. Note any token that was not called.", 8));
    /** The other time limits of these cases must not disturb the approved picture, so they end long after the demo day. */
    private static final int STEP_DAYS = 90;

    private final JdbcTemplate jdbc;
    private final AssignmentService assignment;
    private final TaskService tasks;
    private final WorkflowService workflow;
    private final DeadlineService deadlines;
    private final AuditLog audit;
    private final Clock clock;

    DemoCases(JdbcTemplate jdbc, AssignmentService assignment, TaskService tasks, WorkflowService workflow, DeadlineService deadlines, AuditLog audit, Clock clock) {
        this.jdbc = jdbc;
        this.assignment = assignment;
        this.tasks = tasks;
        this.workflow = workflow;
        this.deadlines = deadlines;
        this.audit = audit;
        this.clock = clock;
    }

    // ---------- Moving the cases ----------

    /** Safe to run again: a case that Arjun has already is left alone. The dates are set at the end for all listed cases. */
    @Transactional
    public List<String> move(LocalDate demoDay) {
        if (jdbc.queryForObject("select count(*) from iam.users where login_name <> all(string_to_array(?, ',')) and is_active and created_at < (select created_at from iam.users where login_name = ?)", Integer.class,
                String.join(",", DemoUsers.DIRECTOR, DemoUsers.SENIOR, DemoUsers.INSPECTOR, DemoUsers.ADMINISTRATOR), DemoUsers.DIRECTOR) > 0)
            throw new DemoProblem("First archive the other users");
        List<String> done = new ArrayList<>();
        for (Sample sample : SAMPLES) {
            UUID caseId = caseId(sample.caseNo());
            AssignmentService.Officer old = assignment.current(caseId).orElse(null);
            if (old != null && !old.suggestion() && old.userId().equals(user(DemoUsers.INSPECTOR))) done.add(sample.caseNo() + ": is with Arjun already");
            else done.add(sample.caseNo() + ": moved from " + (old == null ? "nobody" : old.name()) + " to Arjun, due " + giveToArjun(caseId, old, demoDay.plusDays(sample.daysAfter())));
        }
        for (SampleTask task : TASKS) {
            UUID caseId = caseId(task.caseNo());
            if (!jdbc.queryForList("select 1 from workflow.tasks where case_id = ? and title = ? and created_by = ?", caseId, task.title(), user(DemoUsers.SYSTEM)).isEmpty()) continue;
            tasks.create(actor(caseId), caseId, Map.of("title", task.title(), "description", task.description(), "ownerId", user(DemoUsers.INSPECTOR), "dueOn", notPast(demoDay.plusDays(task.daysAfter())), "priority", "normal"));
            done.add(task.caseNo() + ": task added");
        }
        done.addAll(resetDates(demoDay));
        return done;
    }

    /** Through the assignment form's own rules. The form refuses a past date, so an overdue case starts with today and gets its date afterwards. */
    private LocalDate giveToArjun(UUID caseId, AssignmentService.Officer old, LocalDate dueOn) {
        LocalDate date = notPast(dueOn);
        assignment.assign(actor(caseId), caseId, Map.of("from", old == null ? "" : old.assignmentId(), "officerId", user(DemoUsers.INSPECTOR), "dueOn", date,
                "instructions", "Fictional demo instructions: read the file and record your progress.", "reason", "Sample case given to the demo Inspector",
                "handover", "Demo setup: nothing was handed over in person. " + DemoUsers.APPROVED));
        deadlines.settle(caseId);
        return date;
    }

    /** Lakshmi, where the screen would let her assign. Vikram for the Discreet Enquiry, which she cannot open until it is with Arjun. */
    private Actor actor(UUID caseId) {
        UUID senior = user(DemoUsers.SENIOR);
        return new Actor(assignment.canAssign(senior, caseId) ? senior : user(DemoUsers.DIRECTOR), user(DemoUsers.SYSTEM), "Demo setup. " + DemoUsers.APPROVED);
    }

    // ---------- The demo dates ----------

    /** Changes only the listed cases, and leaves out one that is closed or past Investigation. */
    @Transactional
    public List<String> resetDates(LocalDate demoDay) {
        List<String> done = new ArrayList<>();
        for (Sample sample : SAMPLES) if (sample.listed()) done.add(resetDate(sample, demoDay));
        if (!demoDay.equals(today())) done.add("Overdue and due soon are worked out every day, so the cases look as planned on " + demoDay + ", not today.");
        return done;
    }

    private String resetDate(Sample sample, LocalDate demoDay) {
        UUID caseId = caseId(sample.caseNo()), system = user(DemoUsers.SYSTEM);
        jdbc.queryForList("select 1 from casework.cases where case_id = ? for update", caseId);
        AssignmentService.Officer officer = assignment.current(caseId).orElse(null);
        if (officer == null || officer.suggestion() || !workflow.isInvestigationRunning(caseId)) return sample.caseNo() + ": left out, because its investigation is not running";
        LocalDate dueOn = demoDay.plusDays(sample.daysAfter());
        String reason = DemoUsers.reason("Dates for the demo day " + demoDay);
        jdbc.update("update casework.case_assignments set due_on = ? where assignment_id = ?", dueOn, officer.assignmentId());
        // The stage has a date of its own on the page. The two must not contradict each other.
        jdbc.update("update workflow.case_stages set due_at = ? where case_id = ? and status = 'in_progress' and due_at is not null", dueOn.atStartOfDay(FieldReader.INDIA).toOffsetDateTime(), caseId);
        for (WorkflowService.Step step : workflow.steps(caseId))
            if (step.state().equals("current") && !step.code().equals("closure"))
                jdbc.update("insert into workflow.deadline_extensions(case_id, step_code, due_on, reason, set_by) values (?, ?, ?, ?, ?)", caseId, step.code(), demoDay.plusDays(STEP_DAYS), reason, system);
        for (SampleTask task : TASKS) if (task.caseNo().equals(sample.caseNo()))
            jdbc.update("update workflow.tasks set due_at = ? where case_id = ? and title = ? and created_by = ? and status <> 'completed' and set_aside_at is null", demoDay.plusDays(task.daysAfter()).atStartOfDay(FieldReader.INDIA).toOffsetDateTime(), caseId, task.title(), system);
        forgetReminders(caseId, "The demo dates were set again");
        jdbc.update("insert into workflow.events(case_id, event_type, reason, details, actor_id) values (?, 'demo_dates_set', ?, jsonb_build_object('date', ?::text), ?)", caseId, reason, dueOn.toString(), system);
        audit.record(system, "reset_demo_dates", "case", caseId, caseId, Map.of("dueOn", Objects.toString(officer.dueOn(), "none")), Map.of("dueOn", dueOn.toString(), "demoDay", demoDay.toString()), reason);
        deadlines.check(caseId);
        return sample.caseNo() + ": due " + dueOn;
    }

    /** A date alerts only once. For the next demo the same date must alert again, so the old entries give up their key. They stay in the bell as read. */
    private void forgetReminders(UUID caseId, String why) {
        jdbc.update("""
                update workflow.escalations set source_key = source_key || ':before:' || gen_random_uuid(), status = 'resolved', resolved_at = coalesce(resolved_at, now()),
                    resolution = coalesce(resolution, ?) where case_id = ? and source_key is not null and source_key not like '%:before:%'
                """, why, caseId);
        jdbc.update("update iam.notifications set source_key = source_key || ':before:' || gen_random_uuid(), read_at = coalesce(read_at, now()) where case_id = ? and source_key is not null and source_key not like '%:before:%'", caseId);
    }

    // ---------- Practising closure again ----------

    /** Nothing is deleted. What the practice added is set aside, and the case history and the audit log keep every entry. */
    @Transactional
    public List<String> restart(String caseNo, LocalDate demoDay) {
        if (!PRACTICE.equals(caseNo)) throw new DemoProblem("Only " + PRACTICE + " can be put back, because it is the case for practising closure");
        UUID caseId = caseId(PRACTICE), system = user(DemoUsers.SYSTEM), arjun = user(DemoUsers.INSPECTOR);
        String reason = DemoUsers.reason("Closure practice starts again");
        Map<String, Object> before = jdbc.queryForMap("select c.status, s.name stage from casework.cases c join ref.lifecycle_stages s on s.stage_id = c.current_stage_id where case_id = ? for update of c", caseId);
        if (jdbc.queryForList("select 1 from workflow.tasks where case_id = ? and created_by = ?", caseId, system).isEmpty()) throw new DemoProblem("First move the cases");

        jdbc.update("update workflow.closure_requests set status = 'returned', decided_by = ?, decided_at = now(), comments = ? where case_id = ? and status = 'pending'", system, reason, caseId);
        jdbc.update("update workflow.closure_requests set reopened_by = ?, reopened_at = now(), reopen_reason = ? where case_id = ? and status = 'approved' and reopened_at is null", system, reason, caseId);
        setAsideEvidence(caseId, system, reason);
        jdbc.update("update docs.documents set status = 'withdrawn' where document_id in (select report_document_id from workflow.closure_requests where case_id = ? and set_aside_at is null)", caseId);
        jdbc.update("update docs.documents set status = 'withdrawn' where document_id in (select document_id from docs.drafts where case_id = ? and document_id is not null)", caseId);
        for (String table : List.of("workflow.closure_requests", "workflow.progress_notes", "docs.drafts")) jdbc.update("update " + table + " set set_aside_at = now() where case_id = ? and set_aside_at is null", caseId);
        jdbc.update("update workflow.tasks set set_aside_at = now() where case_id = ? and created_by is distinct from ? and set_aside_at is null", caseId, system);
        jdbc.update("update workflow.tasks set status = 'open', completed_at = null, assigned_user_id = ?, priority = 'normal' where case_id = ? and created_by = ?", arjun, caseId, system);

        backToInvestigation(caseId, system, reason);
        jdbc.update("insert into workflow.events(case_id, event_type, reason, actor_id) values (?, 'demo_restarted', ?, ?)", caseId, reason, system);
        forgetReminders(caseId, "The closure practice started again");
        AssignmentService.Officer officer = assignment.current(caseId).orElse(null);
        if (officer == null || officer.suggestion() || !officer.userId().equals(arjun)) giveToArjun(caseId, officer, today());
        audit.record(system, "restart_demo_case", "case", caseId, caseId, before, jdbc.queryForMap("select c.status, s.name stage from casework.cases c join ref.lifecycle_stages s on s.stage_id = c.current_stage_id where case_id = ?", caseId), reason);
        return List.of(PRACTICE + ": back in Investigation, with Arjun and one open task", resetDate(SAMPLES.getFirst(), demoDay));
    }

    private void backToInvestigation(UUID caseId, UUID system, String reason) {
        List<WorkflowService.Stage> stages = workflow.stages(caseId);
        WorkflowService.Stage now = WorkflowService.current(stages).orElseThrow(), investigation = stages.stream().filter(s -> s.code().equals(WorkflowService.INVESTIGATION)).findFirst().orElseThrow();
        boolean running = now.code().equals(WorkflowService.INVESTIGATION) && !jdbc.queryForList("select 1 from workflow.case_stages where case_id = ? and status = 'in_progress'", caseId).isEmpty();
        if (running) return;
        workflow.enter(system, caseId, now, investigation, OffsetDateTime.now(clock), today(), reason, "case_reopened", "stage_back");
        // The days in this stage count from the first visit again.
        jdbc.update("update workflow.case_stages set started_at = (select min(started_at) from workflow.case_stages where case_id = ? and stage_id = ?), notes = null where case_id = ? and status = 'in_progress'", caseId, investigation.id(), caseId);
    }

    private void setAsideEvidence(UUID caseId, UUID system, String reason) {
        for (UUID item : jdbc.queryForList("select evidence_id from docs.evidence_items where case_id = ? and set_aside_at is null", UUID.class, caseId)) {
            jdbc.update("update docs.evidence_transfers set status = 'cancelled', ended_at = now() where evidence_id = ? and status = 'sent'", item);
            jdbc.update("update docs.outside_transfers set returned_on = ?, return_note = ?, return_recorded_by = ?, return_recorded_at = now() where evidence_id = ? and returned_on is null", today(), reason, system, item);
            if (jdbc.update("update docs.evidence_items set custody_status = 'withdrawn', withdrawn_at = now(), withdrawn_by = ?, withdrawal_reason = ? where evidence_id = ? and custody_status <> 'withdrawn'", system, reason, item) == 1)
                jdbc.update("insert into docs.evidence_custody_events(evidence_id, event_type, from_custodian_id, recorded_by, notes) select evidence_id, 'withdrawn', current_custodian_id, ?, ? from docs.evidence_items where evidence_id = ?", system, reason, item);
            jdbc.update("update docs.documents set status = 'withdrawn' where document_id = (select document_id from docs.evidence_items where evidence_id = ?)", item);
            jdbc.update("update docs.evidence_items set set_aside_at = now() where evidence_id = ?", item);
        }
    }

    // ---------- Helpers ----------

    private UUID caseId(String caseNo) {
        return jdbc.queryForList("select case_id from casework.cases where case_no = ?", UUID.class, caseNo).stream().findFirst().orElseThrow(() -> new DemoProblem("There is no case " + caseNo));
    }

    private UUID user(String login) {
        return DemoUsers.find(jdbc, login).orElseThrow(() -> new DemoProblem("There is no user " + login + ". First create the demo users"));
    }

    private LocalDate notPast(LocalDate day) {
        return day.isBefore(today()) ? today() : day;
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(FieldReader.INDIA));
    }
}
