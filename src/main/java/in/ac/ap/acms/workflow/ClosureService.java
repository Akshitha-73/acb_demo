package in.ac.ap.acms.workflow;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.evidence.CaseFiles;
import in.ac.ap.acms.registration.CaseForm;
import in.ac.ap.acms.registration.FieldReader;
import in.ac.ap.acms.registration.InvalidForm;
import in.ac.ap.acms.workflow.NotificationService.Code;
import in.ac.ap.acms.workflow.WorkflowService.Closure;
import in.ac.ap.acms.workflow.WorkflowService.Stage;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.sql.Types;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

/** The end of an investigation: the officer asks, an SP or above decides, and a DIG or above can reopen. The rules are in docs/decisions.md. */
@Service
public class ClosureService {
    private static final String CHARGESHEET = "CHARGESHEET_FILING";
    private static final String OUTSIDE_WARNING = "Chargesheet recommended while evidence is with an outside office";
    private static final String[] REOPENING_RANKS = {"DIG", "IG", "ADG", "DG"};

    /** What still stands in the way. An item that is outside is accounted for, but it must be back before a case is closed for good. */
    private record Checklist(List<String> openTasks, List<String> evidence, List<String> outside) {
        boolean ready(String outcome) {
            return openTasks.isEmpty() && evidence.isEmpty() && (outside.isEmpty() || "chargesheet".equals(outcome));
        }
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final CaseAccess access;
    private final AssignmentService assignment;
    private final WorkflowService workflow;
    private final DeadlineService deadlines;
    private final NotificationService notifications;
    private final CaseFiles files;
    private final TransactionTemplate transaction;
    private final AuditLog audit;
    private final Clock clock;

    ClosureService(NamedParameterJdbcTemplate jdbc, CaseAccess access, AssignmentService assignment, WorkflowService workflow, DeadlineService deadlines, NotificationService notifications, CaseFiles files, TransactionTemplate transaction, AuditLog audit, Clock clock) {
        this.transaction = transaction;
        this.jdbc = jdbc;
        this.access = access;
        this.assignment = assignment;
        this.workflow = workflow;
        this.deadlines = deadlines;
        this.notifications = notifications;
        this.files = files;
        this.audit = audit;
        this.clock = clock;
    }

    // ---------- Reading ----------

    /** The closure part of the case page. The caller has checked that the user can read the case. */
    public Map<String, Object> view(UUID userId, UUID caseId) {
        Map<String, Object> result = new LinkedHashMap<>();
        Closure live = workflow.closure(caseId).orElse(null);
        boolean investigating = !access.isClosed(caseId) && isAt(caseId, WorkflowService.INVESTIGATION), waiting = live != null && live.is("pending"), officer = isOfficer(userId, caseId);
        Checklist open = investigating ? checklist(caseId) : new Checklist(List.of(), List.of(), List.of());
        result.put("investigating", investigating);
        result.put("canRequest", investigating && !waiting && officer && assignment.hasStarted(caseId));
        result.put("canDecide", waiting && mayDecide(userId, caseId, live));
        result.put("ownRequest", waiting && (officer || userId.equals(live.requestedBy())));
        result.put("requestId", waiting ? live.id().toString() : null);
        result.put("outcomes", outcomes(caseId));
        result.put("openTasks", open.openTasks());
        result.put("approvedReports", investigating && officer ? approvedReports(caseId) : List.of());
        result.put("evidence", open.evidence());
        result.put("outside", open.outside());
        Stage back = access.hasRank(userId, REOPENING_RANKS) ? reopensTo(caseId).orElse(null) : null;
        result.put("reopenTo", back == null ? null : back.code());
        result.put("needsDueDate", back != null && needsDueDate(caseId, back));
        result.put("mustRegister", workflow.mustRegister(caseId, live));
        result.put("requests", jdbc.queryForList("""
                select q.outcome, q.summary, q.report_document_id::text "reportId", r.display_name "requestedBy", to_char(q.requested_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "requestedAt", q.status, d.display_name "decidedBy",
                       to_char(q.decided_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "decidedAt", q.comments, o.display_name "reopenedBy", to_char(q.reopened_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "reopenedAt", q.reopen_reason "reopenReason",
                       array_to_string(q.outside_items, chr(10)) "outsideItems", q.outside_reason "outsideReason"
                from workflow.closure_requests q join iam.users r on r.user_id = q.requested_by left join iam.users d on d.user_id = q.decided_by left join iam.users o on o.user_id = q.reopened_by
                where q.case_id = :id and q.set_aside_at is null order by q.requested_at desc
                """, Map.of("id", caseId)));
        return result;
    }

