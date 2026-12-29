package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import in.ac.ap.acms.workflow.DeadlineService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Reminders, one escalation for each missed date, the bell and the time limits. The clock is moved forward instead of waiting. */
class DeadlineTest extends RegistrationForms {
    @Autowired
    DeadlineService deadlines;
    private String id;

    @BeforeEach
    void aCaseWithADueDateInTenDays() throws Exception {
        id = started("TRAP");
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(ZoneId.of("Asia/Kolkata")));
    }

    private String started(String type) throws Exception {
        String caseId = json(register(signedInAs("demo.io1"), form(type, "demo.io1")), "$.caseId");
        assertThat(assign("demo.range.a", caseId, "demo.io1", map("dueOn", today().plusDays(10).toString())).statusCode()).isEqualTo(200);
        return caseId;
    }

    private void checkAfter(int days) {
        clock.ahead = Duration.ofDays(days);
        deadlines.checkAll();
    }

    /** The codes of this user's notifications about this case. */
    private List<String> bell(String login, String caseId) throws Exception {
        return JsonPath.read(signedInAs(login).get("/api/notifications").body(), "$.items[?(@.caseId=='" + caseId + "')].code");
    }

    private int escalations(String caseId, String deadline) {
        return count("select count(*) from workflow.escalations where case_id=?::uuid and deadline=? and source_key is not null", caseId, deadline);
    }

    private HttpResponse<String> post(String login, String path, Object... body) throws Exception {
        return signedInAs(login).post("/api" + path, mapper.writeValueAsString(map(body)));
    }

    private String openEscalation(String login) throws Exception {
        List<String> found = json(signedInAs(login).get("/api/cases/" + id), "$.deadlines.escalations[*].id");
        return found.getFirst();
    }

    // ---------- Reminders and escalation ----------

    @Test
    void theOfficerIsRemindedThreeDaysBeforeAndTheSupervisorIsToldOnceWhenItIsOverdue() throws Exception {
        assertThat(bell("demo.io1", id)).containsExactly("ASSIGNED");
        checkAfter(6);
        assertThat(bell("demo.io1", id)).as("too early").containsExactly("ASSIGNED");
        checkAfter(7);
        checkAfter(10);
        assertThat(bell("demo.io1", id)).as("due today is not overdue").containsExactlyInAnyOrder("ASSIGNED", "DUE_SOON");
        assertThat(escalations(id, "officer")).isZero();
        checkAfter(11);
        checkAfter(11);
        checkAfter(15);
        assertThat(bell("demo.io1", id)).containsExactlyInAnyOrder("ASSIGNED", "DUE_SOON", "OVERDUE");
        assertThat(bell("demo.range.a", id)).containsExactly("ESCALATED");
        assertThat(escalations(id, "officer")).isEqualTo(1);
        assertThat(count("select count(*) from audit.events where case_id=?::uuid and action='escalate' and actor_user_id is null", id)).isEqualTo(1);
        assertThat(count("select count(*) from audit.events where case_id=?::uuid and action='reminder'", id)).isEqualTo(1);
    }

    @Test
    void checksThatRunTogetherStillEscalateOnce() {
        clock.ahead = Duration.ofDays(11);
        CompletableFuture.allOf(Stream.generate(() -> CompletableFuture.runAsync(deadlines::checkAll)).limit(6).toArray(CompletableFuture[]::new)).join();
        assertThat(escalations(id, "officer")).isEqualTo(1);
        assertThat(count("select count(*) from iam.notifications where case_id=?::uuid and template_code='ESCALATED'", id)).isEqualTo(1);
    }

    @Test
    void theAssignmentLimitRemindsTheSeniorOfficerOneDayBefore() throws Exception {
        id = json(register(signedInAs("demo.io1"), form("TRAP", "demo.io1")), "$.caseId");
        checkAfter(0);
        assertThat(bell("demo.range.a", id)).isEmpty();
        checkAfter(1);
        assertThat(bell("demo.range.a", id)).containsExactly("DUE_SOON");
        checkAfter(3);
        assertThat(bell("demo.range.a", id)).containsExactlyInAnyOrder("DUE_SOON", "OVERDUE");
        assertThat(jdbc.queryForList("select distinct r.code from workflow.escalations e join iam.user_roles ur on ur.user_id=e.escalated_to join iam.roles r using(role_id) where e.case_id=?::uuid and e.source_key is not null", String.class, id)).as("someone above the SP").containsExactly("DG");
        assertThat(bell("demo.io1", id)).isEmpty();
    }

    @Test
    void theOldDemoCasesStaySilent() {
        int before = count("select count(*) from iam.notifications where source_key is not null");
        jdbc.update("update casework.case_assignments set due_on=null where case_id=?::uuid", id);
        checkAfter(3000);
        assertThat(count("select count(*) from iam.notifications n join casework.cases c using(case_id) where n.source_key is not null and c.case_attributes->>'source' is distinct from 'ACMS UI' and c.case_no<>'DEMO-014'")).isZero();
        assertThat(count("select count(*) from workflow.escalations e join casework.cases c using(case_id) where e.source_key is not null and c.case_attributes->>'source' is distinct from 'ACMS UI' and c.case_no<>'DEMO-014'")).isZero();
        assertThat(count("select count(*) from iam.notifications where case_id=?::uuid and template_code<>'ASSIGNED'", id)).as("no due date, no reminder").isZero();
        assertThat(before).isGreaterThan(0);
    }

    @Test
    void theLimitsOfAnOldCaseCountFromTheDayItGetsADueDate() throws Exception {
        String old = caseId("DEMO-014");
        jdbc.update("update casework.case_assignments set assigned_at=now()-interval '200 days', effective_from=now()-interval '200 days' where case_id=?::uuid and status='active'", old);
        assertThat(assign("demo.range.a", old, "demo.io1", map("dueOn", today().plusDays(20).toString())).statusCode()).isEqualTo(200);
        try {
            deadlines.checkAll();
            assertThat(count("select count(*) from workflow.escalations where case_id=?::uuid and source_key is not null", old)).as("not overdue at once").isZero();
            assertThat((String) json(signedInAs("demo.io1").get("/api/cases/" + old), "$.workflow.steps[2].dueOn")).isEqualTo(today().plusDays(60).toString());
            checkAfter(21);
            assertThat(escalations(old, "officer")).isEqualTo(1);
        } finally {
            jdbc.update("update casework.case_assignments set due_on=null where case_id=?::uuid", old);
        }
    }

    @Test
    void anOverdueTaskGoesToTheSupervisorAndEndsWhenItIsDone() throws Exception {
        assertThat(post("demo.range.a", "/cases/" + id + "/tasks", "title", "Fictional overdue task", "ownerId", userId("demo.io1").toString(), "dueOn", today().plusDays(5).toString(), "priority", "normal").statusCode()).isEqualTo(204);
        assertThat(bell("demo.io1", id)).containsExactlyInAnyOrder("ASSIGNED", "TASK_NEW");
        checkAfter(6);
        assertThat(escalations(id, "task")).isEqualTo(1);
        String task = jdbc.queryForObject("select task_id::text from workflow.tasks where case_id=?::uuid", String.class, id);
        assertThat(signedInAs("demo.io1").send("PATCH", "/api/tasks/" + task, "{\"status\":\"completed\"}").statusCode()).isEqualTo(204);
        assertThat(count("select count(*) from workflow.escalations where task_id=?::uuid and status='open'", task)).isZero();
        checkAfter(9);
        assertThat(escalations(id, "task")).isEqualTo(1);
    }

    // ---------- What the supervisor can do ----------

    @Test
    void theSupervisorMovesTheDateAndANewMissedDateEscalatesAgain() throws Exception {
        checkAfter(11);
        String later = today().plusDays(9).toString();
        assertThat(post("demo.io1", "/cases/" + id + "/deadline", "deadline", "officer", "dueOn", later, "reason", "x").body()).contains("cannot_extend");
        assertThat(post("demo.range.a", "/cases/" + id + "/deadline", "deadline", "officer", "dueOn", today().minusDays(1).toString(), "reason", " ").body()).contains("date_in_past", "\"reason\":\"required\"");
        assertThat(post("demo.range.a", "/cases/" + id + "/deadline", "deadline", "enquiry", "dueOn", later, "reason", "x").body()).as("not started").contains("no_such_deadline");
        assertThat(post("demo.range.a", "/cases/" + id + "/deadline", "deadline", "officer", "dueOn", later, "reason", "Fictional delay").statusCode()).isEqualTo(204);
        assertThat(count("select count(*) from workflow.escalations where case_id=?::uuid and source_key is not null and status='open'", id)).isZero();
        assertThat(bell("demo.io1", id)).contains("DATE_CHANGED");
        assertThat(count("select count(*) from audit.events where case_id=?::uuid and action='extend_date' and reason='Fictional delay' and after_data->>'dueOn'=?", id, later)).isEqualTo(1);
        checkAfter(21);
        assertThat(escalations(id, "officer")).isEqualTo(2);
        for (String login : List.of("demo.io2", "demo.io3", "acb.harika.020")) assertThat(post(login, "/cases/" + id + "/deadline", "deadline", "officer").statusCode()).as(login).isEqualTo(blockedStatus(login));
    }

    @Test
    void aStepOfOneCaseCanGetItsOwnDate() throws Exception {
        String later = today().plusDays(45).toString();
        assertThat(post("demo.range.a", "/cases/" + id + "/deadline", "deadline", "evidence", "dueOn", later, "reason", "Fictional laboratory delay").statusCode()).isEqualTo(204);
        assertThat((String) json(signedInAs("demo.io1").get("/api/cases/" + id), "$.workflow.steps[1].dueOn")).isEqualTo(later);
        assertThat(post("demo.io1", "/cases/" + id + "/evidence/finished", "note", "Fictional: all items collected").statusCode()).isEqualTo(204);
        HttpResponse<String> after = signedInAs("demo.io1").get("/api/cases/" + id);
        assertThat((String) json(after, "$.workflow.steps[1].state")).isEqualTo("done");
        assertThat((Boolean) json(after, "$.workflow.canFinishEvidence")).isFalse();
        assertThat(post("demo.io1", "/cases/" + id + "/evidence/finished", "note", "x").body()).contains("evidence_finished");
        checkAfter(60);
        assertThat(escalations(id, "evidence")).isZero();
    }

    @Test
    void anOfficerCanAskTheSupervisorWhoAnswersWithInstructions() throws Exception {
        String path = "/cases/" + id + "/escalations";
        assertThat(post("demo.io1", path, "reason", " ").body()).contains("\"reason\":\"required\"");
        assertThat(post("demo.io1", path, "reason", "Fictional: a witness refuses to talk").statusCode()).isEqualTo(204);
        assertThat(post("demo.io1", path, "reason", "Again").body()).contains("already_escalated");
        assertThat(bell("demo.range.a", id)).containsExactly("ESCALATED");
        String escalation = openEscalation("demo.range.a");
        assertThat(post("demo.io1", "/escalations/" + escalation + "/answer", "instructions", "x").body()).contains("not_your_escalation");
        assertThat(post("demo.io3", "/escalations/" + escalation + "/answer", "instructions", "x").statusCode()).isEqualTo(404);
        assertThat(post("demo.range.a", "/escalations/" + escalation + "/answer", "instructions", "Fictional: ask again with a second officer").statusCode()).isEqualTo(204);
        assertThat(post("demo.range.a", "/escalations/" + escalation + "/answer", "instructions", "x").body()).contains("escalation_ended");
        assertThat(bell("demo.io1", id)).contains("INSTRUCTIONS");
        assertThat(count("select count(*) from audit.events where case_id=?::uuid and action in ('escalate','send_instructions')", id)).isEqualTo(2);
    }

    @Test
    void aNewOfficerEndsTheEscalationAndTheOldOneNoLongerSeesTheNews() throws Exception {
        checkAfter(11);
        assertThat(assign("demo.range.a", id, "demo.io2", map("dueOn", today().plusDays(20).toString(), "reason", "Fictional leave", "handover", "Fictional notes")).statusCode()).isEqualTo(200);
        assertThat(count("select count(*) from workflow.escalations where case_id=?::uuid and source_key is not null and status='open'", id)).isZero();
        assertThat(bell("demo.io1", id)).isEmpty();
        assertThat(bell("demo.io2", id)).containsExactly("ASSIGNED");
    }

    // ---------- The bell ----------

    @Test
    void aDiscreetEnquirySaysOnlyThatThereIsAnUpdate() throws Exception {
        String discreet = started("DISCREET_ENQUIRY");
        checkAfter(11);
        String caseNo = jdbc.queryForObject("select case_no from casework.cases where case_id=?::uuid", String.class, discreet);
        String shown = signedInAs("demo.io1").get("/api/notifications").body();
        assertThat(shown).doesNotContain(caseNo, "Secretword");
        assertThat(bell("demo.io1", discreet)).hasSize(2).containsOnly("CASE_UPDATE");
        List<Map<String, Object>> rows = JsonPath.read(shown, "$.items[?(@.caseId=='" + discreet + "')]");
        assertThat(rows).allSatisfy(r -> assertThat(r.get("deadline")).isNull()).allSatisfy(r -> assertThat(r.get("dueOn")).isNull());
        for (String login : List.of("demo.io2", "demo.io3", "acb.ravi.003")) assertThat(signedInAs(login).get("/api/notifications").body()).as(login).doesNotContain(discreet, caseNo);
        assertThat(jdbc.queryForList("select title||body from iam.notifications where source_key is not null", String.class)).containsOnly("You have a case updateYou have a case update");
    }

    @Test
    void theBellCountsOnlyRealUnreadNewsAndOnlyTheOwnerCanReadIt() throws Exception {
        Browser officer = signedInAs("demo.io1");
        assertThat(officer.post("/api/notifications/read", null).statusCode()).isEqualTo(204);
        String other = started("TRAP");
        HttpResponse<String> news = officer.get("/api/notifications");
        assertThat((Integer) json(news, "$.unread")).isEqualTo(1);
        List<String> notice = JsonPath.read(news.body(), "$.items[?(@.caseId=='" + other + "')].id");
        signedInAs("demo.range.a").post("/api/notifications/" + notice.getFirst() + "/read", null);
        assertThat((Integer) json(officer.get("/api/notifications"), "$.unread")).as("not another user").isEqualTo(1);
        officer.post("/api/notifications/" + notice.getFirst() + "/read", null);
        assertThat((Integer) json(officer.get("/api/notifications"), "$.unread")).isZero();
        String withSample = jdbc.queryForObject("select u.login_name from iam.notifications n join iam.users u using(user_id) where n.source_key is null and u.login_name='acb.kiran.002' limit 1", String.class);
        assertThat((Integer) json(signedInAs(withSample).get("/api/notifications"), "$.unread")).as("the 100 sample rows").isZero();
    }

    // ---------- Settings ----------

    @Test
    void anAdministratorChangesATimeLimit() throws Exception {
        Browser admin = signedInAs("acb.harika.020");
        assertThat((List<Integer>) json(admin.get("/api/time-limits"), "$[*].days")).containsExactly(2, 30, 60, 7);
        assertThat(admin.send("PUT", "/api/time-limits/evidence", "{\"days\":\"0\",\"remindDays\":\"x\"}").body()).contains("\"days\":\"whole_days\"", "\"remindDays\":\"whole_days\"");
        assertThat(admin.send("PUT", "/api/time-limits/evidence", "{\"days\":5,\"remindDays\":5}").body()).contains("remind_too_early");
        try {
            assertThat(admin.send("PUT", "/api/time-limits/evidence", "{\"days\":40,\"remindDays\":4}").statusCode()).isEqualTo(200);
            assertThat((String) json(signedInAs("demo.io1").get("/api/cases/" + id), "$.workflow.steps[1].dueOn")).isEqualTo(today().plusDays(40).toString());
            assertThat(count("select count(*) from audit.events where resource_type='time_limit' and before_data->>'days'='30' and after_data->>'days'='40'")).isGreaterThan(0);
            assertThat((List<String>) json(admin.get("/api/audit?kind=settings"), "$[*].detail")).contains("time_limit");
        } finally {
            jdbc.update("update workflow.time_limits set days=30, remind_days=3 where step_code='evidence'");
        }
    }

    @Test
    void theCheckButtonIsOffUnlessItIsSwitchedOn() throws Exception {
        Browser senior = signedInAs("demo.range.a");
        assertThat((Boolean) json(senior.get("/api/meta"), "$.overdueCheck")).isFalse();
        assertThat(senior.post("/api/workflow/overdue-check", null).statusCode()).isEqualTo(404);
    }
}
