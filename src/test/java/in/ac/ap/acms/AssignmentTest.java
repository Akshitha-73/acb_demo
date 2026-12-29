package in.ac.ap.acms;

import in.ac.ap.acms.access.CaseAccess;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

/** Suggesting, confirming and replacing the investigating officer. */
class AssignmentTest extends RegistrationForms {
    @Autowired
    CaseAccess access;
    @Autowired
    NamedParameterJdbcTemplate named;

    private static LocalDate today() {
        return LocalDate.now(ZoneId.of("Asia/Kolkata"));
    }

    private HttpResponse<String> open(String login, String id) throws Exception {
        return signedInAs(login).get("/api/cases/" + id);
    }

    private String suggested(String type) throws Exception {
        return json(register(signedInAs("demo.io1"), form(type, "demo.io1")), "$.caseId");
    }

    private void supervise(String officer, String supervisor) {
        jdbc.update("delete from iam.user_supervisors where user_id=?", userId(officer));
        if (supervisor != null) jdbc.update("insert into iam.user_supervisors(user_id,supervisor_id) values (?,?)", userId(officer), userId(supervisor));
    }

    @Test
    void anOfficerChosenAtRegistrationIsPendingUntilASeniorOfficerConfirms() throws Exception {
        String id = suggested("TRAP");
        HttpResponse<String> before = open("demo.io1", id);
        assertThat((Boolean) json(before, "$.workflow.officer.suggestion")).isTrue();
        assertThat((String) json(before, "$.workflow.next.action")).isEqualTo("confirm_officer");
        assertThat((List<String>) json(before, "$.workflow.next.who")).containsExactly(jdbc.queryForObject("select display_name from iam.users where login_name='demo.range.a'", String.class));
        assertThat((Object) json(before, "$.workflow.moves.forward")).isNull();
        assertThat((Object) json(before, "$.workflow.assign")).isNull();
        assertThat(signedInAs("demo.io1").post("/api/cases/" + id + "/stage", "{\"move\":\"forward\",\"from\":\"CASE_REGISTRATION\",\"date\":\"" + today() + "\",\"note\":\"x\"}").body()).contains("assignment_pending");

        assertThat(assign("demo.range.a", id, "demo.io1", Map.of()).statusCode()).isEqualTo(200);
        HttpResponse<String> after = open("demo.io1", id);
        assertThat((Boolean) json(after, "$.workflow.officer.suggestion")).isFalse();
        assertThat((String) json(after, "$.workflow.officer.instructions")).isEqualTo("Fictional instructions");
        assertThat((String) json(after, "$.workflow.steps[0].state")).isEqualTo("done");
        assertThat((String) json(after, "$.workflow.moves.forward")).isEqualTo("PRESS_NOTE_RELEASE");
        assertThat((Object) json(after, "$.workflow.moves.back")).as("an Inspector cannot move back").isNull();
        assertThat(count("select count(*) from audit.events where case_id=?::uuid and action='officer_confirmed'", id)).isEqualTo(1);
    }

    @Test
    void onlyASeniorOfficerOfTheUnitCanAssign() throws Exception {
        String id = suggested("TRAP");
        for (String login : List.of("demo.io1", "demo.io2", "demo.io3", "demo.dg", "acb.kiran.002", "acb.ravi.003", "acb.suresh.004", "acb.harika.020"))
            assertThat(assign(login, id, "demo.io1", Map.of()).statusCode()).as(login).isEqualTo(403);
        assertThat(assign("acb.arun.007", id, "demo.io1", Map.of()).statusCode()).as("another unit's DSP").isEqualTo(404);
        assertThat(assign("demo.range.a", id, "demo.io3", Map.of()).body()).as("another unit's officer").contains("officer_not_allowed");
        assertThat(assign("demo.range.a", id, "demo.range.a", Map.of()).body()).as("themselves").contains("officer_not_allowed");
        assertThat(assign("demo.range.a", id, "demo.io1", map("dueOn", today().minusDays(1).toString())).body()).contains("date_in_past");
        assertThat(assign("demo.range.a", id, "demo.io1", map("dueOn", "", "instructions", " ")).body()).contains("\"dueOn\":\"required\"", "\"instructions\":\"required\"");
        assertThat((Boolean) json(open("demo.io1", id), "$.workflow.officer.suggestion")).isTrue();
    }

