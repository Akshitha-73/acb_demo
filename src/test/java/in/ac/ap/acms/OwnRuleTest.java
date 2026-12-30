package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import in.ac.ap.acms.agents.RuleEngine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;

/** An officer's own workflow rules: private to the owner, only for the owner, and only on cases the owner can open when the rule runs. */
class OwnRuleTest extends RegistrationForms {
    private static final String DG = "demo.dg", DSP = "acb.arun.007", SP = "demo.range.a", IO = "demo.io1", OTHER = "demo.io2", ADMIN = "acb.harika.020";
    private static final String SECRET = "Private reminder", TYPED = "My very private words about new cases";
    private static final Map<String, Object> ME = Map.of("do", "notify_me"), TASK = Map.of("do", "add_task", "title", "Read the FIR", "dueDays", 4);
    @Autowired
    RuleEngine engine;
    @Autowired
    TestClock time;

    @BeforeEach
    void theAiHasNoOpinion() {
        ai.answer = List.of("{\"when\": \"none\", \"then\": []}");
    }

    @AfterEach
    void nobodyHasAnOwnRule() {
        time.ahead = Duration.ZERO;
        jdbc.update("update ai.case_rules set is_on=false, deleted_at=now() where owner_id is not null");
        jdbc.update("update ai.case_rules set is_on=false");
        jdbc.update("update workflow.pattern_limits set value=10 where code='own_rules'");
        jdbc.update("update iam.users set is_active=true where login_name=?", IO);
    }

    // ---------- Helpers ----------

    private static Map<String, Object> rule(String when, Object... more) {
        Map<String, Object> rule = map("when", when);
        rule.putAll(map(more));
        rule.putIfAbsent("then", List.of(ME));
        return rule;
    }

    private String body(Map<String, Object> rule) {
        return mapper.writeValueAsString(map("name", SECRET, "description", TYPED, "rule", rule, "confirmed", true));
    }

    private HttpResponse<String> create(String login, Map<String, Object> rule) throws Exception {
        return signedInAs(login).post("/api/rules/mine", body(rule));
    }

    private String made(String login, Map<String, Object> rule) throws Exception {
        HttpResponse<String> r = create(login, rule);
        assertThat(r.statusCode()).as(login + r.body()).isEqualTo(201);
        return JsonPath.read(r.body(), "$.id");
    }

    private String mine(String login) throws Exception {
        HttpResponse<String> r = signedInAs(login).get("/api/rules/mine");
        assertThat(r.statusCode()).as(login).isEqualTo(200);
        return r.body();
    }

    private HttpResponse<String> describe(String login, String text) throws Exception {
        HttpResponse<String> r = signedInAs(login).post("/api/rules/mine/describe", mapper.writeValueAsString(map("description", text)));
        assertThat(r.statusCode()).as(text + r.body()).isEqualTo(200);
        return r;
    }

    private String registered(String type) throws Exception {
        return json(register(signedInAs(IO), form(type, IO)), "$.caseId");
    }

    /** "action:result:reason" for one case, as the owner sees it. */
    private List<String> results(String owner, String rule, String caseId) throws Exception {
        List<Map<String, Object>> found = JsonPath.read(signedInAs(owner).get("/api/rules/mine/" + rule + "/runs").body(), "$[?(@.caseId=='" + caseId + "')].results[*]");
        return found.stream().map(r -> r.get("do") + ":" + r.get("result") + (r.get("reason") == null ? "" : ":" + r.get("reason"))).toList();
    }

    private List<Map<String, Object>> news(String login, String caseId) throws Exception {
        return JsonPath.read(signedInAs(login).get("/api/notifications").body(), "$.items[?(@.caseId=='" + caseId + "' && @.code=='RULE')]");
    }

    private int runs(String rule) {
        return count("select count(*) from ai.rule_runs where rule_id=?::uuid", rule);
    }

