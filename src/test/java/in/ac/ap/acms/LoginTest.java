package in.ac.ap.acms;

import in.ac.ap.acms.login.Passwords;
import org.apache.catalina.Context;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/** The real login: username and password. */
@ExtendWith(OutputCaptureExtension.class)
class LoginTest extends ApiTest {
    private static final String USER = "demo.io4", ADMIN = "acb.harika.020", PASSWORD = "First-Secret-4417", NEW = "Second-Secret-8820";
    @Autowired
    Passwords passwords;
    @Autowired
    ServletWebServerApplicationContext server;

    @BeforeEach
    void aUserWithAPassword() {
        jdbc.update("delete from iam.login_attempts");
        jdbc.update("update iam.users set is_active = true where login_name = ?", USER);
        passwords.set(userId(USER), PASSWORD, false);
    }

    /** Other tests share this database, and a user with a temporary password can open nothing. */
    @AfterEach
    void nobodyIsLeftWithATemporaryPassword() {
        jdbc.update("update iam.login_state set must_change = false, temporary_until = null");
        jdbc.update("update iam.users set is_active = true where login_name = ?", USER);
        jdbc.update("delete from iam.login_attempts");
    }

    private Browser loggedIn() throws Exception {
        Browser browser = new Browser();
        assertThat(browser.login(USER, PASSWORD).statusCode()).isEqualTo(200);
        return browser;
    }

    private List<String> events(String login) {
        return jdbc.queryForList("select event_type || coalesce(':' || failure_code, '') from iam.auth_events where user_id = ? order by occurred_at desc limit 8", String.class, userId(login));
    }

    private String temporaryPassword() throws Exception {
        return json(signedInAs(ADMIN).post("/api/admin/users/" + userId(USER) + "/temporary-password", null), "$.password");
    }

    private static String change(String current, String password) {
        return "{\"current\":\"" + current + "\",\"password\":\"" + password + "\"}";
    }

    // ---------- Signing in ----------

    @Test
    void theRightPasswordSignsInAndShowsNameRankAndUnit() throws Exception {
        Browser browser = loggedIn();
        HttpResponse<String> me = browser.get("/api/auth/me");
        assertThat((String) json(me, "$.displayName")).isEqualTo("Demo Investigating Officer 4");
        assertThat((String) json(me, "$.role")).isEqualTo("Inspector");
        assertThat((String) json(me, "$.unit")).isEqualTo("Demo Range C");
        assertThat(browser.get("/api/cases").statusCode()).isEqualTo(200);
        assertThat(browser.get("/").statusCode()).isEqualTo(200);
        assertThat(events(USER).getFirst()).isEqualTo("login");
        assertThat(new Browser().login(" DEMO.IO4 ", PASSWORD).statusCode()).as("capitals and spaces around the username").isEqualTo(200);
    }

    @Test
    void everyWrongLoginLooksTheSame() throws Exception {
        HttpResponse<String> wrongPassword = new Browser().login(USER, "not-the-password");
        assertThat(wrongPassword.statusCode()).isEqualTo(401);
        assertThat(wrongPassword.body()).contains("Wrong username or password");
        jdbc.update("update iam.users set is_active = false where login_name = ?", USER);
        for (HttpResponse<String> other : List.of(new Browser().login("nobody.here", "not-the-password"), new Browser().login("acb.arun.007", "not-the-password"),
                new Browser().login(USER, PASSWORD), new Browser().login("", ""), new Browser().login("bad\u0000name", "x"))) {
            assertThat(other.statusCode()).isEqualTo(401);
            assertThat(other.body()).isEqualTo(wrongPassword.body());
        }
        assertThat(events(USER)).contains("login:wrong_password", "login:disabled");
    }

