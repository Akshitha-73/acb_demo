package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import in.ac.ap.acms.workflow.DeadlineService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** Asking for closure, deciding about it, the read-only case, and reopening. Every name is fictional. */
class ClosureTest extends RegistrationForms {
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    private static final byte[] REPORT = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==");
    @Autowired
    DeadlineService deadlines;

    // ---------- Helpers ----------

    private HttpResponse<String> post(String login, String path, Object... body) throws Exception {
        return signedInAs(login).post("/api" + path, mapper.writeValueAsString(map(body)));
    }

    /** A case of this type that has reached Investigation through the real steps. */
    private String investigating(String type) throws Exception {
        String id = readyToMove(json(register(signedInAs("demo.io1"), form(type, "demo.io1")), "$.caseId"));
        while (!stage(id).equals("INVESTIGATION")) assertThat(post("demo.io1", "/cases/" + id + "/stage", "move", "forward", "from", stage(id), "date", TODAY.toString(), "note", "Fictional note").statusCode()).isEqualTo(200);
        return id;
    }

    private String stage(String id) {
        return jdbc.queryForObject("select s.code from casework.cases c join ref.lifecycle_stages s on s.stage_id=c.current_stage_id where c.case_id=?::uuid", String.class, id);
    }

    private String status(String id) {
        return jdbc.queryForObject("select status from casework.cases where case_id=?::uuid", String.class, id);
    }

    private HttpResponse<String> ask(String login, String id, String outcome) throws Exception {
        return signedInAs(login).upload("/api/cases/" + id + "/closure", Map.of("outcome", outcome, "summary", "Fictional final summary"), "report.png", HttpRequest.BodyPublishers.ofByteArray(REPORT));
    }

    private HttpResponse<String> decide(String login, String id, String decision, String comments) throws Exception {
        List<String> request = jdbc.queryForList("select request_id::text from workflow.closure_requests where case_id=?::uuid order by requested_at desc limit 1", String.class, id);
        return post(login, "/cases/" + id + "/closure/decision", "requestId", request.isEmpty() ? "" : request.getFirst(), "decision", decision, "comments", comments);
    }

    private String closed(String type, String outcome) throws Exception {
        String id = investigating(type);
        assertThat(ask("demo.io1", id, outcome).statusCode()).isEqualTo(204);
        HttpResponse<String> answer = decide("demo.range.a", id, "approve", "");
        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(204);
        return id;
    }

    private String evidence(String id) throws Exception {
        String type = jdbc.queryForObject("select code from ref.lookup_values where lookup_type='evidence_type' and is_active order by sort_order limit 1", String.class);
        return json(signedInAs("demo.io1").upload("/api/cases/" + id + "/evidence", Map.of("type", type, "description", "Fictional register", "collectedOn", TODAY.toString(), "collectedPlace", "Sample office", "collectedBy", userId("demo.io1").toString(), "location", "Safe 1"), null, null), "$.id");
    }

    private List<String> bell(String login, String caseId) throws Exception {
        return JsonPath.read(signedInAs(login).get("/api/notifications").body(), "$.items[?(@.caseId=='" + caseId + "')].code");
    }

    // ---------- Asking ----------

    @Test
    void onlyTheOfficerCanAskAndOnlyDuringInvestigation() throws Exception {
        String early = readyToMove(json(register(signedInAs("demo.io1"), form("TRAP", "demo.io1")), "$.caseId"));
        assertThat(ask("demo.io1", early, "no_action").body()).contains("not_in_investigation");
        String id = investigating("TRAP");
        for (String login : List.of("demo.range.a", "demo.dg")) assertThat(ask(login, id, "no_action").body()).as(login).contains("officer_asks_closure");
        for (String login : List.of("demo.io2", "demo.io3", "acb.harika.020")) assertThat(ask(login, id, "no_action").statusCode()).as(login).isEqualTo(blockedStatus(login));
        assertThat(ask("demo.io1", id, "register_case").body()).as("a Trap case is a case already").contains("\"outcome\":\"unknown_choice\"");
        assertThat(ask("demo.io1", investigating("REGULAR_ENQUIRY"), "chargesheet").body()).as("an enquiry has no chargesheet").contains("\"outcome\":\"unknown_choice\"");
        assertThat(signedInAs("demo.io1").upload("/api/cases/" + id + "/closure", Map.of("outcome", "", "summary", " "), null, null).body()).contains("\"outcome\":\"required\"", "\"summary\":\"required\"", "\"file\":\"required\"");
        assertThat(ask("demo.io1", id, "chargesheet").statusCode()).isEqualTo(204);
        assertThat(ask("demo.io1", id, "chargesheet").body()).as("one at a time").contains("closure_pending");
        assertThat(bell("demo.range.a", id)).containsExactly("CLOSURE_REQUESTED");
    }

