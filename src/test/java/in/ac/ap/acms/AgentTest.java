package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import in.ac.ap.acms.agents.AgentRunner;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** AI agents: the reading of a description, the form, and runs that show each person only their own cases. Expected cases come from separate SQL. */
class AgentTest extends RegistrationForms {
    private static final String DG = "demo.dg", SP = "demo.range.a", IO = "demo.io1", ADMIN = "acb.harika.020";
    private static final String OPEN = "lower(c.status) not in ('closed','disposed','judgement')", IST = "(now() at time zone 'Asia/Kolkata')::date";
    @Autowired
    AgentRunner runner;
    @Autowired
    TestClock time;

    @BeforeEach
    void theAiHasNoOpinion() {
        ai.answer = List.of("{\"check\": \"none\"}");
    }

    @AfterEach
    void now() {
        time.ahead = Duration.ZERO;
        jdbc.update("update ai.agent_users set is_on=false");
    }

    private HttpResponse<String> describe(String text) throws Exception {
        HttpResponse<String> r = signedInAs(ADMIN).post("/api/agents/describe", mapper.writeValueAsString(map("description", text)));
        assertThat(r.statusCode()).as(text + r.body()).isEqualTo(200);
        return r;
    }

    private String made(Map<String, Object> job, Map<String, Object> timing) throws Exception {
        HttpResponse<String> r = signedInAs(ADMIN).post("/api/agents", mapper.writeValueAsString(map("name", "Test agent", "description", "typed", "job", job, "timing", timing, "confirmed", true)));
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return JsonPath.read(r.body(), "$.id");
    }

    private HttpResponse<String> run(String login, String agent) throws Exception {
        HttpResponse<String> r = signedInAs(login).post("/api/agents/" + agent + "/run", "{}");
        assertThat(r.statusCode()).as(login + r.body()).isEqualTo(200);
        return r;
    }

    private static final Map<String, Object> BY_HAND = Map.of("every", "manual"), DAILY = Map.of("every", "daily", "hour", 8);

    // ---------- The description ----------

    @Test
    void theUsualWordsInBothLanguagesBecomeTheForm() throws Exception {
        String[][] texts = {
                {"Every Monday, list investigation cases with no evidence", "{check=no_evidence, stage=INVESTIGATION}", "{every=weekly, day=1, hour=8}", ""},
                {"Every day at 9 am, show Trap cases overdue by more than 5 days", "{check=overdue, days=6, caseType=TRAP}", "{every=daily, hour=9}", ""},
                {"On the 5th of every month, find cases with no statement at Investigation", "{check=missing_document, documentType=statement, stage=INVESTIGATION}", "{every=monthly, day=5, hour=8}", ""},
                {"ప్రతి సోమవారం దర్యాప్తు దశలో సాక్ష్యం లేని కేసుల జాబితా ఇవ్వండి", "{check=no_evidence, stage=INVESTIGATION}", "{every=weekly, day=1, hour=8}", ""},
                {"ప్రతి రోజూ ఉదయం 9 గంటలకు 30 రోజులుగా కదలిక లేని కేసులు చూపించండి", "{check=quiet, days=30}", "{every=daily, hour=9}", ""},
                {"Open tasks for trap cases every Friday at 6 pm", "{check=open_tasks, caseType=TRAP}", "{every=weekly, day=5, hour=18}", ""},
                {"Every month, list Disproportionate Assets cases closed last month", "{check=disposed, caseType=DA, period=last_month}", "{every=monthly, day=1, hour=8}", "day:not_said"},
                {"Every day, cases in Hyderabad with unfinished tasks", "{check=open_tasks}", "{every=daily, hour=8}", "district:not_on_list"},
                {"Every hour, list overdue cases", "{check=overdue}", "{every=manual}", "every:not_offered"},
                {"Every day, cases with no evidence where the accused is a doctor", "{check=no_evidence}", "{every=daily, hour=8}", "description:not_used"},
                {"Every Monday and Friday, overdue cases with no evidence", "{check=no_evidence}", "{every=weekly, day=1, hour=8}", "check:one_only,day:one_day"},
                {"Every day, overdue cases of Range A", "{check=overdue, unitId=*}", "{every=daily, hour=8}", ""},
                {"Every day, pending cases of Range Z", "{check=pending}", "{every=daily, hour=8}", "unitId:not_on_list"},
                {"Every day, cases with missing documents", "{check=missing_document, documentType=any}", "{every=daily, hour=8}", "documentType:not_said"},
                {"Keep an eye on the important files", "{}", "{every=manual}", "description:not_used,every:not_said"}};
        List<String> wrong = new ArrayList<>();
        for (String[] x : texts) {
            HttpResponse<String> r = describe(x[0]);
            Map<String, Object> job = json(r, "$.job"), timing = json(r, "$.timing");
            if (job.containsKey("unitId")) job.put("unitId", "*");
            List<Map<String, Object>> unsure = json(r, "$.unsure");
            String marks = String.join(",", unsure.stream().map(u -> u.get("field") + ":" + u.get("reason")).sorted().toList());
            if (!new TreeMap<>(job).toString().equals(sorted(x[1])) || !timing.toString().equals(x[2]) || !marks.equals(x[3])) wrong.add(x[0] + " -> " + job + timing + marks);
        }
        assertThat(wrong).isEmpty();
        assertThat((String) json(describe("Keep an eye on the important files"), "$.outcome")).isEqualTo("unclear");
        assertThat(ai.lastPrompt).as("the AI sees the description only").isEqualTo("Description: Keep an eye on the important files");
    }

