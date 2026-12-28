package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Sends real HTTP requests to the running app, backed by real Postgres.
 * TEST_DB_URL has no default on purpose: some tests change data and must never use the real database.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL}",
        "spring.datasource.username=postgres",
        "spring.datasource.password=${TEST_DB_PASSWORD}",
        "acms.demo-login.enabled=true"})
@Import(FakeAiClient.class)
abstract class ApiTest {
    static final String UNKNOWN_ID = "00000000-0000-0000-0000-000000000000";

    @Value("${local.server.port}")
    int port;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    FakeAiClient ai;

    @BeforeEach
    void aiWorks() {
        ai.reset();
    }

    /** One browser: it keeps its own session cookie. */
    class Browser {
        final CookieManager cookies = new CookieManager();
        final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies).build();

        HttpResponse<String> send(String method, String path, String json) throws Exception {
            HttpRequest.BodyPublisher body = json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json);
            return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .header("Content-Type", "application/json").method(method, body).build(), HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> get(String path) throws Exception {
            return send("GET", path, null);
        }

        HttpResponse<String> post(String path, String json) throws Exception {
            return send("POST", path, json);
        }

        String sessionId() {
            return cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("JSESSIONID"))
                    .map(java.net.HttpCookie::getValue).findFirst().orElse(null);
        }
    }

    Browser signedInAs(String login) throws Exception {
        Browser browser = new Browser();
        assertThat(browser.post("/api/auth/login", "{\"username\":\"" + login + "\"}").statusCode()).isEqualTo(200);
        return browser;
    }

    static <T> T json(HttpResponse<String> response, String path) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JsonPath.read(response.body(), path);
    }

    /** A case someone may not see looks like a missing one. An administrator is refused before any case is looked up. */
    static int blockedStatus(String login) {
        return login.equals("acb.harika.020") ? 403 : 404;
    }

    /** Runs the index as an administrator and waits for it to finish. */
    HttpResponse<String> indexDocuments() throws Exception {
        Browser admin = signedInAs("acb.harika.020");
        assertThat(admin.post("/api/admin/search-index", null).statusCode()).isEqualTo(202);
        for (int i = 0; i < 300; i++) {
            HttpResponse<String> status = admin.get("/api/admin/search-index");
            if (!(Boolean) json(status, "$.progress.running")) return status;
            Thread.sleep(50);
        }
        throw new AssertionError("Indexing did not finish");
    }

    String caseId(String caseNo) {
        return jdbc.queryForObject("select case_id::text from casework.cases where case_no=?", String.class, caseNo);
    }

    String documentId(String caseNo) {
        return jdbc.queryForObject("select d.document_id::text from docs.documents d join casework.cases c using(case_id) where c.case_no=? order by d.title limit 1", String.class, caseNo);
    }

    UUID userId(String login) {
        return jdbc.queryForObject("select user_id from iam.users where login_name=?", UUID.class, login);
    }
}
