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
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;

/** An officer's own agents: private to the owner, limited in number, and stopped with the account of the owner. */
class OwnAgentTest extends RegistrationForms {
    private static final String DG = "demo.dg", DSP = "acb.arun.007", SP = "demo.range.a", IO = "demo.io1", OTHER = "demo.io2", ADMIN = "acb.harika.020";
    private static final String SECRET = "Private watch", TYPED = "Every day, my very private words about pending cases";
    private static final Map<String, Object> BY_HAND = Map.of("every", "manual"), DAILY = Map.of("every", "daily", "hour", 8);
    @Autowired
    AgentRunner runner;
    @Autowired
    TestClock time;

    @BeforeEach
    void theAiHasNoOpinion() {
        ai.answer = List.of("{\"check\": \"none\"}");
    }

    @AfterEach
    void nobodyHasAnOwnAgent() {
        time.ahead = Duration.ZERO;
        jdbc.update("update ai.agent_users set is_on=false");
        jdbc.update("update ai.case_agents set deleted_at=now() where owner_id is not null");
        jdbc.update("update workflow.pattern_limits set value=10 where code='own_agents'");
        jdbc.update("update iam.users set is_active=true where login_name in (?,?)", IO, OTHER);
    }

    private String body(Map<String, Object> timing) {
        return mapper.writeValueAsString(map("name", SECRET, "description", TYPED, "job", map("check", "pending"), "timing", timing, "confirmed", true));
    }

    private HttpResponse<String> create(String login, Map<String, Object> timing) throws Exception {
        return signedInAs(login).post("/api/agents/mine", body(timing));
    }

    private String made(String login, Map<String, Object> timing) throws Exception {
        HttpResponse<String> r = create(login, timing);
        assertThat(r.statusCode()).as(login + r.body()).isEqualTo(201);
        return JsonPath.read(r.body(), "$.id");
    }

    private String mine(String login) throws Exception {
        HttpResponse<String> r = signedInAs(login).get("/api/agents/mine");
        assertThat(r.statusCode()).as(login).isEqualTo(200);
        return r.body();
    }

    private HttpResponse<String> run(String login, String id) throws Exception {
        return signedInAs(login).post("/api/agents/" + id + "/run", "{}");
    }

    private int runs(String agent) {
        return jdbc.queryForObject("select count(*) from ai.agent_runs where case_agent_id=?::uuid", Integer.class, agent);
    }