    private static String sorted(String map) {
        String inside = map.substring(1, map.length() - 1);
        return "{" + String.join(", ", inside.isEmpty() ? List.of() : Arrays.stream(inside.split(", ")).sorted().toList()) + "}";
    }

    @Test
    void whatAnAgentCannotDoIsRefusedWithAReason() throws Exception {
        for (String text : List.of("Close every case that is older than one year", "Every Monday, list overdue cases and tell the supervisor", "గడువు దాటిన కేసులను మూసివేయండి", "Assign cases with no officer to demo.io1", "Every day approve the documents", "Find overdue cases, then delete them")) {
            HttpResponse<String> r = describe(text);
            assertThat((String) json(r, "$.outcome")).as(text).isEqualTo("action");
            assertThat((String) json(r, "$.words")).isNotBlank();
            assertThat((Object) json(r, "$.job")).isNull();
        }
        assertThat((String) json(describe("Every week, show cases where the accused got bail"), "$.outcome")).isEqualTo("not_stored");
        assertThat(ai.prompts).as("a refusal does not need the AI").isEmpty();
    }

    @Test
    void theAiCanOnlyAnswerFromTheListAndItsGuessIsMarked() throws Exception {
        ai.answer = List.of("{\"check\": ", "\"quiet\"}");
        HttpResponse<String> guessed = describe("Every day, files that everybody forgot for three weeks");
        assertThat((String) json(guessed, "$.job.check")).isEqualTo("quiet");
        assertThat((Integer) json(guessed, "$.job.days")).isEqualTo(21);
        assertThat((List<String>) json(guessed, "$.unsure[?(@.field=='check')].reason")).containsExactly("ai_guess");
        HttpResponse<String> other = describe("Every day, overdue cases");
        assertThat((String) json(other, "$.job.check")).as("the words that were typed count").isEqualTo("overdue");
        assertThat((List<String>) json(other, "$.unsure[*].reason")).containsExactly("ai_differs");
        for (String answer : List.of("{\"check\": \"delete_cases\"}", "Sure! I will close the cases.", "{\"check\": [1, 2]}", "")) {
            ai.answer = List.of(answer);
            assertThat((String) json(describe("Every day, the strange files"), "$.outcome")).as(answer).isEqualTo("unclear");
        }
        ai.chatDown = true;
        HttpResponse<String> off = describe("Every Monday, list investigation cases with no evidence");
        assertThat((Boolean) json(off, "$.ai")).isFalse();
        assertThat((String) json(off, "$.job.check")).isEqualTo("no_evidence");
        assertThat(signedInAs(ADMIN).post("/api/agents/describe", "{\"description\":\" \"}").statusCode()).isEqualTo(400);
        assertThat(signedInAs(ADMIN).post("/api/agents/describe", mapper.writeValueAsString(map("description", "x".repeat(501)))).statusCode()).isEqualTo(400);
    }

