package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import in.ac.ap.acms.demo.DemoCommand;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The local commands that prepare the demo, from the first to the last, and the stories shown with them. The steps build on each other.
 * It archives every other user, so it needs a database of its own: docker-compose.test.yml runs the tag "demo" apart from the other tests.
 */
@Tag("demo")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DemoSetupTest extends RegistrationForms {
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    private static final String PASSWORD = "Fictional-demo-words", DG = "vikram.varma", DSP = "lakshmi.devi", OFFICER = "arjun.naidu", ADMIN = "meera.joshi";
    private static final byte[] REPORT = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==");
    /** Days from the demo day to the due date, as approved. */
    private static final Map<String, Integer> DATES = Map.of("DEMO-013", -10, "DEMO-011", -5, "ACB/2026/00103", -2, "ACB/2026/00102", 1, "DEMO-014", 2, "ACB/2026/00108", 3, "ACB/2026/00105", 10, "ACB/2026/00107", 17, "ACB/2026/00104", 30, "ACB/2026/00106", 45);
    private static final List<String> NOT_LISTED = List.of("ACB/2026/00101", "DEMO-004", "DEMO-008");
    private static String output;

    // ---------- Helpers ----------

    private static int demo(String... command) {
        return demo(true, List.of(), command);
    }

    private static int demo(boolean demoMode, List<String> typed, String... command) {
        List<String> args = new ArrayList<>(List.of("demo"));
        args.addAll(List.of(command));
        Iterator<String> answers = typed.iterator();
        var source = new DriverManagerDataSource(System.getenv("TEST_DB_URL"), "acms_app", System.getenv("TEST_DB_APP_PASSWORD"));
        PrintStream out = System.out, err = System.err;
        ByteArrayOutputStream text = new ByteArrayOutputStream();
        PrintStream both = new PrintStream(text, true);
        System.setOut(both);
        System.setErr(both);
        try {
            return DemoCommand.run(args.toArray(String[]::new), demoMode, source, question -> answers.hasNext() ? answers.next() : null);
        } finally {
            System.setOut(out);
            System.setErr(err);
            output = text.toString();
        }
    }

    private Browser as(String login) throws Exception {
        Browser browser = new Browser();
        assertThat(browser.login(login, PASSWORD).statusCode()).as(login).isEqualTo(200);
        return browser;
    }

    private HttpResponse<String> post(String login, String path, Object... body) throws Exception {
        return as(login).post("/api" + path, mapper.writeValueAsString(map(body)));
    }

    private Map<String, Object> officer(String caseNo) {
        return jdbc.queryForMap("select u.login_name login, a.due_on, a.is_suggestion from casework.case_assignments a join casework.cases c using(case_id) join iam.users u on u.user_id=a.user_id where c.case_no=? and a.status='active' and a.effective_to is null", caseNo);
    }

    private LocalDate due(String caseNo) {
        return ((java.sql.Date) officer(caseNo).get("due_on")).toLocalDate();
    }

    private static long audits() {
        return jdbc.queryForObject("select count(*) from audit.events", Long.class);
    }

    /** Everything that names a person as the one who did it. */
    private int recordedAs(String login) {
        UUID id = userId(login);
        return count("select (select count(*) from audit.events where actor_user_id=? and action<>'view')+(select count(*) from workflow.events where actor_id=?)+(select count(*) from casework.case_assignments where assigned_by=?)"
                + "+(select count(*) from casework.case_handovers where recorded_by=?)+(select count(*) from docs.evidence_transfers where sent_by=?)+(select count(*) from docs.evidence_custody_events where recorded_by=?)"
                + "+(select count(*) from workflow.tasks where created_by=?)+(select count(*) from workflow.deadline_extensions where set_by=?)+(select count(*) from casework.cases where updated_by=?)", id, id, id, id, id, id, id, id, id);
    }

    private List<String> bell(String login, String caseNo) throws Exception {
        return JsonPath.read(as(login).get("/api/notifications").body(), "$.items[?(@.caseId=='" + caseId(caseNo) + "' && @.read==false)].code");
    }

    private HttpResponse<String> askForClosure() throws Exception {
        return as(OFFICER).upload("/api/cases/" + caseId("DEMO-013") + "/closure", Map.of("outcome", "no_action", "summary", "Fictional final summary"), "report.png", HttpRequest.BodyPublishers.ofByteArray(REPORT));
    }

    // ---------- Users ----------

    /** Eight cases like the ones registered by hand in the live demo, so that all 13 exist. */
    @Test
    @Order(1)
    void withoutDemoModeNothingRuns() throws Exception {
        List<String> types = List.of("TRAP", "DA", "CRIMINAL_MISCONDUCT", "SURPRISE_CHECK", "DISCREET_ENQUIRY", "REGULAR_ENQUIRY", "TRAP", "SURPRISE_CHECK");
        for (int i = 0; i < types.size(); i++) {
            String id = json(register(signedInAs("demo.io1"), form(types.get(i), "demo.io1")), "$.caseId");
            jdbc.update("update casework.cases set case_no=? where case_id=?::uuid", "ACB/2026/0010" + (i + 1), id);
        }
        String held = readyToMove(caseId("ACB/2026/00108")), type = jdbc.queryForObject("select code from ref.lookup_values where lookup_type='evidence_type' and is_active order by sort_order limit 1", String.class);
        json(signedInAs("demo.io1").upload("/api/cases/" + held + "/evidence", Map.of("type", type, "description", "Fictional token register", "collectedOn", TODAY.toString(), "collectedPlace", "Sample office", "collectedBy", userId("demo.io1").toString(), "location", "Safe 1"), null, null), "$.id");
        // The three items of DEMO-014 came without a holder. The first tests of the demo data gave them none either.
        jdbc.update("update docs.evidence_items set current_custodian_id=null where case_id=?::uuid", caseId("DEMO-014"));

        long before = audits();
        for (String command : List.of("create-users", "archive-others", "move-cases", "reset-dates", "restart")) {
            assertThat(demo(false, List.of(), command, "DEMO-013")).isEqualTo(1);
            assertThat(output).contains("only in demo mode");
        }
        assertThat(demo("nonsense")).isEqualTo(1);
        assertThat(demo("move-cases")).isEqualTo(1);
        assertThat(audits()).isEqualTo(before);
    }

    @Test
    @Order(2)
    void theFourUsersAreCreatedOnceAndGetOnePassword() throws Exception {
        assertThat(demo("create-users")).as(output).isZero();
        assertThat(demo("create-users")).isZero();
        assertThat(output).contains("exists already");
        assertThat(jdbc.queryForList("select r.code||' '||n.unit_name||' '||coalesce((select s.login_name from iam.user_supervisors x join iam.users s on s.user_id=x.supervisor_id where x.user_id=u.user_id),'-') from iam.users u join iam.user_roles ur using(user_id) join iam.roles r using(role_id) "
                + "join org.units n on n.unit_id=u.home_unit_id where u.login_name in ('vikram.varma','lakshmi.devi','arjun.naidu','meera.joshi') order by 1", String.class))
                .containsExactly("ADMINISTRATOR Head Office 001 -", "DG Head Office 001 -", "DSP Demo Range A vikram.varma", "INSPECTOR Demo Range A lakshmi.devi");
        assertThat(demo(true, List.of("short", "short"), "set-passwords")).isEqualTo(1);
        assertThat(demo(true, List.of(PASSWORD, PASSWORD + "x"), "set-passwords")).isEqualTo(1);
        assertThat(demo(true, List.of(), "set-passwords")).isEqualTo(1);
        assertThat(demo("archive-others")).isEqualTo(1);
        assertThat(output).contains("Meera Joshi has not signed in");
        assertThat(demo(true, List.of(PASSWORD, PASSWORD), "set-passwords")).as(output).isZero();
        assertThat(output).doesNotContain(PASSWORD);
        assertThat(demo("archive-others")).as("Meera has a password but has not used it").isEqualTo(1);
        assertThat(new Browser().login("system.demo-setup", PASSWORD).statusCode()).isEqualTo(401);
    }

    @Test
    @Order(3)
    void everybodyElseIsArchivedAndTheirNamesStay() throws Exception {
        assertThat(demo("move-cases")).isEqualTo(1);
        assertThat(output).contains("First archive the other users");
        as(ADMIN);
        Browser old = signedInAs("demo.io1");
        int users = count("select count(*) from iam.users"), others = count("select count(*) from iam.users where archived_at is null") - 4;
        long before = audits();
        String log = "select md5(string_agg(e::text,'' order by audit_event_id)) from (select * from audit.events where occurred_at < ?) e";
        var now = jdbc.queryForObject("select clock_timestamp()", java.time.OffsetDateTime.class);
        String same = jdbc.queryForObject(log, String.class, now);
        assertThat(demo("archive-others")).as(output).isZero();
        assertThat(output).contains(others + " users were archived");
        assertThat(audits()).isEqualTo(before + others);
        assertThat(jdbc.queryForObject(log, String.class, now)).as("older audit entries").isEqualTo(same);
        assertThat(count("select count(*) from iam.users")).isEqualTo(users);
        assertThat(jdbc.queryForList("select login_name from iam.users where is_active order by 1", String.class)).containsExactly(OFFICER, DSP, ADMIN, DG);
        assertThat(old.get("/api/cases").statusCode()).as("an open session").isEqualTo(401);
        assertThat(new Browser().post("/api/auth/demo-login", "{\"username\":\"demo.io1\"}").statusCode()).isEqualTo(401);
        assertThat((List<String>) json(as(ADMIN).get("/api/admin/users"), "$[*].login")).containsExactlyInAnyOrder(OFFICER, DSP, ADMIN, DG);
        assertThat(as(ADMIN).get("/api/cases").statusCode()).as("no case content for the administrator").isEqualTo(403);
        assertThat((List<String>) json(as(OFFICER).get("/api/registration/options"), "$.officers[*].label")).allMatch(x -> x.startsWith("Arjun") || x.startsWith("Lakshmi"));
    }

    @Test
    @Order(4)
    void theDirectorSeesThatAnArchivedOfficerMustBeReplaced() throws Exception {
        String elsewhere = jdbc.queryForObject("select c.case_id::text from casework.cases c join org.units n on n.unit_id=c.primary_unit_id join casework.case_assignments a on a.case_id=c.case_id and a.status='active' and a.effective_to is null where n.unit_name<>'Demo Range A' and c.status not in ('closed','disposed') order by c.case_no limit 1", String.class);
        HttpResponse<String> page = as(DG).get("/api/cases/" + elsewhere);
        assertThat((Boolean) json(page, "$.workflow.officer.inactive")).isTrue();
        assertThat((String) json(page, "$.workflow.officer.name")).isNotBlank();
        assertThat((String) json(page, "$.workflow.next.action")).isEqualTo("reassign");
        assertThat((List<?>) json(page, "$.workflow.assign.officers")).isEmpty();
    }

    // ---------- Cases and dates ----------

    @Test
    @Order(5)
    void theThirteenCasesMoveUnderTheNameOfTheSystemOnly() throws Exception {
        String evidence = "select string_agg(evidence_no||coalesce(current_custodian_id::text,'-')||custody_status,',' order by evidence_no) from docs.evidence_items where case_id=?::uuid", kept = jdbc.queryForObject(evidence, String.class, caseId("DEMO-014"));
        long before = audits();
        assertThat(demo("move-cases")).as(output).isZero();
        for (String caseNo : DATES.keySet()) {
            assertThat(officer(caseNo).get("login")).as(caseNo).isEqualTo(OFFICER);
            assertThat(due(caseNo)).as(caseNo).isEqualTo(TODAY.plusDays(DATES.get(caseNo)));
        }
        for (String caseNo : NOT_LISTED) assertThat(due(caseNo)).as(caseNo).isEqualTo(TODAY.plusDays(60));
        assertThat((List<?>) json(as(OFFICER).get("/api/cases"), "$")).hasSize(13);
        assertThat(audits()).isGreaterThan(before + 13);
        for (String person : List.of(DSP, DG, OFFICER, ADMIN)) assertThat(recordedAs(person)).as(person).isZero();
        assertThat(jdbc.queryForList("select reason from audit.events where actor_user_id=?", String.class, userId("system.demo-setup"))).hasSizeGreaterThan(26).allMatch(r -> r.contains("Approved by: project owner"));
        assertThat(jdbc.queryForList("select reason from workflow.events where actor_id=?", String.class, userId("system.demo-setup"))).hasSizeGreaterThan(22).allMatch(r -> r.contains("Approved by: project owner"));
        assertThat(count("select count(*) from audit.events where case_id=?::uuid and actor_user_id=? and action in ('officer_reassigned','officer_confirmed')", caseId("ACB/2026/00105"), userId("system.demo-setup"))).as("the Discreet Enquiry").isEqualTo(1);
        for (String entry : (List<String>) json(as(DG).get("/api/audit?action=officer_reassigned"), "$[*].reason")) assertThat(entry).as("shown on the audit page").contains("Approved by: project owner");
        assertThat((List<String>) json(as(DG).get("/api/audit?action=officer_reassigned"), "$[*].actor")).hasSizeGreaterThan(1).containsOnly("System (demo setup)");
        assertThat(jdbc.queryForObject(evidence, String.class, caseId("DEMO-014"))).isEqualTo(kept);
        assertThat(jdbc.queryForList("select c.case_no from workflow.tasks t join casework.cases c using(case_id) where t.created_by=? order by 1", String.class, userId("system.demo-setup"))).containsExactly("ACB/2026/00108", "DEMO-013", "DEMO-014");
        assertThat(count("select count(*) from docs.evidence_transfers t join docs.evidence_items e using(evidence_id) where e.case_id=?::uuid and t.status='sent' and t.to_user_id=?", caseId("ACB/2026/00108"), userId(OFFICER))).isEqualTo(1);

        assertThat(demo("move-cases")).isZero();
        assertThat(output).contains("DEMO-014: is with Arjun already");
        assertThat(count("select count(*) from workflow.tasks where created_by=?", userId("system.demo-setup"))).isEqualTo(3);
    }

    @Test
    @Order(6)
    void threeCasesAreOverdueThreeAreDueSoonAndTheOthersAreQuiet() throws Exception {
        List<String> open = json(as(DSP).get("/api/workflow"), "$.escalations[*].caseNo");
        assertThat(open).containsExactlyInAnyOrder("DEMO-013", "DEMO-011", "ACB/2026/00103");
        assertThat((List<String>) json(as(DSP).get("/api/workflow"), "$.escalations[*].to")).containsOnly("Lakshmi Prasanna Devi");
        for (var date : DATES.entrySet()) {
            boolean late = date.getValue() < 0, soon = !late && date.getValue() <= 3;
            assertThat(bell(DSP, date.getKey())).as(date.getKey()).isEqualTo(late ? List.of("ESCALATED") : List.of());
            if (!date.getKey().equals("ACB/2026/00105")) assertThat(bell(OFFICER, date.getKey()).contains(late ? "OVERDUE" : "DUE_SOON")).as(date.getKey()).isEqualTo(late || soon);
            HttpResponse<String> page = as(OFFICER).get("/api/cases/" + caseId(date.getKey()));
            assertThat((Boolean) json(page, "$.workflow.officer.overdue")).as(date.getKey()).isEqualTo(late);
            assertThat((List<Boolean>) json(page, "$.workflow.steps[*].overdue")).as(date.getKey()).doesNotContain(true);
        }
    }

    @Test
    @Order(7)
    void theDatesFollowTheDemoDayAndTouchOnlyTheListedCases() throws Exception {
        String others = "select md5(string_agg(a::text,'' order by assignment_id)) from casework.case_assignments a join casework.cases c using(case_id) where c.case_no not in ('" + String.join("','", DATES.keySet()) + "')", same = jdbc.queryForObject(others, String.class);
        LocalDate demoDay = TODAY.plusDays(17);
        assertThat(demo("reset-dates", demoDay.toString())).as(output).isZero();
        DATES.forEach((caseNo, days) -> assertThat(due(caseNo)).as(caseNo).isEqualTo(demoDay.plusDays(days)));
        assertThat(jdbc.queryForObject(others, String.class)).isEqualTo(same);
        assertThat((List<?>) json(as(DSP).get("/api/workflow"), "$.escalations")).isEmpty();
        assertThat(demo("reset-dates", "next week")).isEqualTo(1);
        // The same dates as before alert again.
        assertThat(demo("reset-dates")).isZero();
        assertThat((List<?>) json(as(DSP).get("/api/workflow"), "$.escalations")).hasSize(3);
        assertThat(bell(DSP, "DEMO-011")).containsExactly("ESCALATED");
        assertThat(count("select count(*) from audit.events where action='reset_demo_dates' and actor_user_id=? and reason like '%project owner%'", userId("system.demo-setup"))).isEqualTo(40);
        for (String person : List.of(DSP, DG)) assertThat(recordedAs(person)).as(person).isZero();
    }

    // ---------- Closure ----------

    @Test
    @Order(8)
    void closureCanBePractisedAgainAndAgain() throws Exception {
        String id = caseId("DEMO-013");
        String start = state();
        assertThat(recordedAs(OFFICER)).isZero();
        for (String outcome : List.of("no_action", "no_action")) {
            assertThat(askForClosure().body()).as("a task is still open").contains("closure_not_ready");
            String task = json(as(OFFICER).get("/api/cases/" + id), "$.work.tasks[0].id");
            assertThat(as(OFFICER).send("PATCH", "/api/tasks/" + task, "{\"status\":\"completed\"}").statusCode()).isEqualTo(204);
            assertThat(post(OFFICER, "/cases/" + id + "/notes", "on", TODAY.toString(), "text", "Fictional practice note").statusCode()).isEqualTo(204);
            assertThat(askForClosure().statusCode()).isEqualTo(204);
            assertThat(bell(DG, "DEMO-013")).containsExactly("CLOSURE_REQUESTED");
            String request = json(as(DG).get("/api/cases/" + id), "$.closure.requestId");
            for (String refused : List.of(OFFICER, DSP)) assertThat(post(refused, "/cases/" + id + "/closure/decision", "requestId", request, "decision", "approve").statusCode()).as(refused).isEqualTo(403);
            assertThat(post(DG, "/cases/" + id + "/closure/decision", "requestId", request, "decision", "approve", "comments", "Agreed").statusCode()).isEqualTo(204);
            assertThat(jdbc.queryForObject("select status from casework.cases where case_id=?::uuid", String.class, id)).isEqualTo("closed");

            long before = audits();
            int history = count("select count(*) from workflow.events where case_id=?::uuid", id);
            assertThat(demo("restart", "DEMO-013")).as(output).isZero();
            assertThat(state()).isEqualTo(start);
            assertThat(audits()).isGreaterThan(before);
            assertThat(count("select count(*) from workflow.events where case_id=?::uuid", id)).isGreaterThan(history);
            assertThat(count("select count(*) from audit.events where case_id=?::uuid and action='approve_closure' and actor_user_id=?", id, userId(DG))).as("the real decision keeps its name").isPositive();
            assertThat(bell(DSP, "DEMO-013")).containsExactly("ESCALATED");
        }
        assertThat(count("select count(*) from workflow.closure_requests where case_id=?::uuid and set_aside_at is not null", id)).isEqualTo(2);
        assertThat(count("select count(*) from audit.events where action='restart_demo_case' and actor_user_id=? and reason like '%project owner%'", userId("system.demo-setup"))).isEqualTo(2);
    }

    /** Evidence, an extra task and a request that nobody decided. */
    @Test
    @Order(9)
    void anUnfinishedPracticeIsPutBackToo() throws Exception {
        String id = caseId("DEMO-013"), start = state(), type = jdbc.queryForObject("select code from ref.lookup_values where lookup_type='evidence_type' and is_active order by sort_order limit 1", String.class);
        assertThat(as(OFFICER).upload("/api/cases/" + id + "/evidence", Map.of("type", type, "description", "Fictional file", "collectedOn", TODAY.toString(), "collectedPlace", "Sample office", "collectedBy", userId(OFFICER).toString(), "location", "Safe 1"), "photo.png", HttpRequest.BodyPublishers.ofByteArray(REPORT)).statusCode()).isEqualTo(200);
        assertThat(post(OFFICER, "/cases/" + id + "/evidence/finished", "note", "Collected").statusCode()).isEqualTo(204);
        for (Object task : (List<?>) json(as(OFFICER).get("/api/cases/" + id), "$.work.tasks[*].id")) assertThat(as(OFFICER).send("PATCH", "/api/tasks/" + task, "{\"status\":\"completed\"}").statusCode()).isEqualTo(204);
        List<String> drafts = new ArrayList<>();
        for (String title : List.of("Practice report", "Second practice report")) drafts.add(JsonPath.read(post(OFFICER, "/cases/" + id + "/drafts", "type", "enquiry_report", "title", title).body(), "$.id"));
        assertThat(as(OFFICER).send("PUT", "/api/drafts/" + drafts.getFirst(), "{\"revision\":1,\"content\":[{\"id\":\"p1\",\"type\":\"paragraph\",\"runs\":[{\"t\":\"Finished.\"}]}]}").statusCode()).isEqualTo(200);
        assertThat(as(OFFICER).send("PUT", "/api/drafts/" + drafts.getFirst() + "/signatory", "{\"user\":\"" + userId(OFFICER) + "\"}").statusCode()).isEqualTo(204);
        assertThat(post(OFFICER, "/drafts/" + drafts.getFirst() + "/send", "revision", 2).statusCode()).isEqualTo(204);
        assertThat(post(DSP, "/drafts/" + drafts.getFirst() + "/decision", "revision", 2, "decision", "approve").statusCode()).isEqualTo(204);
        assertThat(askForClosure().statusCode()).isEqualTo(204);
        int evidence = count("select count(*) from docs.evidence_items");
        assertThat(demo("restart", "DEMO-013")).as(output).isZero();
        assertThat(state()).isEqualTo(start);
        assertThat(count("select count(*) from docs.evidence_items")).as("nothing is deleted").isEqualTo(evidence);
        for (String draft : drafts) assertThat(as(OFFICER).get("/api/drafts/" + draft).statusCode()).as("practice documents are put away").isEqualTo(404);
        assertThat(count("select count(*) from docs.drafts where case_id=?::uuid and set_aside_at is not null", id)).isEqualTo(2);
        for (String other : List.of("DEMO-014", "ACB/2026/00101", "", "demo-013")) {
            long before = audits();
            assertThat(demo("restart", other)).as(other).isEqualTo(1);
            assertThat(demo(false, List.of(), "restart", "DEMO-013")).isEqualTo(1);
            assertThat(audits()).isEqualTo(before);
        }
    }

    /** What the officer sees on the page of DEMO-013, without the history. */
    private String state() throws Exception {
        HttpResponse<String> page = as(OFFICER).get("/api/cases/" + caseId("DEMO-013"));
        assertThat(page.statusCode()).isEqualTo(200);
        StringBuilder result = new StringBuilder();
        for (String part : List.of("$.stage", "$.status", "$.workflow.stage", "$.workflow.steps", "$.workflow.officer.name", "$.workflow.officer.dueOn", "$.workflow.next", "$.closure", "$.work.tasks", "$.work.notes", "$.evidence.items", "$.documents", "$.deadlines.escalations[*].dueOn")) result.append(part).append('=').append((Object) JsonPath.read(page.body(), part)).append('\n');
        return result.toString();
    }

    // ---------- A second Inspector ----------

    @Test
    @Order(10)
    void aSecondInspectorSeesACaseOnlyAfterLakshmiGivesItToThem() throws Exception {
        Browser meera = as(ADMIN);
        HttpResponse<String> made = meera.post("/api/admin/users", mapper.writeValueAsString(map("name", "Kavya Fictional", "username", "kavya.fictional", "rank", "INSPECTOR",
                "unitId", jdbc.queryForObject("select unit_id::text from org.units where unit_name='Demo Range A'", String.class), "supervisorId", userId(DSP).toString())));
        String temporary = json(made, "$.password"), id = caseId("ACB/2026/00104");
        Browser kavya = new Browser();
        assertThat(kavya.login("kavya.fictional", temporary).statusCode()).isEqualTo(200);
        assertThat(kavya.post("/api/auth/password", "{\"current\":\"" + temporary + "\",\"password\":\"" + PASSWORD + "\"}").statusCode()).isEqualTo(204);
        assertThat((List<?>) json(kavya.get("/api/cases"), "$")).isEmpty();
        for (String caseNo : DATES.keySet()) assertThat(kavya.get("/api/cases/" + caseId(caseNo)).statusCode()).as(caseNo).isEqualTo(404);
        String from = json(as(DSP).get("/api/cases/" + id), "$.workflow.assign.from");
        assertThat(post(DSP, "/cases/" + id + "/assignment", "from", from, "officerId", userId("kavya.fictional").toString(), "dueOn", TODAY.plusDays(20).toString(), "instructions", "Fictional", "reason", "Workload", "handover", "All papers").statusCode()).isEqualTo(200);
        assertThat((List<String>) json(kavya.get("/api/cases"), "$[*].id")).containsExactly("ACB/2026/00104");
        assertThat(kavya.get("/api/cases/" + id).statusCode()).isEqualTo(200);
        assertThat(as(OFFICER).get("/api/cases/" + id).statusCode()).isEqualTo(404);
        assertThat(count("select count(*) from audit.events where case_id=?::uuid and action='officer_reassigned' and actor_user_id=?", id, userId(DSP))).as("a real action keeps the real name").isEqualTo(1);
        // Running the setup again leaves people alone who came later.
        assertThat(demo("archive-others")).isZero();
        assertThat(output).startsWith("0 users");
    }

    // ---------- The old sample cases ----------

    private static final String OLD = "c.case_no between 'ACB/2026/00001' and 'ACB/2026/00100'", OPEN = "lower(c.status) not in ('closed','disposed','judgement')";

    /** All cases outside the old ones, with everything the clean-up could touch. */
    private String fingerprint(String where) {
        return jdbc.queryForObject("select md5(string_agg(x, '|' order by x)) from (select c::text || coalesce((select string_agg(a::text, ',' order by a.assignment_id) from casework.case_assignments a where a.case_id=c.case_id), '')"
                + " || coalesce((select string_agg(g::text, ',' order by g.case_stage_id) from workflow.case_stages g where g.case_id=c.case_id), '') || coalesce((select r::text from casework.case_registrations r where r.case_id=c.case_id), '') x from casework.cases c where " + where + ") y", String.class);
    }

    private List<String> oldState() {
        return jdbc.queryForList("select c.case_no || c.status || c.current_stage_id || coalesce(c.closed_at::text, '-') || coalesce((select g.due_at::text || g.owner_user_id || g.started_at from workflow.case_stages g where g.case_id=c.case_id and g.status='in_progress'), '-')"
                + " || (select a.assignment_id from casework.case_assignments a where a.case_id=c.case_id and a.status='active' and a.effective_to is null) from casework.cases c where " + OLD + " order by 1", String.class);
    }

    @Test
    @Order(11)
    void theOldSampleCasesAreCleanedUpAndPutBack() throws Exception {
        String others = "not (" + OLD + ")", untouched = fingerprint(others);
        List<String> start = oldState();
        int pending = count("select count(*) from casework.cases c where " + OLD + " and " + OPEN), decided = count("select count(*) from workflow.closure_requests");
        List<Integer> asPeople = List.of(recordedAs(DG), recordedAs(DSP), recordedAs(OFFICER));
        assertThat(demo(false, List.of(), "clean-up")).as("only in demo mode").isEqualTo(1);
        assertThat(oldState()).isEqualTo(start);

        assertThat(demo("clean-up")).as(output).isZero();
        assertThat(fingerprint(others)).as("no other case changes").isEqualTo(untouched);
        assertThat(pending).isEqualTo(90);
        assertThat(count("select count(*) from casework.cases c where " + OLD + " and " + OPEN)).isEqualTo(35);
        assertThat(count("select count(*) from casework.cases c join workflow.case_stages g on g.case_id=c.case_id and g.status='in_progress' where " + OLD + " and " + OPEN + " and g.due_at < now() - interval '1 day'")).isEqualTo(6);
        assertThat(count("select count(*) from casework.cases c left join casework.case_registrations r using (case_id) where " + OLD + " and (r.district is null or c.department_id is null)")).isZero();
        assertThat(count("select max(n) - min(n) from (select count(*) n from casework.cases c join casework.case_registrations r using (case_id) where " + OLD + " group by r.district) x")).as("uneven").isGreaterThan(8);
        assertThat(count("select count(*) from casework.cases c join workflow.case_stages g using (case_id) where " + OLD + " and " + OPEN + " = false and (c.closed_at < c.registered_at or c.closed_at > now() or g.completed_at < g.started_at)")).isZero();
        assertThat(count("select count(distinct date_trunc('month', closed_at)) from casework.cases c where " + OLD)).isGreaterThan(2);
        assertThat(jdbc.queryForList("select distinct t.code || ' ' || e.to_status from workflow.events e join casework.cases c using (case_id) join ref.case_types t using (case_type_id) where e.event_type='demo_closed'", String.class))
                .contains("TRAP judgement", "TRAP no_action", "SURPRISE_CHECK register_case", "DISCREET_ENQUIRY no_action").doesNotContain("TRAP register_case", "DISCREET_ENQUIRY judgement", "SURPRISE_CHECK judgement");

        assertThat(List.of(recordedAs(DG), recordedAs(DSP), recordedAs(OFFICER))).as("nothing in the name of a demo user").isEqualTo(asPeople);
        assertThat(count("select count(*) from workflow.closure_requests")).isEqualTo(decided);
        assertThat(count("select count(*) from audit.events where action in ('demo_close','demo_assign','demo_fill') and (actor_user_id<>? or occurred_at < now() - interval '5 minutes' or reason not like 'Demo setup:%')", userId("system.demo-setup"))).isZero();
        assertThat(count("select count(*) from audit.events where action='demo_close'")).isEqualTo(55);
        assertThat(count("select count(*) from workflow.events where event_type in ('demo_closed','demo_assigned') and occurred_at < now() - interval '5 minutes'")).isZero();
        assertThat(count("select count(*) from workflow.events e join casework.cases c using (case_id) where " + OLD + " and e.event_type in ('case_registered','stage_changed','closure_requested')")).as("no workflow rule can start").isZero();

        for (String login : List.of("sravani.meda", "naveen.dasari", "haritha.bolla", "kiran.palepu", "prakash.yerra")) for (String password : List.of(PASSWORD, "", login)) assertThat(new Browser().login(login, password).statusCode()).as(login).isEqualTo(401);
        String shut = caseId("ACB/2026/00099"), open = caseId("ACB/2026/00007");
        HttpResponse<String> page = as(DG).get("/api/cases/" + shut);
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat((List<String>) json(page, "$.workflow.history[*].actor")).containsOnly("System (demo setup)");
        assertThat((String) json(as(DG).get("/api/cases/" + open), "$.workflow.officer.name")).isEqualTo("Sravani Meda");
        assertThat(demo("clean-up")).as("only once").isEqualTo(1);

        // Somebody works on one of them. Undo must not throw that away.
        assertThat(jdbc.update("insert into workflow.events(case_id, event_type) values (?::uuid, 'instructions_sent')", open)).isEqualTo(1);
        long audits = audits();
        assertThat(demo("undo-clean-up")).as(output).isZero();
        assertThat(output).contains("ACB/2026/00007: left as it is");
        List<String> back = oldState();
        assertThat(back.stream().filter(x -> !x.contains("/00007"))).containsExactlyElementsOf(start.stream().filter(x -> !x.contains("/00007")).toList());
        assertThat(fingerprint(others)).isEqualTo(untouched);
        assertThat(audits()).as("undo is recorded too").isGreaterThan(audits + 80);
        assertThat(count("select count(*) from iam.users where login_name='haritha.bolla' and is_active")).isZero();
        assertThat(count("select count(*) from iam.users where login_name='sravani.meda' and is_active")).as("still has a case").isEqualTo(1);
    }

    // ---------- Sample chargesheets and enquiry reports ----------

    @Test
    @Order(12)
    void theSampleDocumentsFitTheirCasesAndCanBeWithdrawn() throws Exception {
        assertThat(demo(false, List.of(), "add-documents")).as("only in demo mode").isEqualTo(1);
        String cases = "select string_agg(concat_ws(' ', case_no, status, current_stage_id, registered_at, updated_at), ';' order by case_no) from casework.cases", before = jdbc.queryForObject(cases, String.class);
        assertThat(demo("add-documents")).as(output).isZero();
        String here = " from docs.documents d join docs.document_versions v on v.document_version_id=d.current_version_id join casework.cases c using(case_id) where v.storage_key like 'demo/sample/%' and d.status='active'";
        assertThat(jdbc.queryForList("select d.document_type||' '||count(*)||' '||count(*) filter (where v.metadata->>'language'='te')" + here + " group by d.document_type order by 1", String.class)).containsExactly("chargesheet 6 2", "enquiry_report 6 2");
        for (Map<String, Object> d : jdbc.queryForList("select c.case_no, d.title, (coalesce(c.registered_at, c.opened_at) at time zone 'Asia/Kolkata')::date::text as day, (select string_agg(t.text_content, E'\n' order by t.chunk_no) from docs.text_chunks t where t.document_version_id=v.document_version_id) text" + here)) {
            String text = (String) d.get("text");
            assertThat(text).as((String) d.get("case_no")).contains((String) d.get("case_no")).containsAnyOf("FICTIONAL SAMPLE", "కల్పిత నమూనా").doesNotContain("{", "---");
            LocalDate registered = LocalDate.parse((String) d.get("day"));
            if (text.contains("Registered on")) assertThat(text).contains("Registered on: " + registered.format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)));
            assertThat((String) d.get("title")).endsWith("(fictional sample)");
        }
        assertThat(jdbc.queryForObject(cases, String.class)).as("nothing else of a case changes").isEqualTo(before);
        assertThat(demo("add-documents")).isZero();
        assertThat(count("select count(*)" + here)).as("safe to run again").isEqualTo(12);
        assertThat(demo("remove-documents")).as(output).isZero();
        assertThat(count("select count(*)" + here)).isZero();
        assertThat(demo("add-documents")).isZero();
        assertThat(count("select count(*)" + here)).as("they come back").isEqualTo(12);
        assertThat(count("select count(*) from docs.document_versions where storage_key like 'demo/sample/%'")).as("not twice").isEqualTo(12);
        assertThat(count("select count(*) from audit.events where action='demo_add_document'")).isEqualTo(24);
    }
}
