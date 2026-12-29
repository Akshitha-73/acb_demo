package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Goes through Tomcat, because Tomcat is what rejected the slashes. */
class CaseUrlTest extends ApiTest {
    /** As the Director General, who can open every case. */
    private HttpResponse<String> send(String method, String path, String json) throws Exception {
        return signedInAs("demo.dg").send(method, path, json);
    }

    /** As the assigned officer, who may change the case. */
    private HttpResponse<String> sendAsOfficer(String caseId, String method, String path, String json) throws Exception {
        String login = jdbc.queryForObject("select u.login_name from casework.case_assignments a join iam.users u using(user_id) where a.case_id=?::uuid and a.status='active'", String.class, caseId);
        return signedInAs(login).send(method, path, json);
    }

    private String idOf(String caseNo) {
        return caseId(caseNo);
    }

    private void assertOpens(String caseNo) throws Exception {
        HttpResponse<String> r = send("GET", "/api/cases/" + idOf(caseNo), null);
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat((String) JsonPath.read(r.body(), "$.caseNo")).isEqualTo(caseNo);
    }

    @Test
    void opensCaseWithSlashesInItsNumber() throws Exception {
        assertOpens("ACB/2026/00100");
    }

    @Test
    void opensDemoCase() throws Exception {
        assertOpens("DEMO-012");
    }

    @Test
    void unknownIdReturns404() throws Exception {
        assertThat(send("GET", "/api/cases/" + UNKNOWN_ID, null).statusCode()).isEqualTo(404);
        assertThat(send("PATCH", "/api/cases/" + UNKNOWN_ID, "{\"priority\":\"high\"}").statusCode()).isEqualTo(404);
        assertThat(send("POST", "/api/cases/" + UNKNOWN_ID + "/stage", "{\"stage\":\"Investigation\"}").statusCode()).isEqualTo(404);
    }

    @Test
    void malformedIdReturns404() throws Exception {
        assertThat(send("GET", "/api/cases/not-an-id", null).statusCode()).isEqualTo(404);
    }

    @Test
    void editsCaseWithSlashesInItsNumber() throws Exception {
        String id = idOf("ACB/2026/00099");
        String officer = jdbc.queryForObject("select display_name from iam.users where login_name='demo.io1'", String.class);
        assertThat(sendAsOfficer(id, "PATCH", "/api/cases/" + id, "{\"priority\":\"high\",\"officer\":\"" + officer + "\"}").statusCode()).as("the officer is changed on the case page only").isEqualTo(422);
        assertThat(sendAsOfficer(id, "PATCH", "/api/cases/" + id, "{\"priority\":\"high\"}").statusCode()).isEqualTo(200);
        HttpResponse<String> r = send("GET", "/api/cases/" + id, null);
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat((String) JsonPath.read(r.body(), "$.priority")).isEqualTo("High");
    }

    @Test
    void changesStageOfCaseWithSlashesInItsNumber() throws Exception {
        String id = jdbc.queryForObject("select c.case_id::text from casework.cases c join ref.lifecycle_stages s on s.stage_id=c.current_stage_id "
                + "where c.case_no like 'ACB/2026/%' and s.name='Court Filing' order by c.case_no limit 1", String.class);
        String today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).toString();
        jdbc.update("delete from workflow.stages_not_used where stage_code='JUDGEMENT'");
        jdbc.update("insert into iam.user_supervisors(user_id,supervisor_id) select a.user_id,u.user_id from casework.case_assignments a, iam.users u where a.case_id=?::uuid and a.status='active' and u.login_name='demo.dg'", id);
        try {
            HttpResponse<String> r = sendAsOfficer(id, "POST", "/api/cases/" + id + "/stage", "{\"move\":\"forward\",\"from\":\"COURT_FILING\",\"date\":\"" + today + "\",\"note\":\"x\"}");
            assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
            assertThat((String) JsonPath.read(r.body(), "$.stage")).isEqualTo("Judgement");
        } finally {
            jdbc.update("delete from iam.user_supervisors where supervisor_id=(select user_id from iam.users where login_name='demo.dg')");
            jdbc.update("insert into workflow.stages_not_used values ('SURPRISE_CHECK','JUDGEMENT'),('DISCREET_ENQUIRY','JUDGEMENT'),('REGULAR_ENQUIRY','JUDGEMENT')");
        }
    }

    @Test
    void everyListWithOpenButtonsReturnsTheDatabaseId() throws Exception {
        for (String[] list : new String[][]{{"/api/cases", "$[*]"}, {"/api/workflow", "$.cases[*]"}, {"/api/dashboard", "$.recent[*]"}}) {
            String body = send("GET", list[0], null).body();
            List<Object> rows = JsonPath.read(body, list[1]);
            List<String> ids = JsonPath.read(body, list[1] + ".caseId");
            assertThat(rows).as(list[0]).isNotEmpty();
            assertThat(ids).as(list[0]).hasSameSizeAs(rows).allMatch(id -> id.length() == 36);
        }
    }
}