    /** Approved documents that can be the final report. */
    private List<Map<String, Object>> approvedReports(UUID caseId) {
        return jdbc.queryForList("select document_id::text id, document_no \"no\", title from docs.drafts where case_id = :id and status = 'approved' and set_aside_at is null and draft_type in ('enquiry_report', 'chargesheet_draft', 'other_document') order by decided_at desc", Map.of("id", caseId));
    }

    private Checklist checklist(UUID caseId) {
        Map<String, Object> id = Map.of("id", caseId);
        return new Checklist(jdbc.queryForList("select title from workflow.tasks where case_id = :id and status <> 'completed' and set_aside_at is null order by due_at nulls last, title", id, String.class),
                jdbc.queryForList("""
                        select coalesce(e.evidence_no, e.evidence_type) from docs.evidence_items e where e.case_id = :id and e.custody_status <> 'withdrawn'
                          and (e.current_custodian_id is null or exists (select 1 from docs.evidence_transfers t where t.evidence_id = e.evidence_id and t.status = 'sent')) order by 1
                        """, id, String.class),
                jdbc.queryForList("select coalesce(e.evidence_no, e.evidence_type) || ' · ' || x.organisation from docs.outside_transfers x join docs.evidence_items e using (evidence_id) where e.case_id = :id and x.returned_on is null order by 1", id, String.class));
    }

    private List<String> outcomes(UUID caseId) {
        List<String> result = new ArrayList<>();
        if (workflow.stages(caseId).stream().anyMatch(s -> s.code().equals(CHARGESHEET) && s.applies())) result.add("chargesheet");
        result.add("no_action");
        String type = jdbc.queryForObject("select t.code from casework.cases c join ref.case_types t using (case_type_id) where c.case_id = :id", Map.of("id", caseId), String.class);
        if (CaseForm.of(type).filter(CaseForm::canLeadToCase).isPresent()) result.add("register_case");
        return result;
    }

    private boolean isAt(UUID caseId, String stage) {
        return WorkflowService.current(workflow.stages(caseId)).filter(s -> s.code().equals(stage)).isPresent();
    }

    private boolean isOfficer(UUID userId, UUID caseId) {
        return assignment.current(caseId).filter(o -> !o.suggestion() && o.userId().equals(userId)).isPresent();
    }

    /** Never the officer of the case, nor the person who asked, whatever their rank. */
    private boolean mayDecide(UUID userId, UUID caseId, Closure closure) {
        return access.hasRank(userId, CaseAccess.CLOSURE_RANKS) && !userId.equals(closure.requestedBy()) && assignment.current(caseId).filter(o -> o.userId().equals(userId)).isEmpty();
    }

    // ---------- Asking ----------