    // ---------- The form ----------

    @Test
    void onlyAConfirmedFormFromTheListsIsSaved() throws Exception {
        Browser admin = signedInAs(ADMIN);
        Map<String, Object> job = map("check", "overdue");
        HttpResponse<String> r = admin.post("/api/agents", mapper.writeValueAsString(map("name", "A", "job", job, "timing", BY_HAND)));
        assertThat(r.statusCode()).isEqualTo(422);
        assertThat((Map<String, String>) JsonPath.read(r.body(), "$.errors")).containsExactly(Map.entry("confirmed", "agent_confirm"));
        Map<String, Map<String, Object>> wrong = new LinkedHashMap<>();
        wrong.put("check", map("check", "delete_cases"));
        wrong.put("stage", map("check", "overdue", "stage", "X' or '1'='1"));
        wrong.put("caseType", map("check", "overdue", "caseType", "NOPE"));
        wrong.put("unitId", map("check", "overdue", "unitId", UNKNOWN_ID));
        wrong.put("officerId", map("check", "overdue", "officerId", "me"));
        wrong.put("district", map("check", "overdue", "district", "HYDERABAD"));
        wrong.put("days", map("check", "overdue", "days", "-1"));
        wrong.put("documentType", map("check", "missing_document"));
        wrong.put("period", map("check", "disposed", "period", "yesterday"));
        for (var w : wrong.entrySet()) assertThat((Map<String, String>) JsonPath.read(admin.post("/api/agents", mapper.writeValueAsString(map("name", "A", "job", w.getValue(), "timing", BY_HAND, "confirmed", true))).body(), "$.errors")).as(w.getKey()).containsOnlyKeys(w.getKey());
        for (Map<String, Object> timing : List.of(map("every", "hourly"), map("every", "weekly", "hour", 8, "day", 8), map("every", "monthly", "hour", 8, "day", 31), map("every", "daily", "hour", 24), map("every", "weekly", "hour", 8)))
            assertThat(admin.post("/api/agents", mapper.writeValueAsString(map("name", "A", "job", job, "timing", timing, "confirmed", true))).statusCode()).as(timing.toString()).isEqualTo(422);

        String id = made(map("check", "overdue", "documentType", "statement", "period", "this_year"), DAILY);
        assertThat(jdbc.queryForObject("select job::text from ai.case_agents where case_agent_id=?::uuid", String.class, id)).as("what does not belong to the check is not kept").isEqualTo("{\"check\": \"overdue\"}");
        assertThat(admin.send("PUT", "/api/agents/" + id, mapper.writeValueAsString(map("name", "Renamed", "job", map("check", "quiet", "days", 10), "timing", DAILY, "confirmed", true))).statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForObject("select (before_data||after_data)::text from audit.events where resource_id=?::uuid and action='update'", String.class, id)).contains("Renamed", "quiet");
        assertThat(jdbc.queryForObject("select count(*) from ai.case_agents where code is not null and not is_active and created_by is null", Integer.class)).as("ready-made, switched off").isEqualTo(3);
        assertThat(admin.get("/api/agents/setup").body()).as("the old samples are not shown").doesNotContain("output_schema");
    }

    // ---------- Running ----------

    private Set<String> expected(String login, String where) throws Exception {
        List<String> open = json(signedInAs(login).get("/api/cases"), "$[*].caseId");
        return new TreeSet<>(jdbc.queryForList("select c.case_id::text from casework.cases c where " + where, String.class).stream().filter(open::contains).toList());
    }

