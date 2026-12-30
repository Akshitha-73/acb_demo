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

import java.sql.Types;
import java.time.Clock;
import java.time.LocalDate;
import java.util.*;

/** The tasks and progress notes of a case. The rules are in docs/decisions.md. */
@Service
public class TaskService {
    private static final Set<String> STATUSES = Set.of("open", "in_progress", "completed");

    private final NamedParameterJdbcTemplate jdbc;
    private final CaseAccess access;
    private final AssignmentService assignment;
    private final NotificationService notifications;
    private final DeadlineService deadlines;
    private final AuditLog audit;
    private final Clock clock;

    TaskService(NamedParameterJdbcTemplate jdbc, CaseAccess access, AssignmentService assignment, NotificationService notifications, DeadlineService deadlines, AuditLog audit, Clock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.assignment = assignment;
        this.notifications = notifications;
        this.deadlines = deadlines;
        this.audit = audit;
        this.clock = clock;
    }

    // ---------- Reading ----------

    /** The tasks and notes part of the case page. The caller has checked that the user can read the case. */
    public Map<String, Object> view(UUID userId, UUID caseId) {
        boolean editor = access.canEditCase(userId, caseId) && assignment.hasStarted(caseId), senior = editor && access.isSeniorOfficer(userId);
        LocalDate today = today();
        List<Map<String, Object>> tasks = jdbc.queryForList("""
                select t.task_id::text id, t.title, t.description, t.status, t.priority, t.assigned_user_id::text "ownerId", o.display_name owner, b.display_name "createdBy",
                       (t.due_at at time zone 'Asia/Kolkata')::date::text "dueOn", (t.completed_at at time zone 'Asia/Kolkata')::date::text "completedOn"
                from workflow.tasks t left join iam.users o on o.user_id = t.assigned_user_id left join iam.users b on b.user_id = t.created_by
                where t.case_id = :id and t.set_aside_at is null order by (t.status = 'completed'), t.due_at nulls last, t.created_at, t.title
                """, Map.of("id", caseId));
        for (Map<String, Object> task : tasks) {
            boolean own = userId.toString().equals(task.get("ownerId"));
            task.put("overdue", !task.get("status").equals("completed") && task.get("dueOn") != null && LocalDate.parse((String) task.get("dueOn")).isBefore(today));
            task.put("canUpdate", editor);
            task.put("canChange", senior && !own && !task.get("status").equals("completed"));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("tasks", tasks);
        result.put("notes", jdbc.queryForList("""
                select n.note_id::text id, n.noted_on::text "on", n.note_text text, u.display_name author, to_char(n.written_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "writtenAt",
                       n.corrects_note_id::text corrects, w.noted_on::text "correctsOn", exists (select 1 from workflow.progress_notes c where c.corrects_note_id = n.note_id) corrected
                from workflow.progress_notes n join iam.users u on u.user_id = n.written_by left join workflow.progress_notes w on w.note_id = n.corrects_note_id
                where n.case_id = :id and n.set_aside_at is null order by n.noted_on desc, n.written_at desc
                """, Map.of("id", caseId)));
        result.put("canAdd", editor);
        result.put("owners", editor ? owners(caseId) : List.of());
        result.put("today", today.toString());
        return result;
    }

    /** The people who can change the case: its officer and its senior officers. */
    private List<Map<String, Object>> owners(UUID caseId) {
        Map<String, String> people = new LinkedHashMap<>();
        assignment.current(caseId).ifPresent(o -> people.put(o.userId().toString(), o.name()));
        access.seniorOfficers(caseId).forEach(p -> people.put(p.userId().toString(), p.name()));
        return people.entrySet().stream().map(e -> Map.<String, Object>of("id", e.getKey(), "name", e.getValue())).toList();
    }

    // ---------- Tasks ----------

    @Transactional
    public void create(UUID userId, UUID caseId, Map<String, Object> data) {
        create(Actor.of(userId), caseId, data);
    }

    @Transactional
    void create(Actor actor, UUID caseId, Map<String, Object> data) {
        UUID userId = actor.checked(), recorded = actor.recorded();
        requireWorkable(userId, caseId);
        access.requireNotAwaitingClosure(caseId);
        FieldReader form = new FieldReader(clock);
        String title = form.text("title", data.get("title"), true, 200), description = form.text("description", data.get("description"), false, 2000);
        UUID owner = form.id("ownerId", data.get("ownerId"), true);
        LocalDate dueOn = dueDate(form, data);
        String priority = form.priority("priority", data.get("priority"), true);
        String name = ownerName(form, caseId, owner);
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        UUID id = jdbc.queryForObject("""
                insert into workflow.tasks(case_id, case_stage_id, title, description, status, priority, assigned_user_id, created_by, due_at, created_in_app)
                values (:case, (select case_stage_id from workflow.case_stages where case_id = :case and status = 'in_progress'), :title, :description, 'open', :priority, :owner, :user, :due, true) returning task_id
                """, new MapSqlParameterSource("case", caseId).addValue("title", title).addValue("description", description, Types.VARCHAR).addValue("priority", priority).addValue("owner", owner)
                .addValue("user", recorded).addValue("due", startOf(dueOn), Types.TIMESTAMP_WITH_TIMEZONE), UUID.class);
        audit.record(recorded, "create_task", "task", id, caseId, null, values(title, "open", priority, name, dueOn.toString()), actor.reason("Task created"));
        notifications.tell(recorded, owner, caseId, id, NotificationService.Code.TASK_NEW);
    }

    /** A task from a workflow rule. The officer needs the same rights as for a task made by hand, but the rule is recorded and not the officer. rule: null for an own rule, whose name is private. */
    @Transactional
    public void createByRule(UUID officer, UUID caseId, String rule, Map<String, Object> data) {
        create(new Actor(officer, null, rule == null ? "Own workflow rule" : "Workflow rule: " + rule), caseId, data);
    }

    /**
     * The owner, the investigating officer or a senior officer changes the status. Only a senior officer who does not own the task changes its owner, due date or priority, with a reason.
     * data: status, or ownerId, dueOn, priority and reason.
     */
    @Transactional
    public void change(UUID userId, UUID taskId, Map<String, Object> data) {
        List<Map<String, Object>> found = jdbc.queryForList("""
                select t.case_id, t.title, t.status, t.priority, t.assigned_user_id, o.display_name owner, (t.due_at at time zone 'Asia/Kolkata')::date::text due
                from workflow.tasks t left join iam.users o on o.user_id = t.assigned_user_id where t.task_id = :id and t.set_aside_at is null for update of t
                """, Map.of("id", taskId));
        if (found.isEmpty() || !access.canReadCase(userId, (UUID) found.getFirst().get("case_id"))) throw new Problem(HttpStatus.NOT_FOUND, "task_not_found", "Task not found");
        Map<String, Object> task = found.getFirst();
        UUID caseId = (UUID) task.get("case_id"), owner = (UUID) task.get("assigned_user_id");
        requireWorkable(userId, caseId);
        access.requireNotAwaitingClosure(caseId);
        FieldReader form = new FieldReader(clock);
        Map<String, Object> before = values((String) task.get("title"), (String) task.get("status"), (String) task.get("priority"), (String) task.get("owner"), (String) task.get("due"));
        if (data.containsKey("status")) {
            String status = Objects.toString(data.get("status"), "");
            if (!STATUSES.contains(status)) form.errors.put("status", "unknown_choice");
            if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
            jdbc.update("update workflow.tasks set status = :status, completed_at = case when :status = 'completed' then now() end where task_id = :id", Map.of("status", status, "id", taskId));
            audit.record(userId, "update_task", "task", taskId, caseId, before, values((String) task.get("title"), status, (String) task.get("priority"), (String) task.get("owner"), (String) task.get("due")), "Task status changed");
            deadlines.settle(caseId);
            return;
        }
        if (!access.isSeniorOfficer(userId) || userId.equals(owner))
            throw new Problem(HttpStatus.FORBIDDEN, "senior_changes_task", "Only a DSP, Additional SP or SP who does not own the task can change its owner, due date or priority");
        if (task.get("status").equals("completed")) throw new Problem(HttpStatus.CONFLICT, "task_completed", "This task is completed");
        UUID newOwner = form.id("ownerId", data.get("ownerId"), true);
        LocalDate dueOn = dueDate(form, data);
        String priority = form.priority("priority", data.get("priority"), true), reason = form.text("reason", data.get("reason"), true, 1000), name = ownerName(form, caseId, newOwner);
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        jdbc.update("update workflow.tasks set assigned_user_id = :owner, due_at = :due, priority = :priority, created_in_app = true where task_id = :id",
                new MapSqlParameterSource("owner", newOwner).addValue("due", startOf(dueOn), Types.TIMESTAMP_WITH_TIMEZONE).addValue("priority", priority).addValue("id", taskId));
        audit.record(userId, "update_task", "task", taskId, caseId, before, values((String) task.get("title"), (String) task.get("status"), priority, name, dueOn.toString()), reason);
        deadlines.settle(caseId);
        notifications.tell(userId, newOwner, caseId, taskId, newOwner.equals(owner) ? NotificationService.Code.DATE_CHANGED : NotificationService.Code.TASK_NEW);
    }

    // ---------- Progress notes ----------

    /** data: on, text, and corrects (the ID of the wrong note) for a correction. A note is never changed or removed. */
    @Transactional
    public void addNote(UUID userId, UUID caseId, Map<String, Object> data) {
        requireWorkable(userId, caseId);
        FieldReader form = new FieldReader(clock);
        LocalDate on = form.date("on", data.get("on"), true, true);
        String text = form.text("text", data.get("text"), true, FieldReader.LONG_TEXT);
        UUID corrects = form.id("corrects", data.get("corrects"), false);
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        Map<String, Object> before = null;
        if (corrects != null) {
            // The case row is locked, so two corrections of one note cannot be saved together.
            List<Map<String, Object>> wrong = jdbc.queryForList("select noted_on::text \"on\", note_text text, exists (select 1 from workflow.progress_notes c where c.corrects_note_id = n.note_id) corrected from workflow.progress_notes n where note_id = :id and case_id = :case and set_aside_at is null",
                    Map.of("id", corrects, "case", caseId));
            if (wrong.isEmpty()) throw new Problem(HttpStatus.NOT_FOUND, "note_not_found", "Note not found");
            before = new LinkedHashMap<>(wrong.getFirst());
            if ((Boolean) before.remove("corrected")) throw new Problem(HttpStatus.CONFLICT, "note_corrected", "This note was already corrected. Correct the newer note instead.");
        }
        UUID id = jdbc.queryForObject("insert into workflow.progress_notes(case_id, noted_on, note_text, corrects_note_id, written_by) values (:case, :on, :text, :corrects, :user) returning note_id",
                new MapSqlParameterSource("case", caseId).addValue("on", on, Types.DATE).addValue("text", text).addValue("corrects", corrects, Types.OTHER).addValue("user", userId), UUID.class);
        audit.record(userId, corrects == null ? "add_note" : "correct_note", "progress_note", id, caseId, before, Map.of("on", on.toString(), "text", text), corrects == null ? "Progress note added" : "Progress note corrected by a new note");
    }

    // ---------- Helpers ----------

    private void requireWorkable(UUID userId, UUID caseId) {
        access.requireEditor(userId, caseId);
        jdbc.queryForList("select 1 from casework.cases where case_id = :id for update", Map.of("id", caseId));
        assignment.requireStarted(caseId);
    }

    private LocalDate dueDate(FieldReader form, Map<String, Object> data) {
        LocalDate dueOn = form.date("dueOn", data.get("dueOn"), true, false);
        if (dueOn != null && dueOn.isBefore(today())) form.errors.put("dueOn", "date_in_past");
        return dueOn;
    }

    private String ownerName(FieldReader form, UUID caseId, UUID owner) {
        if (owner == null) return null;
        String name = owners(caseId).stream().filter(o -> o.get("id").equals(owner.toString())).map(o -> (String) o.get("name")).findFirst().orElse(null);
        if (name == null) form.errors.put("ownerId", "unknown_choice");
        return name;
    }

    private static Map<String, Object> values(String title, String status, String priority, String owner, String dueOn) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("title", title);
        result.put("status", status);
        result.put("priority", priority);
        result.put("owner", owner);
        result.put("dueOn", dueOn);
        return result;
    }

    private static java.time.OffsetDateTime startOf(LocalDate day) {
        return day.atStartOfDay(FieldReader.INDIA).toOffsetDateTime();
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(FieldReader.INDIA));
    }
}