    @Test
    void theDirectorAssignsOnlyInAUnitWithoutASeniorOfficer() throws Exception {
        String id = json(register(signedInAs("demo.io3"), form("SURPRISE_CHECK", "demo.io3")), "$.caseId");
        HttpResponse<String> refused = assign("demo.dg", id, "demo.io3", Map.of());
        assertThat(refused.statusCode()).isEqualTo(409);
        assertThat(refused.body()).contains("supervisor_missing", "administrator");
        assertThat((String) json(open("demo.io3", id), "$.workflow.next.action")).isEqualTo("record_supervisor");
        supervise("demo.io3", "demo.dg");
        try {
            assertThat((List<?>) json(open("demo.dg", id), "$.workflow.assign.officers")).hasSize(1);
            assertThat(assign("demo.dg", id, "demo.io3", Map.of()).statusCode()).isEqualTo(200);
            assertThat((String) json(open("demo.io3", id), "$.workflow.moves.forward")).isEqualTo("GOVERNMENT_ACTION");
        } finally {
            supervise("demo.io3", null);
        }
        assertThat(signedInAs("demo.io3").post("/api/cases/" + id + "/stage", "{\"move\":\"forward\",\"from\":\"CASE_REGISTRATION\",\"date\":\"" + today() + "\",\"note\":\"x\"}").body())
                .as("no supervisor any more").contains("supervisor_missing");
    }

    @Test
    void reassignmentNeedsAReasonAndAHandoverAndEndsTheOldOfficersAccessAtOnce() throws Exception {
        String id = readyToMove(suggested("TRAP"));
        jdbc.update("insert into workflow.tasks(case_id,title,assigned_user_id) values (?::uuid,'Fictional open task',?)", id, userId("demo.io1"));
        jdbc.update("insert into docs.evidence_items(case_id,evidence_no,evidence_type,current_custodian_id) values (?::uuid,'TEST-EV-HELD','Paper',?)", id, userId("demo.io1"));
        Browser oldOfficer = signedInAs("demo.io1");
        assertThat(oldOfficer.get("/api/cases/" + id).statusCode()).isEqualTo(200);
        assertThat(assign("demo.range.a", id, "demo.io2", Map.of()).body()).contains("\"reason\":\"required\"", "\"handover\":\"required\"");
        assertThat((List<String>) json(open("demo.range.a", id), "$.workflow.assign.openTasks")).containsExactly("Fictional open task");
        assertThat((List<String>) json(open("demo.range.a", id), "$.workflow.assign.evidenceHeld")).containsExactly("TEST-EV-HELD");

        assertThat(assign("demo.range.a", id, "demo.io2", Map.of("reason", "On leave", "handover", "Papers given")).statusCode()).isEqualTo(200);
        assertThat(oldOfficer.get("/api/cases/" + id).statusCode()).as("same session, next request").isEqualTo(404);
        assertThat(oldOfficer.get("/api/cases").body()).doesNotContain(id);
        HttpResponse<String> now = open("demo.io2", id);
        assertThat((String) json(now, "$.workflow.handovers[0].notes")).isEqualTo("Papers given");
        assertThat((List<String>) json(now, "$.workflow.handovers[0].openTasks")).containsExactly("Fictional open task");
        assertThat((List<String>) json(now, "$.workflow.handovers[0].evidenceHeld")).containsExactly("TEST-EV-HELD");
        assertThat(jdbc.queryForObject("select before_data::text||after_data::text from audit.events where case_id=?::uuid and action='officer_reassigned' and reason='On leave'", String.class, id))
                .contains("Demo Investigating Officer 1", "Papers given");
        assertThat(count("select count(*) from casework.case_assignments where case_id=?::uuid and status='active' and effective_to is null", id)).isEqualTo(1);
        assertThat(count("select count(*) from casework.case_assignments where case_id=?::uuid", id)).as("nothing is overwritten").isEqualTo(3);
    }

