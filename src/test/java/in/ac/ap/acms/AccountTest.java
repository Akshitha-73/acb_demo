package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import in.ac.ap.acms.login.Passwords;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Adding a user, archived users, and the menu at the top right. Every name is fictional. */
class AccountTest extends RegistrationForms {
    private static final String ADMIN = "acb.harika.020";
    @Autowired
    Passwords passwords;

    private Map<String, Object> newUser(String username, String rank, String supervisor) {
        return map("name", "Fictional " + username, "username", username, "rank", rank, "unitId", unit("Demo Range A"), "supervisorId", supervisor == null ? "" : userId(supervisor).toString(), "email", username + "@example.org", "phone", "+91 90000 00000");
    }

    private String unit(String name) {
        return jdbc.queryForObject("select unit_id::text from org.units where unit_name=?", String.class, name);
    }

    private HttpResponse<String> add(Map<String, Object> user) throws Exception {
        return signedInAs(ADMIN).post("/api/admin/users", mapper.writeValueAsString(user));
    }

    private static String fresh(String start) {
        return start + "." + UUID.randomUUID().toString().substring(0, 8).replaceAll("^\\d", "a");
    }

    private String errorsOf(Map<String, Object> user) throws Exception {
        HttpResponse<String> answer = add(user);
        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(422);
        return JsonPath.read(answer.body(), "$.errors").toString();
    }

    // ---------- Adding a user ----------

    @Test
    void aNewInspectorChangesTheTemporaryPasswordAndSeesOnlyTheirOwnCases() throws Exception {
        String login = fresh("new.inspector"), other = readyToMove(json(register(signedInAs("demo.io1"), form("TRAP", "demo.io1")), "$.caseId"));
        String temporary = json(add(newUser(login, "INSPECTOR", "demo.range.a")), "$.password");
        Browser browser = new Browser();
        assertThat(browser.login(login, temporary).statusCode()).isEqualTo(200);
        assertThat(browser.get("/api/cases").statusCode()).as("before the password is changed").isEqualTo(403);
        assertThat(browser.post("/api/auth/password", "{\"current\":\"" + temporary + "\",\"password\":\"Fictional-words-88\"}").statusCode()).isEqualTo(204);
        assertThat((List<?>) json(browser.get("/api/cases"), "$")).isEmpty();
        assertThat(browser.get("/api/cases/" + other).statusCode()).isEqualTo(404);
        // The app checks both: the officer menu, and what the officer sees after the case was given to them.
        assertThat((List<String>) json(signedInAs("demo.range.a").get("/api/cases/" + other), "$.workflow.assign.officers[*].name")).contains("Fictional " + login);
        assertThat(assign("demo.range.a", other, login, map("reason", "Workload", "handover", "All papers")).statusCode()).isEqualTo(200);
        assertThat(browser.get("/api/cases/" + other).statusCode()).isEqualTo(200);
        assertThat(signedInAs("demo.io1").get("/api/cases/" + other).statusCode()).isEqualTo(404);

        Map<String, Object> entry = jdbc.queryForMap("select actor_user_id, after_data::text after, reason from audit.events where action='create' and resource_type='user' and resource_id=?", userId(login));
        assertThat(entry.get("actor_user_id")).isEqualTo(userId(ADMIN));
        assertThat(entry.toString()).contains("INSPECTOR", "Demo Range A").doesNotContain(temporary);
    }

    @Test
    void aNewDspSeesTheCasesOfTheirUnit() throws Exception {
        String login = fresh("new.dsp");
        json(add(newUser(login, "DSP", "demo.range.a")), "$.password");
        passwords.set(userId(login), "Fictional-words-88", false);
        List<String> own = json(signedInAs(login).get("/api/cases"), "$[*].unit");
        assertThat(own).isNotEmpty().containsOnly("Demo Range A");
    }

    @Test
    void aWrongFormIsRefusedFieldByField() throws Exception {
        assertThat(errorsOf(Map.of())).contains("name", "username", "rank", "unitId", "required");
        assertThat(errorsOf(newUser("DEMO.IO1", "INSPECTOR", "demo.range.a"))).contains("username_taken");
        for (String bad : List.of("ab", "two words", "9lives", "a..b", "x@y.z", "a.")) assertThat(errorsOf(newUser(bad, "INSPECTOR", "demo.range.a"))).as(bad).contains("bad_username");
        assertThat(errorsOf(newUser(fresh("x"), "INSPECTOR", null))).contains("supervisorId", "required");
        assertThat(errorsOf(newUser(fresh("x"), "SP", "acb.arun.007"))).contains("supervisor_not_higher"); // a DSP
        assertThat(errorsOf(newUser(fresh("x"), "INSPECTOR", ADMIN))).contains("supervisor_not_higher");
        assertThat(errorsOf(newUser(fresh("x"), "EMPEROR", null))).contains("unknown_choice");
        Map<String, Object> contact = newUser(fresh("x"), "INSPECTOR", "demo.range.a");
        contact.putAll(Map.of("email", "nobody", "phone", "call me", "unitId", UNKNOWN_ID));
        assertThat(errorsOf(contact)).contains("bad_email", "bad_phone", "unknown_choice");
        assertThat(signedInAs("demo.dg").post("/api/admin/users", "{}").statusCode()).isEqualTo(403);
    }