    @Test
    void openTasksAndEvidenceOnItsWayStopIt() throws Exception {
        String id = investigating("TRAP");
        post("demo.io1", "/cases/" + id + "/tasks", "title", "Fictional last statement", "ownerId", userId("demo.io1").toString(), "dueOn", TODAY.plusDays(3).toString(), "priority", "normal");
        assertThat(ask("demo.io1", id, "no_action").body()).contains("closure_not_ready");
        assertThat((List<String>) json(signedInAs("demo.io1").get("/api/cases/" + id), "$.closure.openTasks")).containsExactly("Fictional last statement");
        String task = jdbc.queryForObject("select task_id::text from workflow.tasks where case_id=?::uuid", String.class, id);
        signedInAs("demo.io1").send("PATCH", "/api/tasks/" + task, "{\"status\":\"completed\"}");

        String item = evidence(id);
        post("demo.io1", "/evidence/" + item + "/transfers", "to", userId("demo.range.a").toString(), "purpose", "Fictional check");
        assertThat(ask("demo.io1", id, "no_action").body()).contains("closure_not_ready");
        String transfer = jdbc.queryForObject("select transfer_id::text from docs.evidence_transfers where evidence_id=?::uuid and status='sent'", String.class, item);
        post("demo.range.a", "/evidence/" + item + "/transfers/" + transfer + "/confirm", "location", "Safe 2");
        assertThat(ask("demo.io1", id, "no_action").statusCode()).isEqualTo(204);
    }

    @Test
    void anItemWithTheLaboratoryStopsAFinalClosureButNotAChargesheet() throws Exception {
        String id = investigating("TRAP"), item = evidence(id);
        assertThat(signedInAs("demo.io1").upload("/api/evidence/" + item + "/outside", Map.of("kind", "laboratory", "organisation", "Sample Laboratory", "person", "Fictional Clerk", "purpose", "Test", "sentOn", TODAY.toString(), "reference", "L/1"),
                "receipt.png", HttpRequest.BodyPublishers.ofByteArray(REPORT)).statusCode()).isEqualTo(204);
        assertThat(ask("demo.io1", id, "no_action").body()).contains("closure_not_ready");
        assertThat(ask("demo.io1", id, "chargesheet").body()).as("a reason is needed").contains("\"outsideReason\":\"required\"");
        assertThat(askWithReason(id, "   ").body()).contains("\"outsideReason\":\"required\"");
        assertThat(count("select count(*) from workflow.closure_requests where case_id=?::uuid", id)).isZero();
        assertThat(askWithReason(id, "Fictional: the court date is near").statusCode()).isEqualTo(204);

        String page = signedInAs("demo.range.a").get("/api/cases/" + id).body();
        assertThat((String) JsonPath.read(page, "$.closure.requests[0].outsideItems")).contains("Sample Laboratory");
        assertThat((String) JsonPath.read(page, "$.closure.requests[0].outsideReason")).isEqualTo("Fictional: the court date is near");
        assertThat(decide("demo.range.a", id, "approve", "").statusCode()).isEqualTo(204);
        for (String action : List.of("request_closure", "approve_closure"))
            assertThat(jdbc.queryForObject("select after_data::text from audit.events where case_id=?::uuid and action=?", String.class, id, action)).as(action)
                    .contains("Chargesheet recommended while evidence is with an outside office", "Sample Laboratory", "Fictional: the court date is near");
    }