    @Test
    void afterConfirmationTheOfficerCannotBeChangedAnotherWay() throws Exception {
        String id = suggested("SURPRISE_CHECK"), second = jdbc.queryForObject("select display_name from iam.users where login_name='demo.io2'", String.class);
        Map<String, Object> form = form("SURPRISE_CHECK", "demo.io2");
        Browser senior = signedInAs("demo.range.a");
        Callable<HttpResponse<String>> edit = () -> senior.send("PUT", "/api/cases/" + id + "/registration",
                mapper.writeValueAsString(map("data", form, "version", json(senior.get("/api/cases/" + id), "$.registration.version"), "acknowledged", true)));
        assertThat(edit.call().statusCode()).as("still a suggestion").isEqualTo(200);
        assertThat((Boolean) json(open("demo.io2", id), "$.workflow.officer.suggestion")).isTrue();
        assertThat(open("demo.io1", id).statusCode()).isEqualTo(404);

        assertThat(assign("demo.range.a", id, "demo.io1", Map.of()).statusCode()).as("another officer than the suggested one").isEqualTo(200);
        assertThat(edit.call().body()).contains("use_assignment");
        assertThat(senior.send("PATCH", "/api/cases/" + id, "{\"officer\":\"" + second + "\"}").body()).contains("use_assignment");
        assertThat(open("demo.io1", id).statusCode()).isEqualTo(200);
    }

    @Test
    void twoSeniorOfficersCannotBothAssign() throws Exception {
        String id = suggested("SURPRISE_CHECK"), from = json(open("demo.range.a", id), "$.workflow.assign.from");
        List<Callable<HttpResponse<String>>> both = List.of(() -> assign("demo.range.a", id, "demo.io1", Map.of("from", from)), () -> assign("demo.range.a", id, "demo.io2", Map.of("from", from)));
        List<Integer> answers = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(2)) {
            for (var answer : pool.invokeAll(both)) answers.add(answer.get().statusCode());
        }
        assertThat(answers).containsExactlyInAnyOrder(200, 409);
    }

    @Test
    void lateWorkIsShownAsOverdue() throws Exception {
        String id = suggested("TRAP");
        assertThat((Boolean) json(open("demo.io1", id), "$.workflow.steps[0].overdue")).isFalse();
        clock.ahead = Duration.ofDays(3);
        assertThat((Boolean) json(open("demo.io1", id), "$.workflow.steps[0].overdue")).as("assignment is allowed 2 days").isTrue();
        assertThat((Integer) json(open("demo.io1", id), "$.workflow.stage.days")).isEqualTo(3);
        assertThat((Boolean) json(open("demo.io1", id), "$.workflow.stage.overdue")).as("this stage is allowed 10 days").isFalse();
        clock.ahead = Duration.ZERO;
        readyToMove(id);
        clock.ahead = Duration.ofDays(31);
        HttpResponse<String> late = open("demo.io1", id);
        assertThat((Boolean) json(late, "$.workflow.stage.overdue")).isTrue();
        assertThat((Boolean) json(late, "$.workflow.steps[1].overdue")).as("evidence is allowed 30 days").isTrue();
        assertThat((Boolean) json(late, "$.workflow.officer.overdue")).isTrue();
    }

    @Test
    void stagesThatDoNotApplyAreShownThatWay() throws Exception {
        List<String> states = json(open("demo.io1", suggested("SURPRISE_CHECK")), "$.workflow.stages[*].state");
        assertThat(states).containsExactly("not_applicable", "not_applicable", "not_applicable", "current", "not_applicable", "pending", "pending", "not_applicable", "not_applicable", "not_applicable");
        assertThat((List<String>) json(open("demo.io1", suggested("TRAP")), "$.workflow.stages[*].state")).startsWith("done", "done", "done", "current", "pending").doesNotContain("not_applicable");
    }

    /** seniorOfficers repeats the rules of visible_cases for all users at once. This keeps the two the same. */
    @Test
    void theListOfSeniorOfficersMatchesWhoCanOpenTheCase() {
        List<String> seniors = List.of("demo.range.a", "acb.arun.007", "acb.vijay.006", "acb.prasad.005", "acb.meena.017");
        List<UUID> cases = jdbc.queryForList("select case_id from casework.cases order by case_no", UUID.class);
        Map<UUID, Set<UUID>> listed = new HashMap<>();
        for (UUID id : cases) access.seniorOfficers(id).forEach(p -> listed.computeIfAbsent(p.userId(), x -> new HashSet<>()).add(id));
        for (String login : seniors) {
            UUID user = userId(login);
            Set<UUID> visible = new HashSet<>(named.queryForList(CaseAccess.WITH_VISIBLE_CASES + "select case_id from visible_cases", Map.of("userId", user), UUID.class));
            visible.removeAll(jdbc.queryForList("select case_id from casework.case_assignments where user_id=? and status='active' and effective_to is null", UUID.class, user));
            assertThat(listed.getOrDefault(user, Set.of())).as(login).isEqualTo(visible);
        }
        assertThat(listed.get(userId("demo.range.a"))).isNotEmpty();
    }
}
