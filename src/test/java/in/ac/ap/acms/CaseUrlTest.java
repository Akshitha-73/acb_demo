package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Sends real HTTP requests through Tomcat, because Tomcat is what rejected the slashes.
 * TEST_DB_URL has no default on purpose: some tests change data and must never use the real database.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL}",
        "spring.datasource.username=postgres",
        "spring.datasource.password=${TEST_DB_PASSWORD}"})
class CaseUrlTest {
    private static final String UNKNOWN_ID = "00000000-0000-0000-0000-000000000000";

    @Value("${local.server.port}")
    int port;
    @Autowired
    JdbcTemplate jdbc;
    private final HttpClient http = HttpClient.newHttpClient();

    private HttpResponse<String> send(String method, String path, String json) throws Exception {
        HttpRequest.BodyPublisher body = json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json);
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json").method(method, body).build(), HttpResponse.BodyHandlers.ofString());
    }

    private String idOf(String caseNo) {
        return jdbc.queryForObject("select case_id::text from casework.cases where case_no=?", String.class, caseNo);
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
        assertThat(send("PATCH", "/api/cases/" + UNKNOWN_ID, "{\"priority\":\"High\"}").statusCode()).isEqualTo(404);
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
        HttpResponse<String> r = send("PATCH", "/api/cases/" + id, "{\"priority\":\"High\",\"officer\":\"" + officer + "\"}");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat((String) JsonPath.read(r.body(), "$.priority")).isEqualTo("High");
        assertThat((String) JsonPath.read(r.body(), "$.officer")).isEqualTo(officer);
    }

    @Test
    void changesStageOfCaseWithSlashesInItsNumber() throws Exception {
        String id = jdbc.queryForObject("select c.case_id::text from casework.cases c join ref.lifecycle_stages s on s.stage_id=c.current_stage_id "
                + "where c.case_no like 'ACB/2026/%' and s.name='Investigation' order by c.case_no limit 1", String.class);
        HttpResponse<String> r = send("POST", "/api/cases/" + id + "/stage", "{\"stage\":\"Chargesheet Filing\"}");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat((String) JsonPath.read(r.body(), "$.stage")).isEqualTo("Chargesheet Filing");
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