    @Test
    void aReasonIsKeptOnlyWhenSomethingIsOutside() throws Exception {
        String id = investigating("TRAP");
        assertThat(askWithReason(id, "Fictional: not needed").statusCode()).isEqualTo(204);
        assertThat(count("select count(*) from workflow.closure_requests where case_id=?::uuid and outside_reason is null and outside_items='{}'", id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select after_data::text from audit.events where case_id=?::uuid and action='request_closure'", String.class, id)).doesNotContain("outsideReason");
    }

    private HttpResponse<String> askWithReason(String id, String reason) throws Exception {
        return signedInAs("demo.io1").upload("/api/cases/" + id + "/closure", Map.of("outcome", "chargesheet", "summary", "Fictional final summary", "outsideReason", reason), "report.png", HttpRequest.BodyPublishers.ofByteArray(REPORT));
    }

    @Test
    void theRulesOnTheWorkflowPageAreWords() throws Exception {
        assertThat((List<String>) json(signedInAs("demo.range.a").get("/api/workflow"), "$.rules[*].action")).isNotEmpty().containsOnly("notify_supervisor");
    }

    @Test
    void nothingChangesWhileASeniorOfficerDecides() throws Exception {
        String id = investigating("TRAP"), item = evidence(id);
        ask("demo.io1", id, "chargesheet");
        assertThat(post("demo.io1", "/cases/" + id + "/tasks", "title", "x").body()).contains("closure_pending");
        assertThat(post("demo.io1", "/evidence/" + item + "/withdraw", "reason", "x").body()).contains("closure_pending");
        assertThat(post("demo.io1", "/evidence/" + item + "/transfers", "to", userId("demo.range.a").toString(), "purpose", "x").body()).contains("closure_pending");
        assertThat(assign("demo.range.a", id, "demo.io2", map("reason", "x", "handover", "x")).body()).contains("closure_pending");
        assertThat(signedInAs("demo.io1").send("PATCH", "/api/cases/" + id, "{\"priority\":\"high\"}").body()).contains("closure_pending");
        HttpResponse<String> page = signedInAs("demo.io1").get("/api/cases/" + id);
        assertThat((Boolean) json(page, "$.evidence.canAdd")).isFalse();
        assertThat((String) json(page, "$.workflow.next.action")).isEqualTo("review_closure");
        assertThat((String) json(page, "$.workflow.steps[3].state")).isEqualTo("current");
        assertThat((String) json(page, "$.workflow.steps[3].dueOn")).isEqualTo(TODAY.plusDays(7).toString());
    }

    // ---------- Deciding ----------

    @Test
    void nobodyDecidesAboutTheirOwnCase() throws Exception {
        String id = investigating("TRAP");
        ask("demo.io1", id, "no_action");
        for (String login : List.of("demo.io1", "acb.arun.007", "acb.vijay.006", "acb.harika.020")) assertThat(decide(login, id, "approve", "").statusCode()).as(login + " is below SP").isEqualTo(403);
        // An SP who is the officer of the case, and one who asked before the officer was changed.
        jdbc.update("update casework.case_assignments set user_id=? where case_id=?::uuid and status='active' and effective_to is null", userId("demo.range.a"), id);
        assertThat(decide("demo.range.a", id, "approve", "").body()).contains("own_closure");
        jdbc.update("update casework.case_assignments set user_id=? where case_id=?::uuid and status='active' and effective_to is null", userId("demo.io1"), id);
        jdbc.update("update workflow.closure_requests set requested_by=? where case_id=?::uuid", userId("demo.range.a"), id);
        assertThat(decide("demo.range.a", id, "approve", "").body()).contains("own_closure");
        assertThat((Boolean) json(signedInAs("demo.range.a").get("/api/cases/" + id), "$.closure.canDecide")).isFalse();
        assertThat(decide("demo.dg", id, "approve", "").statusCode()).isEqualTo(204);
    }

    @Test
    void aReturnedRequestNeedsCommentsAndCanBeMadeAgain() throws Exception {
        String id = investigating("TRAP");
        ask("demo.io1", id, "no_action");
        assertThat(decide("demo.range.a", id, "return", " ").body()).contains("\"comments\":\"required\"");
        assertThat(decide("demo.range.a", id, "maybe", "x").body()).contains("\"decision\":\"unknown_choice\"");
        assertThat(decide("demo.range.a", id, "return", "Fictional: add the second statement").statusCode()).isEqualTo(204);
        assertThat(decide("demo.range.a", id, "approve", "").body()).as("already decided").contains("closure_changed");
        assertThat(bell("demo.io1", id)).contains("CLOSURE_RETURNED");
        HttpResponse<String> page = signedInAs("demo.io1").get("/api/cases/" + id);
        assertThat((String) json(page, "$.workflow.next.action")).isEqualTo("closure_returned");
        assertThat((String) json(page, "$.closure.requests[0].comments")).isEqualTo("Fictional: add the second statement");
        assertThat((Boolean) json(page, "$.evidence.canAdd")).isTrue();
        assertThat(ask("demo.io1", id, "no_action").statusCode()).isEqualTo(204);
        assertThat(decide("demo.range.a", id, "approve", "Fictional agreement").statusCode()).isEqualTo(204);
        assertThat(status(id)).isEqualTo("closed");
    }

    @Test
    void aRecommendedChargesheetMovesTheCaseAndLocksItsEvidence() throws Exception {
        String id = closed("TRAP", "chargesheet");
        assertThat(stage(id)).isEqualTo("CHARGESHEET_FILING");
        assertThat(status(id)).isEqualTo("chargesheet_preparation");
        HttpResponse<String> page = signedInAs("demo.io1").get("/api/cases/" + id);
        assertThat((List<String>) json(page, "$.workflow.steps[*].state")).containsOnly("done");
        assertThat((Boolean) json(page, "$.evidence.canAdd")).isFalse();
        assertThat(signedInAs("demo.io1").upload("/api/cases/" + id + "/evidence", Map.of(), null, null).body()).contains("investigation_locked");
        assertThat(post("demo.io1", "/cases/" + id + "/notes", "on", TODAY.toString(), "text", "Fictional: chargesheet being written").statusCode()).as("the case itself goes on").isEqualTo(204);
        assertThat(count("select count(*) from workflow.case_stages where case_id=?::uuid and outcome='chargesheet' and started_at is not null and completed_at is not null", id)).isEqualTo(1);
        assertThat(post("demo.range.a", "/cases/" + id + "/stage", "move", "back", "from", "CHARGESHEET_FILING", "reason", "x").body()).contains("needs_reopening");
    }

    // ---------- A closed case ----------

    @Test
    void aClosedCaseIsReadOnlyForEverybody() throws Exception {
        String id = investigating("TRAP"), item = evidence(id);
        post("demo.io1", "/cases/" + id + "/tasks", "title", "Done before", "ownerId", userId("demo.io1").toString(), "dueOn", TODAY.toString(), "priority", "normal");
        String task = jdbc.queryForObject("select task_id::text from workflow.tasks where case_id=?::uuid", String.class, id);
        signedInAs("demo.io1").send("PATCH", "/api/tasks/" + task, "{\"status\":\"completed\"}");
        ask("demo.io1", id, "no_action");
        decide("demo.range.a", id, "approve", "");
        String before = jdbc.queryForObject("select md5(c::text) from casework.cases c where case_id=?::uuid", String.class, id);
        for (String login : List.of("demo.io1", "demo.range.a")) {
            Browser user = signedInAs(login);
            Map<String, HttpResponse<String>> answers = new LinkedHashMap<>();
            answers.put("fields", user.send("PATCH", "/api/cases/" + id, "{\"priority\":\"high\"}"));
            answers.put("form", user.send("PUT", "/api/cases/" + id + "/registration", "{\"data\":{\"type\":\"TRAP\"},\"version\":\"x\"}"));
            answers.put("stage", user.post("/api/cases/" + id + "/stage", "{\"move\":\"forward\",\"from\":\"INVESTIGATION\"}"));
            answers.put("task", user.post("/api/cases/" + id + "/tasks", "{}"));
            answers.put("task status", user.send("PATCH", "/api/tasks/" + task, "{\"status\":\"open\"}"));
            answers.put("note", user.post("/api/cases/" + id + "/notes", "{}"));
            answers.put("evidence", user.upload("/api/cases/" + id + "/evidence", Map.of(), null, null));
            answers.put("transfer", user.post("/api/evidence/" + item + "/transfers", "{}"));
            answers.put("outside", user.upload("/api/evidence/" + item + "/outside", Map.of(), null, null));
            answers.put("withdraw", user.post("/api/evidence/" + item + "/withdraw", "{\"reason\":\"x\"}"));
            answers.put("deadline", user.post("/api/cases/" + id + "/deadline", "{}"));
            answers.put("escalation", user.post("/api/cases/" + id + "/escalations", "{\"reason\":\"x\"}"));
            answers.put("evidence step", user.post("/api/cases/" + id + "/evidence/finished", "{}"));
            answers.forEach((what, answer) -> assertThat(answer.body()).as(login + ": " + what).contains("case_closed"));
        }
        assertThat(assign("demo.range.a", id, "demo.io2", map("reason", "x", "handover", "x")).body()).contains("case_closed");
        assertThat(jdbc.queryForObject("select md5(c::text) from casework.cases c where case_id=?::uuid", String.class, id)).isEqualTo(before);
        HttpResponse<String> page = signedInAs("demo.io1").get("/api/cases/" + id);
        for (String flag : List.of("$.canEdit", "$.work.canAdd", "$.evidence.canAdd", "$.deadlines.canEscalate", "$.closure.canRequest", "$.evidence.items[0].canTransfer", "$.evidence.items[0].canWithdraw")) assertThat((Boolean) json(page, flag)).as(flag).isFalse();
        assertThat(count("select count(*) from audit.events where case_id=?::uuid and action='close' and after_data->>'status'='closed'", id)).isEqualTo(1);
    }

    @Test
    void onlyADigOrAboveReopensWithAReasonAndTheHistoryStays() throws Exception {
        String id = closed("TRAP", "chargesheet"), due = TODAY.plusDays(15).toString();
        for (String login : List.of("demo.io1", "demo.range.a", "acb.harika.020")) assertThat(post(login, "/cases/" + id + "/reopening", "reason", "x", "dueOn", due).statusCode()).as(login).isEqualTo(403);
        assertThat(post("acb.suresh.004", "/cases/" + id + "/reopening", "reason", "x", "dueOn", due).statusCode()).as("a DIG who cannot open it").isIn(204, 404);
        id = closed("TRAP", "chargesheet");
        assertThat(post("demo.dg", "/cases/" + id + "/reopening", "reason", " ", "dueOn", "").body()).contains("\"reason\":\"required\"", "\"dueOn\":\"required\"");
        assertThat(post("demo.dg", "/cases/" + id + "/reopening", "reason", "Fictional new witness", "dueOn", due).statusCode()).isEqualTo(204);
        assertThat(stage(id)).isEqualTo("INVESTIGATION");
        HttpResponse<String> page = signedInAs("demo.io1").get("/api/cases/" + id);
        assertThat((String) json(page, "$.closure.requests[0].reopenReason")).isEqualTo("Fictional new witness");
        assertThat((String) json(page, "$.workflow.officer.dueOn")).isEqualTo(due);
        assertThat((Boolean) json(page, "$.closure.canRequest")).isTrue();
        assertThat((Boolean) json(page, "$.evidence.canAdd")).isTrue();
        assertThat(bell("demo.io1", id)).contains("CASE_REOPENED");
        assertThat(post("demo.dg", "/cases/" + id + "/reopening", "reason", "x", "dueOn", due).body()).contains("not_closed");
        assertThat(ask("demo.io1", id, "no_action").statusCode()).isEqualTo(204);
        assertThat(decide("demo.range.a", id, "approve", "").statusCode()).isEqualTo(204);
        assertThat(post("demo.dg", "/cases/" + id + "/reopening", "reason", "Again", "dueOn", due).statusCode()).isEqualTo(204);
        assertThat(status(id)).isEqualTo("investigation");
        assertThat(count("select count(*) from workflow.closure_requests where case_id=?::uuid and reopened_at is not null", id)).isEqualTo(2);
        assertThat(count("select count(*) from audit.events where case_id=?::uuid and action='reopen'", id)).isEqualTo(2);
    }

    @Test
    void aJudgedCaseReturnsToTheStageBefore() throws Exception {
        String id = closed("TRAP", "chargesheet");
        for (String from : List.of("CHARGESHEET_FILING", "COURT_FILING")) assertThat(post("demo.io1", "/cases/" + id + "/stage", "move", "forward", "from", from, "date", TODAY.toString(), "note", "Fictional").statusCode()).isEqualTo(200);
        assertThat(status(id)).isEqualTo("disposed");
        assertThat(post("demo.dg", "/cases/" + id + "/reopening", "reason", "Fictional appeal").statusCode()).isEqualTo(204);
        assertThat(stage(id)).isEqualTo("COURT_FILING");
    }

    // ---------- "Register a case" ----------

    @Test
    void anEnquiryIsClosedFirstAndTheOfficerIsRemindedUntilTheNewCaseIsRegistered() throws Exception {
        String id = closed("REGULAR_ENQUIRY", "register_case");
        assertThat(status(id)).isEqualTo("closed");
        assertThat((String) json(signedInAs("demo.io1").get("/api/cases/" + id), "$.workflow.next.action")).isEqualTo("register_case");
        assertThat((Boolean) json(signedInAs("demo.io1").get("/api/cases/" + id), "$.canRegisterLinked")).isTrue();
        deadlines.checkAll();
        assertThat(bell("demo.io1", id).stream().filter("REGISTER_CASE"::equals)).as("told once at approval").hasSize(1);
        clock.ahead = Duration.ofDays(3);
        deadlines.checkAll();
        deadlines.checkAll();
        assertThat(bell("demo.io1", id).stream().filter("REGISTER_CASE"::equals)).hasSize(2);
        clock.ahead = Duration.ZERO;

        Map<String, Object> next = form("CRIMINAL_MISCONDUCT", "demo.io1");
        next.put("complaint", map("mode", "none"));
        Browser officer = signedInAs("demo.io1");
        String made = json(submit(officer, draftId(draft(officer, next, id)), 1, false), "$.caseId");
        clock.ahead = Duration.ofDays(9);
        deadlines.checkAll();
        assertThat(bell("demo.io1", id).stream().filter("REGISTER_CASE"::equals)).as("no more reminders").hasSize(2);
        assertThat((Boolean) json(officer.get("/api/cases/" + id), "$.closure.mustRegister")).isFalse();
        assertThat((List<String>) json(officer.get("/api/cases/" + id), "$.linkedCases[*].caseId")).containsExactly(made);
        assertThat((List<String>) json(officer.get("/api/cases/" + made), "$.linkedCases[*].caseId")).containsExactly(id);
    }

    @Test
    void anEnquiryThatEndsWithNoActionCannotLeadToACase() throws Exception {
        String id = closed("SURPRISE_CHECK", "no_action");
        Map<String, Object> next = form("CRIMINAL_MISCONDUCT", "demo.io1");
        next.put("complaint", map("mode", "none"));
        assertThat(draft(signedInAs("demo.io1"), next, id).body()).contains("closure_first");
    }

    // ---------- Privacy ----------

    @Test
    void theFinalReportAndTheClosureOfADiscreetEnquiryStayPrivate() throws Exception {
        String id = investigating("DISCREET_ENQUIRY");
        ask("demo.io1", id, "no_action");
        String report = jdbc.queryForObject("select report_document_id::text from workflow.closure_requests where case_id=?::uuid", String.class, id);
        assertThat(signedInAs("demo.range.a").bytes("/api/cases/" + id + "/files/" + report).body()).isEqualTo(REPORT);
        assertThat(bell("demo.range.a", id)).containsExactly("CASE_UPDATE");
        for (String login : List.of("demo.io2", "demo.io3", "acb.ravi.003", "acb.suresh.004")) {
            assertThat(signedInAs(login).get("/api/cases/" + id + "/files/" + report).statusCode()).as(login).isEqualTo(404);
            assertThat(signedInAs(login).get("/api/notifications").body()).as(login).doesNotContain(id);
        }
        assertThat(decide("acb.ravi.003", id, "approve", "").statusCode()).as("an IG who cannot open it").isEqualTo(404);
        assertThat(decide("demo.range.a", id, "approve", "").statusCode()).isEqualTo(204);
    }

    @Test
    void aRefusedReportIsNotKept() throws Exception {
        String id = investigating("TRAP");
        long before;
        try (var files = Files.list(Path.of("target/evidence-test"))) { before = files.count(); }
        assertThat(signedInAs("demo.io1").upload("/api/cases/" + id + "/closure", Map.of("outcome", "no_action", "summary", "x"), "report.pdf", HttpRequest.BodyPublishers.ofByteArray("not a pdf".getBytes())).body()).contains("file_type_not_allowed");
        try (var files = Files.list(Path.of("target/evidence-test"))) { assertThat(files.count()).isEqualTo(before); }
    }
}