    /** data: outcome, summary, and outsideReason if a chargesheet is recommended while evidence is still outside. The final report is a file, or approvedReport: the ID of a document that was approved in the app. */
    public void request(UUID userId, UUID caseId, Map<String, String> data, MultipartFile report) throws IOException {
        requireAsker(userId, caseId);
        FieldReader form = new FieldReader(clock);
        String outcome = form.text("outcome", data.get("outcome"), true, 50), summary = form.text("summary", data.get("summary"), true, FieldReader.LONG_TEXT);
        if (outcome != null && !outcomes(caseId).contains(outcome)) form.errors.put("outcome", "unknown_choice");
        String outsideReason = form.text("outsideReason", data.get("outsideReason"), false, 1000);
        if (form.errors.isEmpty()) outsideOrStop(caseId, outcome, outsideReason);
        String caseNo = jdbc.queryForObject("select case_no from casework.cases where case_id = :id", Map.of("id", caseId), String.class);
        List<String> outside = new ArrayList<>();
        Runnable firstCheck = () -> {
            lock(caseId);
            requireAsker(userId, caseId);
            outside.addAll(outsideOrStop(caseId, outcome, outsideReason));
        };
        java.util.function.Consumer<UUID> record = document -> {
            UUID id = jdbc.queryForObject("insert into workflow.closure_requests(case_id, outcome, summary, report_document_id, requested_by, outside_items, outside_reason) values (:case, :outcome, :summary, :document, :user, cast(:outside as text[]), :reason) returning request_id",
                    new MapSqlParameterSource("case", caseId).addValue("outcome", outcome).addValue("summary", summary).addValue("document", document).addValue("user", userId)
                            .addValue("outside", outside.toArray(String[]::new), Types.ARRAY).addValue("reason", outside.isEmpty() ? null : outsideReason, Types.VARCHAR), UUID.class);
            event(caseId, "closure_requested", null, outcome, summary, userId);
            Map<String, Object> after = new LinkedHashMap<>(Map.of("request", id.toString(), "outcome", outcome, "summary", summary, "openTasks", 0, "evidence", "accounted for", "finalReport", document.toString()));
            if (!outside.isEmpty()) {
                after.put("warning", OUTSIDE_WARNING);
                after.put("evidenceOutside", List.copyOf(outside));
                after.put("outsideReason", outsideReason);
            }
            audit.record(userId, "request_closure", "case", caseId, caseId, null, after, "Closure requested");
            deadlines.settle(caseId);
            access.closureApprovers(caseId).forEach(p -> notifications.tell(userId, p.userId(), caseId, null, Code.CLOSURE_REQUESTED));
        };
        String approved = form.text("approvedReport", data.get("approvedReport"), false, 100);
        if (approved == null) {
            // Reading a large file takes time, so everything is checked again with the case locked.
            files.receiveFinalReport(userId, caseId, form, "file", report, caseNo + " · Final report", firstCheck, record);
            return;
        }
        UUID document = approvedReports(caseId).stream().map(r -> (String) r.get("id")).filter(approved::equals).findFirst().map(UUID::fromString).orElse(null);
        if (document == null) form.errors.put("approvedReport", "unknown_choice");
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        transaction.executeWithoutResult(status -> {
            firstCheck.run();
            record.accept(document);
        });
    }

    /** The evidence still outside. Only a chargesheet can be recommended then, and only with a reason. */
    private List<String> outsideOrStop(UUID caseId, String outcome, String reason) {
        Checklist open = checklist(caseId);
        if (!open.ready(outcome)) throw notReady();
        if (!open.outside().isEmpty() && reason == null) throw InvalidForm.wrong(Map.of("outsideReason", "required"));
        return open.outside();
    }

    private void requireAsker(UUID userId, UUID caseId) {
        access.requireOpen(userId, caseId);
        if (!isOfficer(userId, caseId)) throw new Problem(HttpStatus.FORBIDDEN, "officer_asks_closure", "Only the investigating officer can ask for closure");
        assignment.requireStarted(caseId);
        if (!isAt(caseId, WorkflowService.INVESTIGATION)) throw new Problem(HttpStatus.CONFLICT, "not_in_investigation", "Closure can be asked for only while the case is in Investigation");
        access.requireNotAwaitingClosure(caseId);
    }

    private static Problem notReady() {
        return new Problem(HttpStatus.CONFLICT, "closure_not_ready", "Finish every task and account for all evidence first");
    }

    // ---------- Deciding ----------