    @Test
    void eachOfficerCreatesOneAndNobodyElseReachesItByItsAddress() throws Exception {
        Map<String, String> agents = new LinkedHashMap<>();
        for (String login : List.of(IO, DSP, DG)) agents.put(login, made(login, DAILY));
        for (String owner : agents.keySet()) {
            String id = agents.get(owner);
            assertThat((List<String>) JsonPath.read(mine(owner), "$.agents[*].id")).as(owner).containsExactly(id);
            assertThat((Boolean) JsonPath.read(mine(owner), "$.agents[0].on")).as("the schedule is on").isTrue();
            HttpResponse<String> found = run(owner, id);
            assertThat(new TreeSet<>((List<String>) json(found, "$.rows[*].caseId"))).as("only cases the owner can open").isSubsetOf((List<String>) json(signedInAs(owner).get("/api/cases"), "$[*].caseId"));
            String result = json(found, "$.id");
            for (String other : List.of(IO, OTHER, DSP, SP, DG, ADMIN)) {
                if (other.equals(owner)) continue;
                Browser b = signedInAs(other);
                boolean admin = other.equals(ADMIN), none = admin || other.equals(SP);
                assertThat(b.post("/api/agents/" + id + "/run", "{}").statusCode()).as(other + " runs").isEqualTo(admin ? 403 : 404);
                assertThat(b.send("PUT", "/api/agents/" + id + "/on", "{\"on\":true}").statusCode()).as(other + " schedules").isEqualTo(admin ? 403 : 404);
                assertThat(b.send("PUT", "/api/agents/mine/" + id, body(BY_HAND)).statusCode()).as(other + " edits").isEqualTo(none ? 403 : 404);
                assertThat(b.send("DELETE", "/api/agents/mine/" + id, null).statusCode()).as(other + " deletes").isEqualTo(none ? 403 : 404);
                assertThat(b.get("/api/agents/runs/" + result).statusCode()).as(other + " opens the result").isEqualTo(admin ? 403 : 404);
                assertThat(b.post("/api/agents/runs/" + result + "/note", "{}").statusCode()).isEqualTo(admin ? 403 : 404);
                assertThat(b.send("PUT", "/api/agents/" + id, body(BY_HAND)).statusCode()).as(other + " uses the administrator's address").isEqualTo(admin ? 404 : 403);
                assertThat(b.send("PUT", "/api/agents/" + id + "/active", "{\"active\":false}").statusCode()).isEqualTo(admin ? 404 : 403);
                assertThat(b.get("/api/agents").body() + b.get("/api/agents/mine").body() + b.get("/api/agents/runs").body()).as(other).doesNotContain(id).doesNotContain(result);
            }
        }
        assertThat(create(SP, BY_HAND).statusCode()).as("only the Inspector, the DSP and the DG").isEqualTo(403);
        assertThat(create(ADMIN, BY_HAND).statusCode()).isEqualTo(403);
        // The administrator sees how many, and neither the administrator nor the DG reads the text in the audit log.
        String setup = signedInAs(ADMIN).get("/api/agents/setup").body();
        assertThat(setup).doesNotContain(SECRET).doesNotContain(TYPED);
        for (String id : agents.values()) assertThat(setup).doesNotContain(id);
        assertThat((List<Integer>) JsonPath.read(setup, "$.own[*].count")).containsExactly(1, 1, 1);
        assertThat((Map<String, Object>) JsonPath.read(setup, "$.own[0]")).containsOnlyKeys("person", "count");
        assertThat(signedInAs(DSP).post("/api/agents/mine/describe", mapper.writeValueAsString(map("description", TYPED))).statusCode()).isEqualTo(200);
        for (String login : List.of(ADMIN, DG, "acb.kiran.002")) assertThat(signedInAs(login).get("/api/audit").body()).as(login).doesNotContain(SECRET).doesNotContain("very private words");
        assertThat(signedInAs(ADMIN).get("/api/audit").body()).doesNotContain("own_agent\"").doesNotContain("own_agent ·");
        assertThat(jdbc.queryForObject("select count(*) from audit.events where concat(before_data::text, after_data::text, reason) ~ 'Private watch|very private words'", Integer.class)).as("not even stored there").isZero();
        assertThat(jdbc.queryForObject("select count(*) from audit.events where resource_type='own_agent' and action='create'", Integer.class)).as("that it was made is recorded").isGreaterThanOrEqualTo(3);
    }

    @Test
    void theSameReadingRefusalsAndChecksAsForTheAdministrator() throws Exception {
        Browser b = signedInAs(IO);
        HttpResponse<String> r = b.post("/api/agents/mine/describe", mapper.writeValueAsString(map("description", "Every Monday, list investigation cases with no evidence")));
        assertThat((String) json(r, "$.job.check")).isEqualTo("no_evidence");
        for (String text : List.of("Close every case that is older than one year", "Assign cases with no officer to demo.io1"))
            assertThat((String) json(b.post("/api/agents/mine/describe", mapper.writeValueAsString(map("description", text))), "$.outcome")).as(text).isEqualTo("action");
        assertThat((String) json(b.post("/api/agents/mine/describe", mapper.writeValueAsString(map("description", "Every week, show cases where the accused got bail"))), "$.outcome")).isEqualTo("not_stored");
        HttpResponse<String> unchecked = b.post("/api/agents/mine", mapper.writeValueAsString(map("name", "A", "job", map("check", "pending"), "timing", BY_HAND)));
        assertThat((Map<String, String>) JsonPath.read(unchecked.body(), "$.errors")).containsExactly(Map.entry("confirmed", "agent_confirm"));
        // An officer chooses only from the officers of the cases they can open.
        List<String> officers = JsonPath.read(mine(IO), "$.options.officers[*].code");
        String unseen = jdbc.queryForList("select user_id::text from iam.users where login_name like 'demo.io%'", String.class).stream().filter(x -> !officers.contains(x)).findFirst().orElseThrow();
        HttpResponse<String> wrong = b.post("/api/agents/mine", mapper.writeValueAsString(map("name", "A", "job", map("check", "pending", "officerId", unseen), "timing", BY_HAND, "confirmed", true)));
        assertThat((Map<String, String>) JsonPath.read(wrong.body(), "$.errors")).containsOnlyKeys("officerId");
        ai.chatDown = true;
        assertThat((Boolean) json(b.post("/api/agents/mine/describe", mapper.writeValueAsString(map("description", "Every day, overdue cases"))), "$.ai")).as("works without the AI").isFalse();
    }

