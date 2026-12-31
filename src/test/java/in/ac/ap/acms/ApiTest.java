package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Sends real HTTP requests to the running app, backed by real Postgres. The app signs in as acms_app, as in production.
 * The tests prepare and inspect data as acms_owner.
 * TEST_DB_URL has no default on purpose: some tests change data and must never use the real database.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL}",
        "spring.datasource.username=acms_app",
        "spring.datasource.password=${TEST_DB_APP_PASSWORD}",
        "acms.evidence.dir=target/evidence-test",
        "acms.overdue-check.hourly=false",
        "acms.search.auto-index=false",
        "acms.agents.scheduled=false",
        "acms.reports.scheduled=false",
        "acms.rules.scheduled=false",
        "acms.chats.scheduled=false",
        "acms.demo-login.enabled=true"})
@Import({FakeAiClient.class, TestClock.class, in.ac.ap.acms.drafting.FakePdfMaker.class})
abstract class ApiTest {
    static final String UNKNOWN_ID = "00000000-0000-0000-0000-000000000000";

    @Value("${local.server.port}")
    int port;
    static final JdbcTemplate jdbc = ownerAfterSchemaUpdate();
    @Autowired
    FakeAiClient ai;
    @Autowired
    TestClock clock;

    private static JdbcTemplate ownerAfterSchemaUpdate() {
        String url = System.getenv("TEST_DB_URL"), password = System.getenv("TEST_DB_OWNER_PASSWORD");
        try {
            SchemaUpdate.run(url, "acms_owner", password);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
        return new JdbcTemplate(new DriverManagerDataSource(url, "acms_owner", password));
    }

    @BeforeEach
    void aiWorks() {
        ai.reset();
        clock.ahead = java.time.Duration.ZERO;
    }

    /** One browser: it keeps its own session cookie. */
    class Browser {
        final CookieManager cookies = new CookieManager();
        final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies).build();

        HttpResponse<String> send(String method, String path, String json) throws Exception {
            HttpRequest.BodyPublisher body = json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json);
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json").method(method, body);
            if (!method.equals("GET")) request.header("X-XSRF-TOKEN", csrfToken());
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> get(String path) throws Exception {
            return send("GET", path, null);
        }

        HttpResponse<String> post(String path, String json) throws Exception {
            return send("POST", path, json);
        }

        /** A form with an optional file, as the evidence form sends it. */
        HttpResponse<String> upload(String path, java.util.Map<String, String> fields, String fileName, HttpRequest.BodyPublisher file) throws Exception {
            String line = "--test-boundary", text = "";
            for (var f : fields.entrySet()) text += line + "\r\nContent-Disposition: form-data; name=\"" + f.getKey() + "\"\r\nContent-Type: text/plain; charset=UTF-8\r\n\r\n" + f.getValue() + "\r\n";
            if (file != null) text += line + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + fileName + "\"\r\nContent-Type: text/html\r\n\r\n";
            HttpRequest.BodyPublisher body = HttpRequest.BodyPublishers.concat(HttpRequest.BodyPublishers.ofString(text), file == null ? HttpRequest.BodyPublishers.noBody() : file, HttpRequest.BodyPublishers.ofString("\r\n" + line + "--\r\n"));
            return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "multipart/form-data; boundary=test-boundary").header("X-XSRF-TOKEN", csrfToken()).POST(body).build(), HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<byte[]> bytes(String path) throws Exception {
            return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(), HttpResponse.BodyHandlers.ofByteArray());
        }

        HttpResponse<byte[]> postForBytes(String path, String json) throws Exception {
            return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json").header("X-XSRF-TOKEN", csrfToken()).POST(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofByteArray());
        }

        /** The login page's own request. */
        HttpResponse<String> login(String username, String password) throws Exception {
            String form = "username=" + URLEncoder.encode(username, StandardCharsets.UTF_8) + "&password=" + URLEncoder.encode(password, StandardCharsets.UTF_8);
            return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/login")).header("Content-Type", "application/x-www-form-urlencoded")
                    .header("X-XSRF-TOKEN", csrfToken()).POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
        }

        String csrfToken() throws Exception {
            if (cookie("XSRF-TOKEN") == null) get("/api/auth/me");
            return cookie("XSRF-TOKEN");
        }

        String sessionId() {
            return cookie("JSESSIONID");
        }

        private String cookie(String name) {
            return cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals(name))
                    .map(java.net.HttpCookie::getValue).findFirst().orElse(null);
        }
    }

    /** Through the passwordless picker, which is on for these tests. LoginTest covers the real login. */
    Browser signedInAs(String login) throws Exception {
        Browser browser = new Browser();
        assertThat(browser.post("/api/auth/demo-login", "{\"username\":\"" + login + "\"}").statusCode()).isEqualTo(200);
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