    /** data: requestId (the one the user was looking at), decision ("approve" or "return") and comments. */
    @Transactional
    public void decide(UUID userId, UUID caseId, Map<String, Object> data) {
        if (!access.hasRank(userId, CaseAccess.CLOSURE_RANKS)) throw new Problem(HttpStatus.FORBIDDEN, "cannot_decide_closure", "An SP or above decides about closure");
        access.requireOpen(userId, caseId);
        lock(caseId);
        Closure closure = workflow.closure(caseId).filter(c -> c.is("pending") && c.id().toString().equals(data.get("requestId")))
                .orElseThrow(() -> new Problem(HttpStatus.CONFLICT, "closure_changed", "This request was already decided. Open the case again."));
        if (!mayDecide(userId, caseId, closure)) throw new Problem(HttpStatus.FORBIDDEN, "own_closure", "The investigating officer cannot decide about the closure of their own case");
        boolean approve = "approve".equals(data.get("decision"));
        FieldReader form = new FieldReader(clock);
        if (!approve && !"return".equals(data.get("decision"))) form.errors.put("decision", "unknown_choice");
        String comments = form.text("comments", data.get("comments"), !approve, 2000);
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        if (approve && !checklist(caseId).ready(closure.outcome())) throw notReady();

        jdbc.update("update workflow.closure_requests set status = :status, decided_by = :user, decided_at = now(), comments = :comments where request_id = :id",
                new MapSqlParameterSource("status", approve ? "approved" : "returned").addValue("user", userId).addValue("comments", comments, Types.VARCHAR).addValue("id", closure.id()));
        event(caseId, approve ? "closure_approved" : "closure_returned", null, closure.outcome(), comments, userId);
        Map<String, Object> after = new LinkedHashMap<>(Map.of("closure", approve ? "approved" : "returned", "outcome", closure.outcome()));
        jdbc.query("select outside_items, outside_reason from workflow.closure_requests where request_id = :id and cardinality(outside_items) > 0", Map.of("id", closure.id()), r -> {
            after.put("warning", OUTSIDE_WARNING);
            after.put("evidenceOutside", List.of((String[]) r.getArray("outside_items").getArray()));
            after.put("outsideReason", r.getString("outside_reason"));
        });
        audit.record(userId, approve ? "approve_closure" : "return_closure", "case", caseId, caseId, Map.of("closure", "pending"), after, comments == null ? "Closure approved" : comments);
        if (approve) finish(userId, caseId, closure.outcome(), comments);
        deadlines.settle(caseId);
        Set<UUID> tell = new LinkedHashSet<>(List.of(closure.requestedBy()));
        assignment.current(caseId).ifPresent(o -> tell.add(o.userId()));
        tell.forEach(p -> notifications.tell(userId, p, caseId, null, approve ? Code.CLOSURE_APPROVED : Code.CLOSURE_RETURNED));
        if (approve && closure.outcome().equals("register_case"))
            assignment.current(caseId).ifPresent(o -> notifications.once(o.userId(), caseId, null, Code.REGISTER_CASE, null, null, "register:" + closure.id() + ":0"));
    }

    private void finish(UUID userId, UUID caseId, String outcome, String comments) {
        List<Stage> stages = workflow.stages(caseId);
        Stage now = WorkflowService.current(stages).orElseThrow();
        jdbc.update("update workflow.case_stages set outcome = :outcome where case_id = :id and status = 'in_progress'", Map.of("outcome", outcome, "id", caseId));
        if (outcome.equals("chargesheet")) {
            Stage to = stages.stream().filter(s -> s.code().equals(CHARGESHEET)).findFirst().orElseThrow();
            workflow.enter(userId, caseId, now, to, OffsetDateTime.now(clock), today(), comments == null ? "Closure approved: chargesheet recommended" : comments, "stage_changed", "stage_change");
            return;
        }
        Map<String, Object> values = Map.of("id", caseId, "user", userId, "at", OffsetDateTime.now(clock));
        String status = jdbc.queryForObject("select status from casework.cases where case_id = :id", values, String.class);
        jdbc.update("update workflow.case_stages set status = 'completed', completed_at = :at where case_id = :id and status = 'in_progress'", values);
        jdbc.update("update casework.cases set status = 'closed', closed_at = :at, updated_at = clock_timestamp(), updated_by = :user where case_id = :id", values);
        audit.record(userId, "close", "case", caseId, caseId, Map.of("status", status), Map.of("status", "closed", "outcome", outcome), "Case closed");
    }