    @Test
    void aCaseTheOwnerCanNoLongerOpenIsNotFoundAndIsGoneFromTheOldResult() throws Exception {
        String lost = json(register(signedInAs(IO), form("TRAP", IO)), "$.caseId"), id = made(IO, BY_HAND);
        HttpResponse<String> first = run(IO, id);
        assertThat((List<String>) json(first, "$.rows[*].caseId")).contains(lost);
        jdbc.update("update casework.case_assignments set status='reassigned', effective_to=now() where case_id=?::uuid and status='active'", lost);
        assertThat(run(IO, id).body()).doesNotContain(lost);
        HttpResponse<String> old = signedInAs(IO).get("/api/agents/runs/" + json(first, "$.id"));
        assertThat((Integer) json(old, "$.count")).isEqualTo((Integer) json(first, "$.count") - 1);
        assertThat(old.body()).doesNotContain(lost);
    }

    @Test
    void theAgentsOfADisabledUserStopAndNothingIsMadeUpLater() throws Exception {
        String id = made(IO, DAILY);
        time.ahead = Duration.ofDays(1);
        runner.runDue();
        assertThat(runs(id)).isEqualTo(1);
        jdbc.update("update iam.users set is_active=false where login_name=?", IO);
        for (int day = 2; day < 5; day++) {
            time.ahead = Duration.ofDays(day);
            runner.runDue();
        }
        assertThat(runs(id)).as("disabled").isEqualTo(1);
        jdbc.update("update iam.users set is_active=true where login_name=?", IO);
        runner.runDue();
        assertThat(runs(id)).as("the missed runs are not made up").isEqualTo(1);
        time.ahead = Duration.ofDays(5);
        runner.runDue();
        assertThat(runs(id)).as("enabled again").isEqualTo(2);
    }

    @Test
    void theEleventhIsRefusedAndTheAdministratorCanChangeTheLimit() throws Exception {
        // Twelve at the same moment: ten are saved.
        Browser b = signedInAs(IO);
        List<Callable<Integer>> all = Collections.nCopies(12, () -> b.post("/api/agents/mine", body(BY_HAND)).statusCode());
        List<Integer> answers = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(6)) {
            for (Future<Integer> f : pool.invokeAll(all)) answers.add(f.get());
        }
        assertThat(Collections.frequency(answers, 201)).as(answers.toString()).isEqualTo(10);
        assertThat(Collections.frequency(answers, 409)).isEqualTo(2);
        assertThat(create(IO, BY_HAND).body()).contains("agent_limit");
        assertThat(create(DG, BY_HAND).statusCode()).as("counted for each person").isEqualTo(201);
        String first = JsonPath.read(mine(IO), "$.agents[0].id");
        assertThat(b.send("PUT", "/api/agents/mine/" + first, body(DAILY)).statusCode()).as("editing is still possible").isEqualTo(200);
        assertThat(b.send("DELETE", "/api/agents/mine/" + first, null).statusCode()).isEqualTo(204);
        assertThat(create(IO, BY_HAND).statusCode()).as("room again").isEqualTo(201);