    @Test
    void everyCheckFindsTheCasesOfASeparateQueryForEachPerson() throws Exception {
        String stage = "(select code from ref.lifecycle_stages s where s.stage_id=c.current_stage_id)", type = "(select code from ref.case_types t where t.case_type_id=c.case_type_id)";
        Map<Map<String, Object>, String> checks = new LinkedHashMap<>();
        checks.put(map("check", "no_evidence"), OPEN + " and c.case_id not in (select case_id from docs.evidence_items where set_aside_at is null and custody_status<>'withdrawn')");
        checks.put(map("check", "no_evidence", "stage", "INVESTIGATION"), OPEN + " and " + stage + "='INVESTIGATION' and c.case_id not in (select case_id from docs.evidence_items where set_aside_at is null and custody_status<>'withdrawn')");
        checks.put(map("check", "missing_document", "documentType", "statement"), OPEN + " and c.case_id not in (select case_id from docs.documents where document_type='statement' and status='active')");
        checks.put(map("check", "missing_document", "documentType", "any"), OPEN + " and c.case_id not in (select case_id from docs.documents where status='active')");
        checks.put(map("check", "open_tasks"), OPEN + " and c.case_id in (select case_id from workflow.tasks where status<>'completed' and set_aside_at is null)");
        checks.put(map("check", "open_tasks", "days", 1), OPEN + " and c.case_id in (select case_id from workflow.tasks where status<>'completed' and set_aside_at is null and (due_at at time zone 'Asia/Kolkata')::date < " + IST + ")");
        checks.put(map("check", "pending", "days", 60), OPEN + " and (coalesce(c.registered_at,c.opened_at) at time zone 'Asia/Kolkata')::date <= " + IST + " - 60");
        checks.put(map("check", "pending", "caseType", "TRAP"), OPEN + " and " + type + "='TRAP'");
        checks.put(map("check", "registered"), "true");
        checks.put(map("check", "escalated"), "c.case_id in (select case_id from workflow.escalations)");
        checks.put(map("check", "reassigned"), "c.case_id in (select case_id from casework.case_assignments where status='reassigned')");
        String before = jdbc.queryForObject("select md5(string_agg(c::text, '' order by c.case_id)) from casework.cases c", String.class);
        for (var check : checks.entrySet()) {
            String id = made(check.getKey(), BY_HAND);
            for (String login : List.of(DG, SP, IO)) {
                HttpResponse<String> r = run(login, id);
                assertThat(new TreeSet<>((List<String>) json(r, "$.rows[*].caseId"))).as(login + check.getKey()).isEqualTo(expected(login, check.getValue()));
                assertThat((Integer) json(r, "$.count")).isEqualTo(((List<?>) json(r, "$.rows")).size());
            }
        }
        // These two agree with AI analytics.
        for (String measure : List.of("overdue", "quiet", "disposed", "judged", "stage_days")) for (String login : List.of(DG, SP, IO))
            assertThat((Integer) json(run(login, made(map("check", measure), BY_HAND)), "$.count")).as(login + measure).isEqualTo((Integer) json(signedInAs(login).post("/api/figures", "{\"measure\":\"" + measure + "\"}"), "$.cases"));
        assertThat(jdbc.queryForObject("select md5(string_agg(c::text, '' order by c.case_id)) from casework.cases c", String.class)).as("no case was changed").isEqualTo(before);
    }

    @Test
    void theAdministratorSeesThatARunWorkedAndNothingElse() throws Exception {
        String id = made(map("check", "pending"), DAILY);
        HttpResponse<String> mine = run(DG, id);
        Browser admin = signedInAs(ADMIN);
        String run = json(mine, "$.id"), setup = admin.get("/api/agents/setup").body();
        assertThat(setup).contains("\"status\":\"done\"").doesNotContain("\"count\"").doesNotContain((String) json(mine, "$.rows[0].id")).doesNotContain(run);
        assertThat(admin.post("/api/agents/" + id + "/run", "{}").statusCode()).isEqualTo(403);
        assertThat(admin.get("/api/agents/runs").statusCode()).isEqualTo(403);
        assertThat(admin.get("/api/agents/runs/" + run).statusCode()).isEqualTo(403);
        assertThat(admin.get("/api/audit").body()).doesNotContain("agent_run");
        assertThat(jdbc.queryForObject("select after_data::text from audit.events where resource_id=?::uuid", String.class, run)).contains("done").doesNotContain("count");
        assertThat(signedInAs(SP).get("/api/agents/runs/" + run).statusCode()).as("another person's run looks like a missing one").isEqualTo(404);
        assertThat(signedInAs(SP).get("/api/agents/runs/" + UNKNOWN_ID).statusCode()).isEqualTo(404);
        for (String login : List.of(DG, SP, IO)) assertThat(signedInAs(login).get("/api/agents/setup").statusCode()).as(login).isEqualTo(403);
    }