    // ---------- Reopening ----------

    /** Where a case goes when it is reopened. A case at Chargesheet returns to Investigation, one at Judgement to the stage before it. Empty if there is nothing to reopen. */
    private Optional<Stage> reopensTo(UUID caseId) {
        List<Stage> stages = workflow.stages(caseId);
        Stage now = WorkflowService.current(stages).orElse(null);
        if (now == null) return Optional.empty();
        if (now.code().equals(CHARGESHEET)) return stages.stream().filter(s -> s.code().equals(WorkflowService.INVESTIGATION)).findFirst();
        if (!access.isClosed(caseId)) return Optional.empty();
        return now.code().equals("JUDGEMENT") ? WorkflowService.previous(stages) : Optional.of(now);
    }

    /** The old due date of the officer has passed, so a reopened investigation needs a new one. */
    private boolean needsDueDate(UUID caseId, Stage to) {
        return to.code().equals(WorkflowService.INVESTIGATION) && assignment.current(caseId).filter(o -> !o.suggestion()).isPresent();
    }

    /** data: reason, and dueOn if the case goes back to Investigation. */
    @Transactional
    public void reopen(UUID userId, UUID caseId, Map<String, Object> data) {
        if (!access.hasRank(userId, REOPENING_RANKS)) throw new Problem(HttpStatus.FORBIDDEN, "cannot_reopen", "Only a DIG or above can reopen a case");
        access.requireReader(userId, caseId);
        lock(caseId);
        Stage to = reopensTo(caseId).orElseThrow(() -> new Problem(HttpStatus.CONFLICT, "not_closed", "This case is not closed"));
        FieldReader form = new FieldReader(clock);
        boolean dated = needsDueDate(caseId, to);
        String reason = form.text("reason", data.get("reason"), true, 1000);
        LocalDate dueOn = dated ? form.date("dueOn", data.get("dueOn"), true, false) : null;
        if (dueOn != null && dueOn.isBefore(today())) form.errors.put("dueOn", "date_in_past");
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);

        Stage from = WorkflowService.current(workflow.stages(caseId)).orElseThrow();
        String status = jdbc.queryForObject("select status from casework.cases where case_id = :id", Map.of("id", caseId), String.class);
        jdbc.update("update workflow.closure_requests set reopened_by = :user, reopened_at = now(), reopen_reason = :reason where case_id = :id and status = 'approved' and reopened_at is null", Map.of("user", userId, "reason", reason, "id", caseId));
        workflow.enter(userId, caseId, from, to, OffsetDateTime.now(clock), today(), reason, "case_reopened", "stage_back");
        Map<String, Object> after = new LinkedHashMap<>(Map.of("status", Objects.requireNonNull(jdbc.queryForObject("select status from casework.cases where case_id = :id", Map.of("id", caseId), String.class))));
        if (dated) {
            jdbc.update("update casework.case_assignments set due_on = :due where case_id = :id and status = 'active' and effective_to is null", Map.of("due", dueOn, "id", caseId));
            after.put("dueOn", dueOn.toString());
        }
        audit.record(userId, "reopen", "case", caseId, caseId, Map.of("status", status), after, reason);
        assignment.current(caseId).ifPresent(o -> notifications.tell(userId, o.userId(), caseId, null, Code.CASE_REOPENED));
    }

    // ---------- Helpers ----------

    private void lock(UUID caseId) {
        jdbc.queryForList("select 1 from casework.cases where case_id = :id for update", Map.of("id", caseId));
    }

    private void event(UUID caseId, String type, String from, String to, String reason, UUID actor) {
        jdbc.update("insert into workflow.events(case_id, event_type, from_status, to_status, reason, actor_id) values (:id, :type, :from, :to, :reason, :actor)",
                new MapSqlParameterSource("id", caseId).addValue("type", type).addValue("from", from, Types.VARCHAR).addValue("to", to).addValue("reason", reason, Types.VARCHAR).addValue("actor", actor));
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(FieldReader.INDIA));
    }
}