        Browser admin = signedInAs(ADMIN);
        for (String bad : List.of("0", "101", "x", "")) assertThat(admin.send("PUT", "/api/agents/limit", "{\"limit\":\"" + bad + "\"}").statusCode()).as(bad).isEqualTo(422);
        assertThat(admin.send("PUT", "/api/agents/limit", "{\"limit\":\"11\"}").statusCode()).isEqualTo(200);
        assertThat(create(IO, BY_HAND).statusCode()).isEqualTo(201);
        assertThat(create(IO, BY_HAND).statusCode()).isEqualTo(409);
        assertThat(admin.send("PUT", "/api/agents/limit", "{\"limit\":\"2\"}").statusCode()).isEqualTo(200);
        assertThat((List<?>) JsonPath.read(mine(IO), "$.agents")).as("a lower limit deletes nothing").hasSize(11);
        assertThat((Integer) JsonPath.read(mine(IO), "$.limit")).isEqualTo(2);
        assertThat(admin.get("/api/pattern-limits").body()).doesNotContain("own_agents");
    }

    @Test
    void aDeletedAgentNeverRunsAndItsResultsStayWithTheOwner() throws Exception {
        String id = made(IO, DAILY), result = json(run(IO, id), "$.id");
        Browser b = signedInAs(IO);
        assertThat(b.send("DELETE", "/api/agents/mine/" + id, null).statusCode()).isEqualTo(204);
        time.ahead = Duration.ofDays(2);
        runner.runDue();
        assertThat(runs(id)).isEqualTo(1);
        assertThat(run(IO, id).statusCode()).isEqualTo(404);
        assertThat(b.send("PUT", "/api/agents/" + id + "/on", "{\"on\":true}").statusCode()).isEqualTo(404);
        assertThat(b.send("PUT", "/api/agents/mine/" + id, body(DAILY)).statusCode()).isEqualTo(404);
        assertThat(b.send("DELETE", "/api/agents/mine/" + id, null).statusCode()).isEqualTo(404);
        assertThat((List<?>) JsonPath.read(mine(IO), "$.agents")).isEmpty();
        assertThat(b.get("/api/agents/runs/" + result).statusCode()).isEqualTo(200);
        assertThat(signedInAs(DG).get("/api/agents/runs/" + result).statusCode()).isEqualTo(404);
    }

    @Test
    void theScheduleFollowsTheOwner() throws Exception {
        String id = made(IO, BY_HAND);
        Browser b = signedInAs(IO);
        assertThat((Boolean) JsonPath.read(mine(IO), "$.agents[0].on")).isFalse();
        b.send("PUT", "/api/agents/mine/" + id, body(DAILY));
        assertThat((Boolean) JsonPath.read(mine(IO), "$.agents[0].on")).as("times were chosen").isTrue();
        assertThat(b.send("PUT", "/api/agents/" + id + "/on", "{\"on\":false}").statusCode()).isEqualTo(204);
        b.send("PUT", "/api/agents/mine/" + id, body(Map.of("every", "daily", "hour", 9)));
        assertThat((Boolean) JsonPath.read(mine(IO), "$.agents[0].on")).as("switched off by the owner").isFalse();
        time.ahead = Duration.ofDays(2);
        runner.runDue();
        assertThat(runs(id)).isZero();
    }

    @Test
    void aWorkflowRuleCannotUseAnOwnAgent() throws Exception {
        // The administrator types this name below, so it differs from the one the audit test looks for.
        String name = "Quiet corner";
        String id = JsonPath.read(signedInAs(DG).post("/api/agents/mine", body(BY_HAND).replace(SECRET, name)).body(), "$.id");
        Browser admin = signedInAs(ADMIN);
        Map<String, Object> rule = map("when", "case_registered", "then", List.of(map("do", "run_agent", "agentId", id, "who", "officer")));
        HttpResponse<String> r = admin.post("/api/rules", mapper.writeValueAsString(map("name", "Test rule", "description", "typed", "rule", rule, "confirmed", true)));
        assertThat(r.statusCode()).isEqualTo(422);
        assertThat((Map<String, String>) JsonPath.read(r.body(), "$.errors")).containsOnlyKeys("then:0:agentId");
        assertThat(admin.get("/api/rules/setup").body()).doesNotContain(id).doesNotContain(name);
        HttpResponse<String> named = admin.post("/api/rules/describe", mapper.writeValueAsString(map("description", "When a case is registered, run the agent " + name + " for the officer")));
        assertThat(named.body()).as("its name is not known to the reader").doesNotContain(id);
    }
}