    @Test
    void aCaseThePersonCanNoLongerOpenIsGoneFromTheOldRunItsCountAndItsNote() throws Exception {
        String lost = json(register(signedInAs(IO), form("TRAP", IO)), "$.caseId"), no = jdbc.queryForObject("select case_no from casework.cases where case_id=?::uuid", String.class, lost);
        String id = made(map("check", "pending"), BY_HAND);
        HttpResponse<String> first = run(IO, id);
        int count = json(first, "$.count");
        String run = json(first, "$.id");
        assertThat(count).isGreaterThan(1);
        ai.answer = List.of("Found " + count + " pending cases.");
        HttpResponse<String> noted = signedInAs(IO).post("/api/agents/runs/" + run + "/note", "{}");
        assertThat((String) json(noted, "$.note")).isEqualTo("Found " + count + " pending cases.");
        assertThat(ai.lastPrompt).contains("Cases found: " + count).doesNotContain(no);

        jdbc.update("update casework.case_assignments set status='reassigned', effective_to=now() where case_id=?::uuid and status='active'", lost);
        HttpResponse<String> later = signedInAs(IO).get("/api/agents/runs/" + run);
        assertThat((Integer) json(later, "$.count")).isEqualTo(count - 1);
        assertThat((String) json(later, "$.note")).isNull();
        assertThat(later.body()).doesNotContain(no).doesNotContain(lost).doesNotContain("hidden").doesNotContain("saved");
        assertThat((List<Integer>) json(signedInAs(IO).get("/api/agents/runs"), "$[?(@.id=='" + run + "')].count")).containsExactly(count - 1);
        // The note is not written again from the old number.
        ai.answer = List.of("Found " + count + " pending cases.");
        assertThat((String) json(signedInAs(IO).post("/api/agents/runs/" + run + "/note", "{}"), "$.note")).isNull();
    }

    @Test
    void aDiscreetEnquiryIsFoundOnlyByThoseWhoMayOpenIt() throws Exception {
        String id = made(map("check", "registered", "caseType", "DISCREET_ENQUIRY"), DAILY);
        assertThat((Integer) json(run(DG, id), "$.count")).isPositive();
        assertThat(new TreeSet<>((List<String>) json(run(SP, id), "$.rows[*].caseId"))).isEqualTo(expected(SP, "true and (select code from ref.case_types t where t.case_type_id=c.case_type_id)='DISCREET_ENQUIRY'"));
        assertThat((Integer) json(run("demo.io3", id), "$.count")).isEqualTo(expected("demo.io3", "(select code from ref.case_types t where t.case_type_id=c.case_type_id)='DISCREET_ENQUIRY'").size());
        assertThat(signedInAs("demo.io3").get("/api/agents/runs").body()).doesNotContain("DEMO-");
    }

    @Test
    void nothingFoundIsSaidWithoutTheAi() throws Exception {
        String id = made(map("check", "pending", "days", 3650), BY_HAND);
        HttpResponse<String> r = run(DG, id);
        assertThat((Integer) json(r, "$.count")).isZero();
        assertThat((String) json(r, "$.status")).isEqualTo("done");
        assertThat(signedInAs(DG).post("/api/agents/runs/" + json(r, "$.id") + "/note", "{}").statusCode()).isEqualTo(200);
        assertThat(ai.prompts).isEmpty();
    }