    @Test
    void signingInGivesANewSessionAndSafeCookies() throws Exception {
        Browser browser = loggedIn();
        String first = browser.sessionId();
        HttpResponse<String> again = browser.login(USER, PASSWORD);
        assertThat(browser.sessionId()).isNotNull().isNotEqualTo(first);
        assertThat(again.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith("JSESSIONID"))).singleElement().asString()
                .contains("HttpOnly").containsIgnoringCase("SameSite=Strict").doesNotContain("Secure");
        HttpResponse<String> old = browser.http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/meta")).header("Cookie", "JSESSIONID=" + first).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(old.statusCode()).isEqualTo(401);
    }

    @Test
    void nothingOpensBeforeLoginExceptTheLoginPage() throws Exception {
        Browser visitor = new Browser();
        for (String open : List.of("/login", "/login.js", "/login.css", "/theme.css", "/acb-logo.png", "/fonts/dm-sans.woff2", "/api/health", "/api/auth/me")) assertThat(visitor.get(open).statusCode()).as(open).isEqualTo(200);
        for (String api : List.of("/api/meta", "/api/cases", "/api/dashboard", "/api/admin/users", "/api/audit")) assertThat(visitor.get(api).statusCode()).as(api).isEqualTo(401);
        assertThat(visitor.post("/api/auth/password", change(PASSWORD, NEW)).statusCode()).isEqualTo(401);
        assertThat(visitor.get("/").headers().firstValue("Location").orElse("")).endsWith("/login");
    }

    // ---------- Wrong attempts ----------

    @ParameterizedTest
    @ValueSource(strings = {USER, "nobody.here"})
    void fiveWrongAttemptsLockTheNameWhetherOrNotItExists(String name) throws Exception {
        for (int i = 1; i <= 4; i++) assertThat(new Browser().login(name, "wrong-" + i).statusCode()).isEqualTo(401);
        HttpResponse<String> fifth = new Browser().login(name, "wrong-5");
        assertThat(fifth.statusCode()).isEqualTo(423);
        assertThat(fifth.body()).contains("Too many wrong attempts").contains("15 minutes");
        assertThat(new Browser().login(name, PASSWORD).body()).isEqualTo(fifth.body());
    }

    @Test
    void aLockEndsAfterFifteenMinutesAndDoesNotAffectOthers() throws Exception {
        passwords.set(userId("demo.io3"), NEW, false);
        for (int i = 1; i <= 5; i++) new Browser().login(USER, "wrong");
        assertThat(events(USER)).contains("lockout:too_many_attempts");
        assertThat(new Browser().login(USER, PASSWORD).statusCode()).isEqualTo(423);
        assertThat(events(USER).getFirst()).isEqualTo("login:locked");
        assertThat(new Browser().login("demo.io3", NEW).statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForObject("select extract(epoch from locked_until - now())::int from iam.login_attempts where name_key = ?", Integer.class, USER)).isBetween(840, 900);
        jdbc.update("update iam.login_attempts set locked_until = now() - interval '1 second' where name_key = ?", USER);
        assertThat(new Browser().login(USER, "wrong").statusCode()).as("counting starts again").isEqualTo(401);
        assertThat(new Browser().login(USER, PASSWORD).statusCode()).isEqualTo(200);
    }

    @Test
    void aCorrectLoginResetsTheCount() throws Exception {
        for (int round = 0; round < 2; round++) {
            for (int i = 1; i <= 4; i++) assertThat(new Browser().login(USER, "wrong").statusCode()).isEqualTo(401);
            assertThat(new Browser().login(USER, PASSWORD).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void manyGuessesAtTheSameMomentCannotPassTheLimit() throws Exception {
        String checked = "select count(*) from iam.auth_events where user_id = ? and failure_code = 'wrong_password'";
        int before = jdbc.queryForObject(checked, Integer.class, userId(USER));
        List<Browser> browsers = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            Browser browser = new Browser();
            browser.csrfToken();
            browsers.add(browser);
        }
        try (var threads = Executors.newFixedThreadPool(16)) {
            List<Future<Integer>> answers = new ArrayList<>();
            for (Browser browser : browsers) answers.add(threads.submit(() -> browser.login(USER, "guess").statusCode()));
            for (Future<Integer> answer : answers) assertThat(answer.get()).isIn(401, 423);
        }
        assertThat(jdbc.queryForObject(checked, Integer.class, userId(USER)) - before).isEqualTo(5);
    }

    // ---------- Sessions ----------

    @Test
    void anUnusedSessionEndsAndIsRecorded() throws Exception {
        Browser browser = loggedIn();
        assertThat((Integer) json(browser.get("/api/auth/me"), "$.sessionSeconds")).isEqualTo(1800);
        var context = (Context) ((TomcatWebServer) server.getWebServer()).getTomcat().getHost().findChildren()[0];
        var session = context.getManager().findSession(browser.sessionId());
        assertThat(session.getMaxInactiveInterval()).as("30 minutes").isEqualTo(1800);
        session.setMaxInactiveInterval(1);
        Thread.sleep(2100);
        assertThat(browser.get("/api/cases").statusCode()).isEqualTo(401);
        assertThat((Boolean) json(browser.get("/api/auth/me"), "$.signedIn")).isFalse();
        assertThat(events(USER).getFirst()).isEqualTo("session_timeout");
    }

    @Test
    void signingOutEndsTheSession() throws Exception {
        Browser browser = loggedIn();
        assertThat(browser.post("/api/auth/logout", null).statusCode()).isEqualTo(204);
        assertThat(browser.get("/api/cases").statusCode()).isEqualTo(401);
        assertThat(events(USER).getFirst()).isEqualTo("logout");
    }

    @Test
    void disablingAUserEndsTheirSessionForGood() throws Exception {
        Browser user = loggedIn(), admin = signedInAs(ADMIN);
        String path = "/api/admin/users/" + userId(USER) + "/active";
        assertThat(admin.send("PUT", path, "{\"active\":false}").statusCode()).isEqualTo(204);
        assertThat(user.get("/api/cases").statusCode()).isEqualTo(401);
        assertThat(new Browser().login(USER, PASSWORD).statusCode()).isEqualTo(401);
        assertThat(admin.send("PUT", path, "{\"active\":true}").statusCode()).isEqualTo(204);
        assertThat(user.get("/api/cases").statusCode()).isEqualTo(401);
        assertThat(new Browser().login(USER, PASSWORD).statusCode()).isEqualTo(200);
        assertThat(admin.send("PUT", "/api/admin/users/" + userId(ADMIN) + "/active", "{\"active\":false}").statusCode()).as("own account").isEqualTo(409);
    }

    // ---------- First sign-in and passwords ----------

    @Test
    void aTemporaryPasswordOpensNothingUntilItIsChanged() throws Exception {
        Browser before = loggedIn();
        String temporary = temporaryPassword();
        assertThat(before.get("/api/cases").statusCode()).as("older session").isEqualTo(401);
        assertThat(new Browser().login(USER, PASSWORD).statusCode()).as("older password").isEqualTo(401);

        Browser browser = new Browser();
        assertThat(browser.login(USER, temporary).statusCode()).isEqualTo(200);
        assertThat((Boolean) json(browser.get("/api/auth/me"), "$.mustChangePassword")).isTrue();
        for (String blocked : List.of("/api/meta", "/api/cases", "/api/training", "/api/dashboard")) assertThat(browser.get(blocked).statusCode()).as(blocked).isEqualTo(403);
        assertThat(browser.get("/").headers().firstValue("Location").orElse("")).endsWith("/login");

        assertThat(browser.post("/api/auth/password", change(temporary, "too-short")).statusCode()).isEqualTo(400);
        assertThat(browser.post("/api/auth/password", change(temporary, "x".repeat(73))).statusCode()).isEqualTo(400);
        assertThat(browser.post("/api/auth/password", change(temporary, temporary)).statusCode()).isEqualTo(400);
        assertThat(browser.post("/api/auth/password", change("not-the-current-one", NEW)).statusCode()).isEqualTo(400);
        assertThat(browser.get("/api/cases").statusCode()).isEqualTo(403);

        String session = browser.sessionId();
        assertThat(browser.post("/api/auth/password", change(temporary, NEW)).statusCode()).isEqualTo(204);
        assertThat(browser.sessionId()).isNotEqualTo(session);
        assertThat(browser.get("/api/cases").statusCode()).isEqualTo(200);
        assertThat(new Browser().login(USER, temporary).statusCode()).isEqualTo(401);
        assertThat(new Browser().login(USER, NEW).statusCode()).isEqualTo(200);
        assertThat(events(USER)).contains("password_change", "password_change:wrong_password");
    }

    @Test
    void aTemporaryPasswordExpiresAfterADay() throws Exception {
        String temporary = temporaryPassword();
        assertThat(jdbc.queryForObject("select extract(epoch from temporary_until - now())::int from iam.login_state where user_id = ?", Integer.class, userId(USER))).isBetween(86300, 86400);
        jdbc.update("update iam.login_state set temporary_until = now() where user_id = ?", userId(USER));
        HttpResponse<String> expired = new Browser().login(USER, temporary);
        assertThat(expired.statusCode()).isEqualTo(403);
        assertThat(expired.body()).contains("has expired");
        assertThat(new Browser().login(USER, "a-wrong-guess").body()).as("only someone who knows the password learns this").contains("Wrong username or password");
    }

    @Test
    void anAdministratorCanSetUpANewUserAndRemoveALock() throws Exception {
        String fresh = "acb.vijay.006";
        jdbc.update("update iam.users set password_hash = null where login_name = ?", fresh);
        HttpResponse<String> issued = signedInAs(ADMIN).post("/api/admin/users/" + userId(fresh) + "/temporary-password", null);
        assertThat(new Browser().login(fresh, json(issued, "$.password")).statusCode()).isEqualTo(200);
        for (int i = 1; i <= 5; i++) new Browser().login(USER, "wrong");
        assertThat(new Browser().login(USER, temporaryPassword()).statusCode()).isEqualTo(200);
        assertThat(signedInAs("demo.dg").post("/api/admin/users/" + userId(USER) + "/temporary-password", null).statusCode()).isEqualTo(403);
    }

    @Test
    void passwordsAreStoredOnlyAsBcryptAndNeverLogged(CapturedOutput output) throws Exception {
        String temporary = temporaryPassword(), typedAsName = "Typed-As-Name-5512";
        Browser browser = new Browser();
        browser.login(USER, temporary);
        browser.login(typedAsName, "x");
        browser.login(USER, "Wrong-Secret-3301");
        browser.login(USER, temporary);
        browser.post("/api/auth/password", change(temporary, NEW));
        assertThat(jdbc.queryForObject("select password_hash from iam.users where login_name = ?", String.class, USER)).startsWith("{bcrypt}$2");
        List<String> stored = new ArrayList<>(List.of(output.getAll(), signedInAs(ADMIN).get("/api/admin/users").body(), signedInAs(ADMIN).get("/api/audit").body(), signedInAs("demo.dg").get("/api/audit").body()));
        for (String table : List.of("iam.users", "iam.login_state", "iam.login_attempts", "iam.auth_events", "audit.events"))
            stored.add(jdbc.queryForObject("select string_agg(to_jsonb(t)::text, ' ') from " + table + " t", String.class));
        for (String secret : List.of(PASSWORD, NEW, temporary, "Wrong-Secret-3301", typedAsName)) for (String text : stored) assertThat(text == null || !text.contains(secret)).isTrue();
        assertThat(stored.get(1)).doesNotContain("bcrypt").doesNotContain("$2a$");
    }

    // ---------- Requests from other sites ----------

    @Test
    void aRequestWithoutTheCsrfTokenIsRefused() throws Exception {
        Browser browser = loggedIn();
        for (String token : new String[]{null, "wrong"}) {
            for (String path : List.of("/api/auth/login", "/api/auth/logout", "/api/auth/password", "/api/reports/run", "/api/ai/search")) {
                HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString("{}"));
                if (token != null) request.header("X-XSRF-TOKEN", token);
                HttpResponse<String> refused = browser.http.send(request.build(), HttpResponse.BodyHandlers.ofString());
                assertThat(refused.statusCode()).as(path).isEqualTo(403);
                assertThat(refused.body()).contains("out of date");
            }
        }
        assertThat(browser.get("/api/cases").statusCode()).as("still signed in").isEqualTo(200);
    }

    @Test
    void administratorsAndDirectorsSeeSignInsInTheAuditLog() throws Exception {
        new Browser().login(USER, "wrong");
        for (String reader : List.of(ADMIN, "demo.dg")) {
            HttpResponse<String> audit = signedInAs(reader).get("/api/audit?kind=sign-in");
            assertThat((List<String>) json(audit, "$[*].detail")).contains("sign-in · wrong password");
            assertThat((List<String>) json(audit, "$[*].kind")).containsOnly("sign-in");
        }
    }
}