    @Test
    void theShortestPasswordComesFromTheSettingButIsNeverBelowSix() throws Exception {
        assertThat((Integer) json(new Browser().get("/api/auth/me"), "$.passwordMinLength")).isEqualTo(12);
        assertThat(passwords.problem("elevenchars", "x")).contains("Use at least 12 characters");
        Passwords demo = new Passwords(jdbc, 6), careless = new Passwords(jdbc, 1);
        assertThat(demo.problem("sixsix", "x")).isEmpty();
        assertThat(demo.problem("five5", "x")).contains("Use at least 6 characters");
        assertThat(careless.problem("five5", "x")).contains("Use at least 6 characters");
    }

    // ---------- Archived users ----------

    @Test
    void anArchivedOfficerIsInNoListAndTheirCaseAsksForAnother() throws Exception {
        String login = fresh("gone.officer"), name = "Fictional " + login, password = "Fictional-words-88";
        json(add(newUser(login, "INSPECTOR", "demo.range.a")), "$.password");
        passwords.set(userId(login), password, false);
        String id = readyToMove(json(register(signedInAs("demo.io1"), form("TRAP", "demo.io1")), "$.caseId"));
        assertThat(assign("demo.range.a", id, login, map("reason", "Workload", "handover", "All papers")).statusCode()).isEqualTo(200);
        Browser open = new Browser();
        assertThat(open.login(login, password).statusCode()).isEqualTo(200);

        jdbc.update("update iam.users set is_active=false, archived_at=now() where login_name=?", login);
        assertThat(open.get("/api/cases").statusCode()).as("an open session").isEqualTo(401);
        assertThat(new Browser().login(login, password).statusCode()).isEqualTo(401);
        assertThat((List<String>) json(signedInAs(ADMIN).get("/api/admin/users"), "$[*].login")).contains("demo.io1").doesNotContain(login);
        for (String path : List.of("PUT /active", "POST /temporary-password")) {
            String[] route = path.split(" ");
            assertThat(signedInAs(ADMIN).send(route[0], "/api/admin/users/" + userId(login) + route[1], "{\"active\":true}").statusCode()).as(path).isEqualTo(404);
        }
        assertThat(signedInAs("demo.io1").get("/api/registration/options").body()).doesNotContain(name);
        for (String reader : List.of("demo.dg", "demo.range.a")) {
            HttpResponse<String> page = signedInAs(reader).get("/api/cases/" + id);
            assertThat((Boolean) json(page, "$.workflow.officer.inactive")).isTrue();
            assertThat((String) json(page, "$.workflow.officer.name")).isEqualTo(name);
            assertThat((String) json(page, "$.workflow.next.action")).isEqualTo("reassign");
            assertThat((List<Boolean>) json(signedInAs(reader).get("/api/cases"), "$[?(@.caseId=='" + id + "')].officerInactive")).containsExactly(true);
            assertThat((List<Boolean>) json(signedInAs(reader).get("/api/workflow"), "$.cases[?(@.caseId=='" + id + "')].officerInactive")).containsExactly(true);
        }
        assertThat((List<String>) json(signedInAs("demo.range.a").get("/api/cases/" + id), "$.workflow.assign.officers[*].name")).isNotEmpty().doesNotContain(name);
        assertThat(assign("demo.range.a", id, "demo.io1", map("reason", "Officer left", "handover", "All papers")).statusCode()).isEqualTo(200);
        HttpResponse<String> after = signedInAs("demo.range.a").get("/api/cases/" + id);
        assertThat((Boolean) json(after, "$.workflow.officer.inactive")).isFalse();
        assertThat((String) json(after, "$.workflow.handovers[0].from")).isEqualTo(name);
    }

    // ---------- Profile ----------

    @Test
    void aProfileShowsItsOwnerAndOnlyTheContactDetailsCanChange() throws Exception {
        Browser browser = signedInAs("demo.io2");
        HttpResponse<String> before = browser.get("/api/profile");
        assertThat((Map<String, Object>) json(before, "$")).containsEntry("username", "demo.io2").containsEntry("rank", "Inspector").containsEntry("unit", "Demo Range A").containsKeys("name", "supervisor", "lastSignIn");
        int audits = count("select count(*) from audit.events where action='update_contact'");
        String wish = "{\"email\":\"io2@example.org\",\"phone\":\"0863 2340000\",\"name\":\"Director\",\"rank\":\"DG\",\"username\":\"boss\",\"supervisor\":\"Nobody\"}";
        assertThat(browser.send("PUT", "/api/profile/contact", wish).statusCode()).isEqualTo(204);
        HttpResponse<String> after = browser.get("/api/profile");
        assertThat((Map<String, Object>) json(after, "$")).containsEntry("email", "io2@example.org").containsEntry("phone", "0863 2340000");
        for (String fixed : List.of("name", "rank", "username", "unit", "supervisor")) assertThat((Object) json(after, "$." + fixed)).as(fixed).isEqualTo(json(before, "$." + fixed));
        assertThat(browser.send("PUT", "/api/profile/contact", "{\"email\":\"x\",\"phone\":\"12\"}").body()).contains("bad_email", "bad_phone");
        assertThat(count("select count(*) from audit.events where action='update_contact'")).isEqualTo(audits + 1);
        assertThat(jdbc.queryForObject("select string_agg(after_data::text,'') from audit.events where action='update_contact'", String.class)).contains("email, phone").doesNotContain("2340000");
    }