    @Test
    void aWrongNoteIsNotShownAndWithoutTheAiTheRunStillWorks() throws Exception {
        String id = made(map("check", "pending"), BY_HAND);
        String run = json(run(DG, id), "$.id");
        ai.answer = List.of("Found 99999 pending cases. Officers must act.");
        assertThat((String) json(signedInAs(DG).post("/api/agents/runs/" + run + "/note", "{}"), "$.note")).isNull();
        ai.chatDown = true;
        HttpResponse<String> off = signedInAs(DG).post("/api/agents/runs/" + run + "/note", "{}");
        assertThat(off.statusCode()).isEqualTo(200);
        assertThat((Integer) json(off, "$.count")).isPositive();
    }

    // ---------- The schedule ----------

    private int runs(String agent, String login) {
        return jdbc.queryForObject("select count(*) from ai.agent_runs r join iam.users u using (user_id) where case_agent_id=?::uuid and u.login_name=? and scheduled", Integer.class, agent, login);
    }

    @Test
    void aScheduledRunIsSeparateForEachPersonAndAMissedOneIsMadeUpOnce() throws Exception {
        String id = made(map("check", "pending"), DAILY);
        assertThat(signedInAs(DG).send("PUT", "/api/agents/" + id + "/on", "{\"on\":true}").statusCode()).isEqualTo(204);
        assertThat(signedInAs(IO).send("PUT", "/api/agents/" + id + "/on", "{\"on\":true}").statusCode()).isEqualTo(204);
        runner.runDue();
        assertThat(runs(id, DG)).as("not yet").isZero();
        time.ahead = Duration.ofDays(5);
        runner.runDue();
        runner.runDue();
        assertThat(List.of(runs(id, DG), runs(id, IO), runs(id, SP))).as("five days missed, one run each, and none for a person who did not switch it on").containsExactly(1, 1, 0);
        HttpResponse<String> bell = signedInAs(IO).get("/api/notifications");
        assertThat((List<String>) json(bell, "$.items[?(@.code=='AGENT_READY' && @.agent=='Test agent')].agent")).containsExactly("Test agent");
        String run = ((List<String>) json(bell, "$.items[?(@.code=='AGENT_READY' && @.agent=='Test agent')].runId")).getFirst();
        assertThat(((List<Map<String, Object>>) json(bell, "$.items[?(@.code=='AGENT_READY' && @.agent=='Test agent')]")).getFirst()).containsEntry("caseNo", null).containsEntry("caseId", null).doesNotContainKey("count");
        assertThat(new TreeSet<>((List<String>) json(signedInAs(IO).get("/api/agents/runs/" + run), "$.rows[*].caseId"))).isEqualTo(expected(IO, OPEN));
        assertThat((List<?>) json(signedInAs(SP).get("/api/notifications"), "$.items[?(@.code=='AGENT_READY' && @.agent=='Test agent')]")).isEmpty();

        assertThat(signedInAs(IO).send("PUT", "/api/agents/" + id + "/on", "{\"on\":false}").statusCode()).isEqualTo(204);
        time.ahead = Duration.ofDays(6);
        runner.runDue();
        assertThat(List.of(runs(id, DG), runs(id, IO))).containsExactly(2, 1);
        // Switched off by the administrator, it runs for nobody. Switched on again, the time it was off is not made up.
        Browser admin = signedInAs(ADMIN);
        assertThat(admin.send("PUT", "/api/agents/" + id + "/active", "{\"active\":false}").statusCode()).isEqualTo(204);
        time.ahead = Duration.ofDays(9);
        runner.runDue();
        assertThat(signedInAs(DG).post("/api/agents/" + id + "/run", "{}").statusCode()).isEqualTo(409);
        assertThat(signedInAs(DG).get("/api/agents").body()).doesNotContain(id);
        assertThat(admin.send("PUT", "/api/agents/" + id + "/active", "{\"active\":true}").statusCode()).isEqualTo(204);
        runner.runDue();
        assertThat(runs(id, DG)).isEqualTo(2);
        String manual = made(map("check", "pending"), BY_HAND);
        assertThat(signedInAs(DG).send("PUT", "/api/agents/" + manual + "/on", "{\"on\":true}").statusCode()).isEqualTo(409);
    }
}