    private boolean on(String rule) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select is_on from ai.case_rules where rule_id=?::uuid", Boolean.class, rule));
    }

    private void due(String caseId, int inDays) {
        jdbc.update("update workflow.case_stages set due_at = ?::date::timestamp at time zone 'Asia/Kolkata' where case_id=?::uuid and status='in_progress'", today().plusDays(inDays).toString(), caseId);
        jdbc.update("update casework.case_assignments set due_on = ?::date where case_id=?::uuid and status='active'", today().plusDays(inDays).toString(), caseId);
    }

    private static LocalDate today() {
        return LocalDate.now(ZoneId.of("Asia/Kolkata"));
    }

    // ---------- Private ----------

    @Test
    void nobodyElseReachesARuleItsTextOrItsHistory() throws Exception {
        Map<String, String> rules = new LinkedHashMap<>();
        for (String login : List.of(IO, DSP, DG)) rules.put(login, made(login, rule("case_registered", "caseType", "TRAP")));
        String caseId = registered("TRAP");
        engine.runAll();
        assertThat(results(IO, rules.get(IO), caseId)).as("also about what they did themselves").containsExactly("notify_me:done");
        for (String owner : rules.keySet()) {
            String id = rules.get(owner);
            assertThat((List<String>) JsonPath.read(mine(owner), "$.rules[*].id")).as(owner).containsExactly(id);
            assertThat((Boolean) JsonPath.read(mine(owner), "$.rules[0].on")).as("no approval is needed").isTrue();
            for (String other : List.of(IO, OTHER, DSP, SP, DG, ADMIN)) {
                if (other.equals(owner)) continue;
                Browser b = signedInAs(other);
                int none = List.of(SP, ADMIN).contains(other) ? 403 : 404;
                assertThat(b.send("PUT", "/api/rules/mine/" + id, body(rule("overdue", "days", 1))).statusCode()).as(other + " changes").isEqualTo(none);
                assertThat(b.send("PUT", "/api/rules/mine/" + id + "/on", "{\"on\":false}").statusCode()).as(other + " switches").isEqualTo(none);
                assertThat(b.send("DELETE", "/api/rules/mine/" + id, null).statusCode()).as(other + " deletes").isEqualTo(none);
                assertThat(b.get("/api/rules/mine/" + id + "/runs").statusCode()).as(other + " opens the history").isEqualTo(none);
                boolean dg = other.equals(DG), admin = other.equals(ADMIN);
                for (String path : List.of("/preview", "/runs")) assertThat(b.get("/api/rules/" + id + path).statusCode()).as(other + path).isEqualTo(dg ? 404 : 403);
                assertThat(b.post("/api/rules/" + id + "/decision", "{\"approve\":true,\"version\":1}").statusCode()).isEqualTo(dg ? 404 : 403);
                assertThat(b.send("PUT", "/api/rules/" + id + "/director-on", "{\"on\":false}").statusCode()).isEqualTo(dg ? 404 : 403);
                assertThat(b.send("PUT", "/api/rules/" + id, body(rule("case_registered", "then", List.of(map("do", "notify_supervisor"))))).statusCode()).isEqualTo(admin ? 404 : 403);
                assertThat(b.send("PUT", "/api/rules/" + id + "/on", "{\"on\":false}").statusCode()).isEqualTo(admin ? 404 : 403);
                assertThat(b.get("/api/rules").body() + b.get("/api/rules/mine").body() + b.get("/api/rules/setup").body() + b.get("/api/notifications").body()).as(other).doesNotContain(id);
            }
            assertThat(on(id)).isTrue();
        }
        for (String login : List.of(SP, ADMIN)) assertThat(create(login, rule("case_registered")).statusCode()).as(login).isEqualTo(403);
        assertThat(signedInAs(SP).get("/api/rules/setup").statusCode()).isEqualTo(403);
        // The administrator sees how many, and nothing more.
        String setup = signedInAs(ADMIN).get("/api/rules/setup").body();
        assertThat(setup).doesNotContain(SECRET, TYPED, caseId);
        assertThat((Map<String, Object>) JsonPath.read(setup, "$")).containsOnlyKeys("rules", "options", "own", "limit");
        assertThat((List<Integer>) JsonPath.read(setup, "$.own[*].count")).containsExactly(1, 1, 1);
        assertThat((Map<String, Object>) JsonPath.read(setup, "$.own[0]")).containsOnlyKeys("person", "count");
        describe(DSP, TYPED);
        for (String login : List.of(ADMIN, DG)) assertThat(signedInAs(login).get("/api/audit").body()).as(login).doesNotContain(SECRET, "very private words");
        assertThat(count("select count(*) from audit.events where concat(before_data::text, after_data::text, reason) ~ 'Private reminder|very private words'")).as("not even stored there").isZero();
        assertThat(count("select count(*) from audit.events where resource_type='own_rule' and case_id is not null")).as("nor the case").isZero();
        assertThat(jdbc.queryForList("select distinct action from audit.events where resource_id=?::uuid", String.class, rules.get(IO))).contains("create", "rule_run");
    }

    // ---------- Only for the owner ----------

    @Test
    void theFormCanOnlyActForItsOwner() throws Exception {
        Map<Map<String, Object>, String> wrong = new LinkedHashMap<>();
        for (String other : List.of("notify_officer", "notify_supervisor", "close_case", "assign_officer", "approve")) wrong.put(rule("case_registered", "then", List.of(map("do", other))), "then:0:do");
        wrong.put(rule("case_deleted"), "when");
        wrong.put(rule("due_in"), "days");
        wrong.put(rule("due_in", "days", 0), "days");
        wrong.put(rule("due_in", "days", 366), "days");
        wrong.put(rule("case_registered", "then", List.of()), "then");
        wrong.put(rule("case_registered", "then", List.of(ME, ME)), "then:1:do");
        for (var x : wrong.entrySet()) {
            HttpResponse<String> r = create(IO, x.getKey());
            assertThat(r.statusCode()).as(x.getKey() + r.body()).isEqualTo(422);
            assertThat(((Map<String, String>) JsonPath.read(r.body(), "$.errors")).keySet()).as(x.getKey().toString()).containsExactly(x.getValue());
        }
        assertThat((Map<String, String>) JsonPath.read(create(DG, rule("case_registered", "then", List.of(TASK))).body(), "$.errors")).as("a case is never assigned to the DG").containsOnlyKeys("then:0:do");
        assertThat((Boolean) JsonPath.read(mine(DG), "$.tasks")).isFalse();
        HttpResponse<String> unchecked = signedInAs(IO).post("/api/rules/mine", mapper.writeValueAsString(map("name", "A", "rule", rule("case_registered"))));
        assertThat((Map<String, String>) JsonPath.read(unchecked.body(), "$.errors")).containsExactly(Map.entry("confirmed", "agent_confirm"));
        // A rule for everyone gets neither the new event nor the new action.
        for (Map<String, Object> own : List.of(rule("due_in", "days", 3, "then", List.of(map("do", "notify_supervisor"))), rule("case_registered")))
            assertThat(signedInAs(ADMIN).post("/api/rules", body(own)).statusCode()).as(own.toString()).isEqualTo(422);
        // Whoever is written into the form: a task and an agent are for the owner.
        String id = made(IO, rule("case_registered", "then", List.of(map("do", "add_task", "title", "Read the FIR", "dueDays", 4, "ownerId", userId(OTHER).toString(), "who", "supervisor"))));
        assertThat(jdbc.queryForObject("select rule::text from ai.case_rules where rule_id=?::uuid", String.class, id)).doesNotContain(userId(OTHER).toString(), "supervisor");
    }

    @Test
    void aTaskIsAddedOnlyOnACaseOfTheOwner() throws Exception {
        String own = made(IO, rule("case_registered", "caseType", "TRAP", "then", List.of(TASK, ME)));
        String dsp = made(DSP, rule("case_registered", "caseType", "TRAP", "then", List.of(map("do", "add_task", "title", "Never on this case", "dueDays", 4))));
        String caseId = registered("TRAP");
        engine.runAll();
        assertThat(results(IO, own, caseId)).containsExactlyInAnyOrder("add_task:waiting:not_confirmed", "notify_me:done");
        readyToMove(caseId);
        engine.runAll();
        engine.runAll();
        assertThat(results(IO, own, caseId)).containsExactlyInAnyOrder("add_task:done", "notify_me:done");
        assertThat(jdbc.queryForList("select title || ' ' || assigned_user_id from workflow.tasks where case_id=?::uuid and title in ('Read the FIR', 'Never on this case')", String.class, caseId)).containsExactly("Read the FIR " + userId(IO));
        assertThat(count("select count(*) from audit.events where case_id=?::uuid and reason like '%Own workflow rule'", caseId)).isPositive();
        if (runs(dsp) > 0) assertThat(jdbc.queryForObject("select results::text from ai.rule_runs where rule_id=?::uuid", String.class, dsp)).contains("not_mine");
        for (String login : List.of(SP, DG, OTHER)) assertThat(news(login, caseId)).as(login + " is told nothing").isEmpty();
    }

    @Test
    void theOwnersOwnAgentRunsAndNobodyElses() throws Exception {
        String agentBody = mapper.writeValueAsString(map("name", "My watch", "description", "typed", "job", map("check", "pending"), "timing", map("every", "manual"), "confirmed", true));
        String own = JsonPath.read(signedInAs(IO).post("/api/agents/mine", agentBody).body(), "$.id"), foreign = JsonPath.read(signedInAs(DSP).post("/api/agents/mine", agentBody).body(), "$.id");
        assertThat(create(IO, rule("case_registered", "then", List.of(map("do", "run_agent", "agentId", foreign)))).statusCode()).as("the agent of somebody else").isEqualTo(422);
        assertThat(signedInAs(ADMIN).post("/api/rules", body(rule("case_registered", "then", List.of(map("do", "run_agent", "agentId", own, "who", "officer"))))).statusCode()).isEqualTo(422);
        String id = made(IO, rule("case_registered", "caseType", "DA", "then", List.of(map("do", "run_agent", "agentId", own))));
        assertThat((String) JsonPath.read(describe(IO, "When a new case is registered, run my agent My watch").body(), "$.rule.then[0].agentId")).isEqualTo(own);
        String first = registered("DA");
        engine.runAll();
        assertThat(results(IO, id, first)).containsExactly("run_agent:done");
        assertThat(jdbc.queryForList("select user_id from ai.agent_runs where case_agent_id=?::uuid", UUID.class, own)).containsExactly(userId(IO));
        assertThat(signedInAs(IO).send("DELETE", "/api/agents/mine/" + own, null).statusCode()).isEqualTo(204);
        String second = registered("DA");
        engine.runAll();
        assertThat(results(IO, id, second)).containsExactly("run_agent:skipped:agent_off");
        assertThat(mine(IO)).as("the list still opens").contains("My watch");
    }

    // ---------- Due in a number of days ----------

    @Test
    void theOwnerIsRemindedOnceBeforeEachDueDate() throws Exception {
        String near = readyToMove(registered("TRAP")), far = readyToMove(registered("TRAP"));
        due(near, 2);
        due(far, 20);
        String id = made(IO, rule("due_in", "days", 5, "caseType", "TRAP"));
        engine.runAll();
        assertThat(runs(id)).as("the days of both have not come since the rule is on").isZero();
        time.ahead = Duration.ofDays(14);
        engine.runAll();
        assertThat(results(IO, id, far)).isEmpty();
        time.ahead = Duration.ofDays(15);
        engine.runAll();
        engine.runAll();
        assertThat(results(IO, id, far)).containsExactly("notify_me:done");
        assertThat(news(IO, far)).hasSize(1).allSatisfy(n -> {
            assertThat(n.get("dueOn")).isEqualTo(today().plusDays(20).toString());
            assertThat(n.get("ruleWhen")).isEqualTo("due_in");
        });
        time.ahead = Duration.ofDays(17);
        engine.runAll();
        assertThat(results(IO, id, far)).as("not every day").hasSize(1);
        // Another date is another event.
        due(far, 30);
        time.ahead = Duration.ofDays(25);
        engine.runAll();
        assertThat(results(IO, id, far)).hasSize(2);
        time.ahead = Duration.ofDays(40);
        due(far, 38);
        engine.runAll();
        assertThat(results(IO, id, far)).as("a date that has passed is not near").hasSize(2);
        assertThat(results(IO, id, near)).isEmpty();
    }

    @Test
    void theAppsOwnReminderIsNotRepeated() throws Exception {
        String caseId = readyToMove(registered("DA"));
        due(caseId, 30);
        String id = made(IO, rule("due_in", "days", 3, "caseType", "DA"));
        // The date is moved to tomorrow. ACMS reminds the officer on the same day.
        due(caseId, 1);
        jdbc.update("insert into workflow.events(case_id, event_type, occurred_at) values (?::uuid, 'date_extended', now())", caseId);
        engine.runAll();
        assertThat(results(IO, id, caseId)).containsExactly("notify_me:skipped:already_sent");
        assertThat((List<String>) JsonPath.read(signedInAs(IO).get("/api/notifications").body(), "$.items[?(@.caseId=='" + caseId + "')].code")).contains("DUE_SOON").doesNotContain("RULE");
    }

    // ---------- Safety ----------

    @Test
    void aCaseTheOwnerCannotOpenIsNeverNoticedAndLaterAccessBringsNoOldNews() throws Exception {
        String io1 = made(IO, rule("case_registered", "caseType", "TRAP")), io2 = made(OTHER, rule("case_registered", "caseType", "TRAP"));
        String caseId = registered("TRAP");
        engine.runAll();
        assertThat(results(IO, io1, caseId)).containsExactly("notify_me:done");
        assertThat(runs(io2)).as("the other Inspector cannot open it").isZero();
        jdbc.update("update casework.case_assignments set status='reassigned', effective_to=now() where case_id=?::uuid and status='active'", caseId);
        assertThat(results(IO, io1, caseId)).as("the history hides a case that is lost").isEmpty();
        assertThat(news(IO, caseId)).isEmpty();
        // Given to the other Inspector later: that it was registered long ago is no news.
        time.ahead = Duration.ofHours(2);
        engine.runAll();
        jdbc.update("insert into casework.case_assignments(case_id, user_id, assigned_by, assignment_role, status, effective_from) select case_id, ?, assigned_by, assignment_role, 'active', now() from casework.case_assignments where case_id=?::uuid limit 1", userId(OTHER), caseId);
        engine.runAll();
        assertThat(runs(io2)).isZero();
    }

    @Test
    void aWaitingTaskIsDroppedWhenTheCaseGoesToSomebodyElse() throws Exception {
        String id = made(IO, rule("case_registered", "caseType", "TRAP", "then", List.of(TASK)));
        String caseId = registered("TRAP");
        engine.runAll();
        assertThat(assign(SP, caseId, OTHER, Map.of("reason", "Fictional reason")).statusCode()).isEqualTo(200);
        engine.runAll();
        assertThat(count("select count(*) from workflow.tasks where case_id=?::uuid and title='Read the FIR'", caseId)).isZero();
        assertThat(jdbc.queryForObject("select results::text from ai.rule_runs where rule_id=?::uuid", String.class, id)).containsAnyOf("no_access", "not_mine");
        assertThat(news(OTHER, caseId)).isEmpty();
    }

    @Test
    void theRulesOfADisabledUserStopAndDoNotStartByThemselves() throws Exception {
        String id = made(IO, rule("case_registered", "caseType", "DA"));
        jdbc.update("update iam.users set is_active=false where login_name=?", IO);
        engine.runAll();
        assertThat(on(id)).isFalse();
        jdbc.update("update iam.users set is_active=true where login_name=?", IO);
        String between = registered("DA");
        engine.runAll();
        assertThat(runs(id)).isZero();
        assertThat(signedInAs(IO).send("PUT", "/api/rules/mine/" + id + "/on", "{\"on\":true}").statusCode()).isEqualTo(204);
        engine.runAll();
        assertThat(runs(id)).as("nothing is made up for").isZero();
        String after = registered("DA");
        engine.runAll();
        assertThat(results(IO, id, after)).containsExactly("notify_me:done");
        assertThat(results(IO, id, between)).isEmpty();
        // The same when the rank is lost.
        String setRole = "update iam.user_roles set role_id=(select role_id from iam.roles where code=?) where user_id=?";
        try {
            jdbc.update(setRole, "SUB_INSPECTOR", userId(IO));
            engine.runAll();
            assertThat(on(id)).isFalse();
        } finally {
            jdbc.update(setRole, "INSPECTOR", userId(IO));
        }
        engine.runAll();
        assertThat(on(id)).as("the owner has to switch it on").isFalse();
    }

    @Test
    void anEventCountsOnceAlsoWithTwoRunsAtTheSameMoment() throws Exception {
        String id = made(IO, rule("case_registered", "caseType", "DA", "then", List.of(ME)));
        String caseId = registered("DA");
        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            for (Future<?> f : pool.invokeAll(Collections.nCopies(4, Executors.callable(engine::runAll)))) f.get();
        }
        engine.runAll();
        assertThat(runs(id)).isEqualTo(1);
        assertThat(news(IO, caseId)).hasSize(1);
    }

    @Test
    void aRuleThatFitsTooManyCasesStopsAndOnlyItsOwnerIsTold() throws Exception {
        String id = made(IO, rule("case_registered", "caseType", "SURPRISE_CHECK"));
        String sample = registered("SURPRISE_CHECK");
        jdbc.update("insert into workflow.events(case_id, event_type, occurred_at) select ?::uuid, 'case_registered', now() from generate_series(1, 20)", sample);
        int before = count("select count(*) from iam.notifications where template_code='RULE_PAUSED' and user_id=?", userId(DG));
        engine.runAll();
        assertThat(on(id)).isFalse();
        assertThat(runs(id)).isZero();
        assertThat((Boolean) JsonPath.read(mine(IO), "$.rules[0].paused")).isTrue();
        assertThat((List<String>) JsonPath.read(signedInAs(IO).get("/api/notifications").body(), "$.items[?(@.code=='RULE_PAUSED')].rule")).contains(SECRET);
        assertThat(count("select count(*) from iam.notifications where template_code='RULE_PAUSED' and user_id=?", userId(DG))).isEqualTo(before);
        assertThat(signedInAs(IO).send("PUT", "/api/rules/mine/" + id + "/on", "{\"on\":true}").statusCode()).as("the owner may start it again").isEqualTo(204);
        engine.runAll();
        assertThat(on(id)).as("only new events count").isTrue();
        assertThat(runs(id)).isZero();
    }

    @Test
    void aChangeNeedsTheTickAndKeepsTheRuleOnOrOffAndADeletedRuleNeverRuns() throws Exception {
        Browser b = signedInAs(IO);
        String id = made(IO, rule("case_registered", "caseType", "DA"));
        assertThat(b.send("PUT", "/api/rules/mine/" + id, mapper.writeValueAsString(map("name", "New", "rule", rule("case_registered")))).statusCode()).as("without the tick").isEqualTo(422);
        assertThat(b.send("PUT", "/api/rules/mine/" + id, body(rule("case_registered", "caseType", "TRAP"))).statusCode()).isEqualTo(200);
        assertThat(on(id)).isTrue();
        b.send("PUT", "/api/rules/mine/" + id + "/on", "{\"on\":false}");
        b.send("PUT", "/api/rules/mine/" + id, body(rule("case_registered", "caseType", "TRAP")));
        assertThat(on(id)).isFalse();
        b.send("PUT", "/api/rules/mine/" + id + "/on", "{\"on\":true}");
        assertThat(b.send("DELETE", "/api/rules/mine/" + id, null).statusCode()).isEqualTo(204);
        registered("TRAP");
        engine.runAll();
        assertThat(runs(id)).isZero();
        assertThat(b.send("PUT", "/api/rules/mine/" + id + "/on", "{\"on\":true}").statusCode()).isEqualTo(404);
        assertThat(b.send("DELETE", "/api/rules/mine/" + id, null).statusCode()).isEqualTo(404);
        assertThat((List<?>) JsonPath.read(mine(IO), "$.rules")).isEmpty();
    }

    @Test
    void theEleventhIsRefusedAndTheAdministratorCanChangeTheLimit() throws Exception {
        Browser b = signedInAs(IO);
        List<Callable<Integer>> all = Collections.nCopies(12, () -> b.post("/api/rules/mine", body(rule("case_registered"))).statusCode());
        List<Integer> answers = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(6)) {
            for (Future<Integer> f : pool.invokeAll(all)) answers.add(f.get());
        }
        assertThat(Collections.frequency(answers, 201)).as(answers.toString()).isEqualTo(10);
        assertThat(Collections.frequency(answers, 409)).isEqualTo(2);
        assertThat(create(IO, rule("case_registered")).body()).contains("rule_limit");
        assertThat(create(DG, rule("case_registered")).statusCode()).as("counted for each person").isEqualTo(201);
        Browser admin = signedInAs(ADMIN);
        for (String bad : List.of("0", "101", "x", "")) assertThat(admin.send("PUT", "/api/rules/limit", "{\"limit\":\"" + bad + "\"}").statusCode()).as(bad).isEqualTo(422);
        for (String login : List.of(IO, DSP, DG)) assertThat(signedInAs(login).send("PUT", "/api/rules/limit", "{\"limit\":\"50\"}").statusCode()).as(login).isEqualTo(403);
        assertThat(admin.send("PUT", "/api/rules/limit", "{\"limit\":\"11\"}").statusCode()).isEqualTo(200);
        assertThat(create(IO, rule("case_registered")).statusCode()).isEqualTo(201);
        assertThat(create(IO, rule("case_registered")).statusCode()).isEqualTo(409);
        assertThat(admin.send("PUT", "/api/rules/limit", "{\"limit\":\"2\"}").statusCode()).isEqualTo(200);
        assertThat((List<?>) JsonPath.read(mine(IO), "$.rules")).as("a lower limit deletes nothing").hasSize(11);
        assertThat(admin.get("/api/pattern-limits").body()).doesNotContain("own_rules");
    }

    @Test
    void anOwnRuleDoesNotSilenceARuleForEveryone() throws Exception {
        String own = made(DSP, rule("case_registered", "caseType", "TRAP"));
        String saved = JsonPath.read(signedInAs(ADMIN).post("/api/rules", mapper.writeValueAsString(map("name", "For everyone", "rule", rule("case_registered", "caseType", "TRAP", "then", List.of(map("do", "notify_supervisor"))), "confirmed", true))).body(), "$.id");
        assertThat(signedInAs(DG).post("/api/rules/" + saved + "/decision", "{\"approve\":true,\"version\":1}").statusCode()).isEqualTo(204);
        String caseId = registered("TRAP");
        engine.runAll();
        String history = signedInAs(DG).get("/api/rules/" + saved + "/runs").body();
        assertThat(history).contains(caseId).doesNotContain("already_sent", own);
    }

    // ---------- The description ----------

    @Test
    void theUsualWordsInBothLanguagesBecomeTheForm() throws Exception {
        String[][] texts = {
                {"Remind me 3 days before the due date", "when=due_in days=3 | notify_me", ""},
                {"3 days before the deadline, notify me", "when=due_in days=3 | notify_me", ""},
                {"When a case is due in 5 days, remind me", "when=due_in days=5 | notify_me", ""},
                {"Tell me about cases due in 2 weeks", "when=due_in days=14 | notify_me", ""},
                {"Remind me one week before the due date of Trap cases", "when=due_in days=7 caseType=TRAP | notify_me", ""},
                {"Remind me the day before the due date", "when=due_in days=1 | notify_me", ""},
                {"Remind me when a case is due soon", "when=due_in days=3 | notify_me", "days:not_said"},
                {"When a case is overdue by 3 days, remind me", "when=overdue days=3 | notify_me", ""},
                {"When evidence is added at Investigation, remind me", "when=evidence_added stage=INVESTIGATION | notify_me", ""},
                {"When a case moves to Investigation, add a task for me to prepare the plan", "when=stage_changed stage=INVESTIGATION | add_task(Prepare the plan, 3)", "then:0:dueDays:not_said"},
                {"When a new Trap case is registered, let me know and give me a task to read the FIR within 2 days", "when=case_registered caseType=TRAP | add_task(Read the FIR, 2); notify_me", ""},
                {"When a case is registered, assign me a task to read the FIR in 2 days", "when=case_registered | add_task(Read the FIR, 2)", ""},
                {"Notify when a document is approved", "when=document_approved | notify_me", ""},
                {"గడువుకు 3 రోజుల ముందు నాకు గుర్తు చేయండి", "when=due_in days=3 | notify_me", ""},
                {"గడువు తేదీకి 5 రోజుల ముందు గుర్తు చేయండి", "when=due_in days=5 | notify_me", ""},
                {"కేసు గడువు 3 రోజుల్లో ఉంటే నాకు తెలియజేయండి", "when=due_in days=3 | notify_me", ""},
                {"కేసు గడువు 3 రోజులు దాటితే నాకు తెలియజేయండి", "when=overdue days=3 | notify_me", ""},
                {"దర్యాప్తు దశలో సాక్ష్యం చేర్చినప్పుడు నాకు తెలియజేయండి", "when=evidence_added stage=INVESTIGATION | notify_me", ""},
                {"కొత్త ట్రాప్ కేసు నమోదైతే నాకు “FIR చదవాలి” అనే పని చేర్చండి", "when=case_registered caseType=TRAP | add_task(FIR చదవాలి, 3)", "then:0:dueDays:not_said"}};
        for (boolean off : new boolean[]{false, true}) {
            ai.chatDown = off;
            List<String> wrong = new ArrayList<>();
            for (String[] x : texts) {
                HttpResponse<String> r = describe(IO, x[0]);
                Map<String, Object> rule = json(r, "$.rule");
                if (rule == null) {
                    wrong.add(x[0] + " -> " + r.body());
                    continue;
                }
                List<Map<String, Object>> then = (List<Map<String, Object>>) rule.remove("then"), unsure = json(r, "$.unsure");
                String read = String.join(" ", rule.entrySet().stream().map(Object::toString).toList()) + " | " + String.join("; ", then.stream().map(a -> a.get("do") + (a.containsKey("title") ? "(" + a.get("title") + ", " + a.get("dueDays") + ")" : "")).toList());
                String marks = String.join(",", unsure.stream().map(u -> u.get("field") + ":" + u.get("reason")).sorted().toList());
                if (!read.equals(x[1]) || !marks.equals(x[2])) wrong.add(x[0] + " -> " + read + " " + unsure);
            }
            assertThat(wrong).as("AI off: " + off).isEmpty();
        }
    }

    @Test
    void aRuleForSomebodyElseIsRefusedWithTheReason() throws Exception {
        for (String text : List.of("When a case is overdue, tell the supervisor", "Remind me and the DSP 3 days before the due date", "When evidence is added, notify the investigating officer", "When a case is registered, send a message to Ravi",
                "When a case is registered, add a task for the officer to read the FIR", "When a case is registered, give the DSP a task to read the FIR", "When a case is overdue, alert my team", "When a case is overdue, tell everyone",
                "కేసు గడువు దాటితే పర్యవేక్షణ అధికారికి తెలియజేయండి", "గడువుకు 3 రోజుల ముందు రవికి గుర్తు చేయండి", "కొత్త కేసు నమోదైతే దర్యాప్తు అధికారికి పని ఇవ్వండి")) {
            HttpResponse<String> r = describe(IO, text);
            assertThat((String) json(r, "$.outcome")).as(text + r.body()).isEqualTo("others");
            assertThat((String) json(r, "$.words")).as(text).isNotBlank();
            assertThat((Object) json(r, "$.rule")).isNull();
        }
        assertThat((String) json(describe(IO, "When a case is overdue, close the case"), "$.outcome")).isEqualTo("action");
        HttpResponse<String> dg = describe(DG, "When a case is registered, add a task for me to read the FIR");
        assertThat((List<String>) json(dg, "$.unsure[*].reason")).contains("no_tasks");
        assertThat((List<?>) json(dg, "$.rule.then")).isEmpty();
        // The AI may guess, but only from the list for own rules, and a guess about others is only a mark.
        ai.answer = List.of("{\"when\": \"due_in\", \"then\": [\"notify_supervisor\", \"notify_others\"]}");
        HttpResponse<String> guess = describe(IO, "Ping the boss when time runs short");
        assertThat((String) json(guess, "$.rule.when")).isEqualTo("due_in");
        assertThat((List<?>) json(guess, "$.rule.then")).isEmpty();
        assertThat((List<String>) json(guess, "$.unsure[*].reason")).contains("ai_guess", "only_me");
    }
}