    private static byte[] picture(String format, int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Random colours = new Random(1);
        for (int x = 0; x < width; x += 9) for (int y = 0; y < height; y += 9) image.setRGB(x, y, colours.nextInt());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, format, out);
        return out.toByteArray();
    }

    private HttpResponse<String> photo(Browser browser, byte[] file) throws Exception {
        return browser.upload("/api/profile/photo", Map.of(), "photo.png", HttpRequest.BodyPublishers.ofByteArray(file));
    }

    @Test
    void aPhotoIsDrawnAgainAndOnlyItsOwnerGetsIt() throws Exception {
        Browser browser = signedInAs("demo.io2");
        for (String format : List.of("png", "jpg")) {
            assertThat(photo(browser, picture(format, 700, 300)).statusCode()).as(format).isEqualTo(204);
            BufferedImage saved = ImageIO.read(new ByteArrayInputStream(browser.bytes("/api/profile/photo").body()));
            assertThat(List.of(saved.getWidth(), saved.getHeight())).containsExactly(256, 256);
        }
        assertThat((Boolean) json(browser.get("/api/profile"), "$.hasPhoto")).isTrue();
        assertThat(signedInAs("demo.io1").get("/api/profile/photo").statusCode()).isEqualTo(404);
        assertThat(photo(browser, "<script>alert(1)</script>".getBytes()).body()).contains("not_a_photo");
        assertThat(photo(browser, picture("gif", 20, 20)).body()).contains("not_a_photo");
        assertThat(photo(browser, new byte[2 * 1024 * 1024 + 1]).body()).contains("photo_too_large");
        byte[] cut = picture("png", 300, 300);
        assertThat(photo(browser, java.util.Arrays.copyOf(cut, cut.length / 3)).body()).contains("not_a_photo");
        assertThat(browser.send("DELETE", "/api/profile/photo", null).statusCode()).isEqualTo(204);
        assertThat(browser.get("/api/profile/photo").statusCode()).isEqualTo(404);
    }

    // ---------- Settings ----------

    @Test
    void settingsAreKeptWithTheAccount() throws Exception {
        assertThat((Map<String, Object>) json(signedInAs("demo.io3").get("/api/auth/me"), "$.settings")).containsEntry("textSize", "normal").containsEntry("theme", "light");
        assertThat(signedInAs("demo.io3").send("PUT", "/api/profile/settings", "{\"textSize\":\"large\",\"theme\":\"dark\",\"muted\":[\"reminders\"]}").statusCode()).isEqualTo(204);
        HttpResponse<String> later = signedInAs("demo.io3").get("/api/auth/me");
        assertThat((Map<String, Object>) json(later, "$.settings")).containsEntry("textSize", "large").containsEntry("theme", "dark");
        assertThat((List<String>) json(later, "$.settings.muted")).containsExactly("reminders");
        for (String bad : List.of("{}", "{\"textSize\":\"huge\",\"theme\":\"dark\"}", "{\"textSize\":\"large\",\"theme\":\"dark\",\"muted\":[\"overdue\"]}"))
            assertThat(signedInAs("demo.io3").send("PUT", "/api/profile/settings", bad).statusCode()).as(bad).isEqualTo(400);
    }

    @Test
    void updatesCanBeSwitchedOffButAssignmentsCannot() throws Exception {
        String switchOff = "{\"textSize\":\"normal\",\"theme\":\"light\",\"muted\":[\"reminders\",\"updates\"]}";
        assertThat(signedInAs("demo.io1").send("PUT", "/api/profile/settings", switchOff).statusCode()).isEqualTo(204);
        try {
            String id = readyToMove(json(register(signedInAs("demo.io1"), form("TRAP", "demo.io1")), "$.caseId"));
            String later = java.time.LocalDate.now().plusDays(50).toString();
            assertThat(signedInAs("demo.range.a").post("/api/cases/" + id + "/deadline", mapper.writeValueAsString(map("deadline", "officer", "dueOn", later, "reason", "More time"))).statusCode()).isEqualTo(204);
            assertThat((List<String>) json(signedInAs("demo.io1").get("/api/notifications"), "$.items[?(@.caseId=='" + id + "')].code")).containsExactly("ASSIGNED");
        } finally {
            signedInAs("demo.io1").send("PUT", "/api/profile/settings", switchOff.replaceAll("\\[.*]", "[]"));
        }
    }
}
