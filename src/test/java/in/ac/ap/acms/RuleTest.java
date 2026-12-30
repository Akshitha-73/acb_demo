package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import in.ac.ap.acms.agents.RuleEngine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** Workflow rules: reading a description, the approval of the DG, and what a rule does and never does. */
class RuleTest extends RegistrationForms {
    private static final String DG = "demo.dg", SP = "demo.range.a", IO = "demo.io1", ADMIN = "acb.harika.020";
    private static final byte[] REPORT = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==");
    @Autowired
    RuleEngine engine;
    @Autowired
    TestClock time;

    @BeforeEach
    void theAiHasNoOpinion() {
        ai.answer = List.of("{\"when\": \"none\", \"then\": []}");
    }

    @AfterEach
    void now() {
        time.ahead = Duration.ZERO;
        jdbc.update("update ai.case_rules set is_on=false");
    }

    // ---------- Helpers ----------

    private HttpResponse<String> describe(String text) throws Exception {
        HttpResponse<String> r = signedInAs(ADMIN).post("/api/rules/describe", mapper.writeValueAsString(map("description", text)));
        assertThat(r.statusCode()).as(text + r.body()).isEqualTo(200);
        return r;
    }

    private Map<String, Object> rule(String when, Object... more) {
        Map<String, Object> rule = map("when", when);
        rule.putAll(map(more));
        rule.putIfAbsent("then", List.of(map("do", "notify_supervisor")));
        return rule;
    }

    private HttpResponse<String> save(Map<String, Object> rule) throws Exception {
        return signedInAs(ADMIN).post("/api/rules", mapper.writeValueAsString(map("name", "Test rule", "description", "typed", "rule", rule, "confirmed", true)));
    }

    private HttpResponse<String> decide(String login, String id, boolean approve, int version, String reason) throws Exception {
        return signedInAs(login).post("/api/rules/" + id + "/decision", mapper.writeValueAsString(map("approve", approve, "version", version, "reason", reason)));
    }

    private String approved(Map<String, Object> rule) throws Exception {
        HttpResponse<String> r = save(rule);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        String id = JsonPath.read(r.body(), "$.id");
        HttpResponse<String> decided = decide(DG, id, true, 1, null);
        assertThat(decided.statusCode()).as(decided.body()).isEqualTo(204);
        return id;
    }

    private String registered(String type) throws Exception {
        return json(register(signedInAs(IO), form(type, IO)), "$.caseId");
    }

    private HttpResponse<String> post(String login, String path, Object... body) throws Exception {
        return signedInAs(login).post("/api" + path, mapper.writeValueAsString(map(body)));
    }

    private List<String> bell(String login, String caseId) throws Exception {
        return JsonPath.read(signedInAs(login).get("/api/notifications").body(), "$.items[?(@.caseId=='" + caseId + "')].code");
    }

    private List<String> results(String rule, String caseId) throws Exception {
        List<Map<String, Object>> found = JsonPath.read(signedInAs(DG).get("/api/rules/" + rule + "/runs").body(), "$[?(@.caseId=='" + caseId + "')].results[*]");
        return found.stream().map(r -> r.get("do") + ":" + r.get("result") + (r.get("reason") == null ? "" : ":" + r.get("reason"))).toList();
    }

    private boolean on(String rule) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select is_on from ai.case_rules where rule_id=?::uuid", Boolean.class, rule));
    }

    private static LocalDate today() {
        return LocalDate.now(ZoneId.of("Asia/Kolkata"));
    }

    // ---------- The description ----------

    @Test
    void theUsualWordsInBothLanguagesBecomeTheForm() throws Exception {
        json201(signedInAs(ADMIN).post("/api/agents", mapper.writeValueAsString(map("name", "Morning watch", "description", "typed", "job", map("check", "pending"), "timing", map("every", "manual"), "confirmed", true))));
        String[][] texts = {
                {"When a case is overdue by 3 days, tell the supervisor", "when=overdue days=3 | notify_supervisor", ""},
                {"When a new Trap case is registered, tell the officer and add a task to collect the FIR within 2 days", "when=case_registered caseType=TRAP | add_task(Collect the FIR, 2); notify_officer", ""},
                {"When evidence is added at Investigation, notify the supervisor", "when=evidence_added stage=INVESTIGATION | notify_supervisor", ""},
                {"When a document is approved, tell the officer", "when=document_approved | notify_officer", ""},
                {"If closure is requested, inform the supervisor", "when=closure_requested | notify_supervisor", ""},
                {"When a case moves to Investigation, add a task \"Prepare the plan\"", "when=stage_changed stage=INVESTIGATION | add_task(Prepare the plan, 3)", "then:0:dueDays:not_said"},
                {"కేసు గడువు 3 రోజులు దాటితే పర్యవేక్షణ అధికారికి తెలియజేయండి", "when=overdue days=3 | notify_supervisor", ""},
                {"కొత్త ట్రాప్ కేసు నమోదైతే దర్యాప్తు అధికారికి తెలియజేయండి", "when=case_registered caseType=TRAP | notify_officer", ""},
                {"దర్యాప్తు దశలో సాక్ష్యం చేర్చినప్పుడు పర్యవేక్షణ అధికారికి తెలియజేయండి", "when=evidence_added stage=INVESTIGATION | notify_supervisor", ""},
                {"సాక్ష్యం చేర్చినప్పుడు దర్యాప్తు అధికారి కోసం Morning watch ఏజెంట్‌ను నడపండి", "when=evidence_added | run_agent", ""},
                {"When a case is overdue, tell the officer and the supervisor", "when=overdue days=1 | notify_officer; notify_supervisor", ""},
                {"When a case is registered in Hyderabad, tell the officer", "when=case_registered | notify_officer", "district:not_on_list"},
                {"When evidence is added, tell the journalist", "when=evidence_added | ", "then:whom"},
                {"When a case is registered, run the agent Night Watch for the officer", "when=case_registered | run_agent", "then:0:agentId:not_on_list"},
                {"When something goes wrong, do something about it", " | ", "description:not_used,then:not_said"}};
        List<String> wrong = new ArrayList<>();
        for (String[] x : texts) {
            HttpResponse<String> r = describe(x[0]);
            Map<String, Object> rule = json(r, "$.rule");
            List<Map<String, Object>> then = (List<Map<String, Object>>) rule.remove("then"), unsure = json(r, "$.unsure");
            String read = String.join(" ", rule.entrySet().stream().map(Object::toString).toList()) + " | " + String.join("; ", then.stream().map(a -> a.get("do") + (a.containsKey("title") ? "(" + a.get("title") + ", " + a.get("dueDays") + ")" : "")).toList());
            String marks = String.join(",", unsure.stream().map(u -> u.get("field") + ":" + u.get("reason")).sorted().toList());
            if (!read.equals(x[1]) || !marks.equals(x[2])) wrong.add(x[0] + " -> " + read + " " + unsure);
        }
        assertThat(wrong).isEmpty();
        assertThat((String) json(describe("When something goes wrong, do something about it"), "$.outcome")).isEqualTo("unclear");
        assertThat(ai.lastPrompt).as("the AI sees the description only").isEqualTo("Rule: When something goes wrong, do something about it");
    }

    @Test
    void whatNoRuleMayDoIsRefused() throws Exception {
        for (String text : List.of("When a case is overdue by 30 days, close the case", "When a case is registered, assign demo.io1", "When a document is submitted, approve it", "When evidence is added, move the case to Prosecution", "When a case is registered, tell the officer and then change the stage", "If a case is overdue, email the complainant", "కేసు గడువు దాటితే కేసును మూసివేయండి", "కొత్త కేసు నమోదైతే అధికారిని కేటాయించండి")) {
            HttpResponse<String> r = describe(text);
            assertThat((String) json(r, "$.outcome")).as(text + r.body()).isEqualTo("action");
            assertThat((String) json(r, "$.words")).isNotBlank();
            assertThat((Object) json(r, "$.rule")).isNull();
        }
        assertThat(ai.prompts).isEmpty();
        assertThat((String) json(describe("When a case is registered, assign a task to check the FIR"), "$.outcome")).isEqualTo("ok");
    }

    @Test
    void theAiCanOnlyAnswerFromTheListAndItsGuessIsMarked() throws Exception {
        ai.answer = List.of("{\"when\": \"evidence_added\", \"then\": [\"notify_officer\", \"close_case\"]}");
        HttpResponse<String> guessed = describe("If proof arrives, somebody should know");
        assertThat((String) json(guessed, "$.rule.when")).isEqualTo("evidence_added");
        assertThat((List<String>) json(guessed, "$.rule.then[*].do")).containsExactly("notify_officer");
        assertThat((List<String>) json(guessed, "$.unsure[?(@.reason=='ai_guess')].field")).containsExactly("when", "then:0:do");
        assertThat((List<String>) json(describe("When a case is overdue, tell the officer"), "$.unsure[*].reason")).containsExactly("ai_differs");
        for (String answer : List.of("{\"when\": \"close_case\", \"then\": \"assign\"}", "Sure, done!", "{\"when\": [1]}", "")) {
            ai.answer = List.of(answer);
            assertThat((String) json(describe("Handle the strange files"), "$.outcome")).as(answer).isEqualTo("unclear");
        }
        ai.chatDown = true;
        HttpResponse<String> off = describe("When a case is overdue by 3 days, tell the supervisor");
        assertThat((Boolean) json(off, "$.ai")).isFalse();
        assertThat((String) json(off, "$.outcome")).isEqualTo("ok");
        assertThat(signedInAs(ADMIN).post("/api/rules/describe", "{\"description\":\" \"}").statusCode()).isEqualTo(400);
    }

    // ---------- The form and the decision ----------

    @Test
    void onlyAConfirmedFormFromTheListsIsSaved() throws Exception {
        Map<String, Object> officer = map("do", "notify_officer"), task = map("do", "add_task", "title", "Do it", "dueDays", 2);
        Map<Map<String, Object>, String> wrong = new LinkedHashMap<>();
        wrong.put(rule("case_deleted"), "when");
        wrong.put(rule("overdue"), "days");
        wrong.put(rule("overdue", "days", 0), "days");
        wrong.put(rule("case_registered", "stage", "X' or '1'='1"), "stage");
        wrong.put(rule("case_registered", "officerId", UUID.randomUUID().toString()), "officerId");
        wrong.put(rule("case_registered", "then", List.of()), "then");
        wrong.put(rule("case_registered", "then", List.of(officer, map("do", "notify_supervisor"), task, map("do", "add_task", "title", "Other", "dueDays", 2))), "then");
        wrong.put(rule("case_registered", "then", List.of(officer, officer)), "then:1:do");
        for (String forbidden : List.of("close_case", "assign_officer", "change_stage", "approve")) wrong.put(rule("case_registered", "then", List.of(map("do", forbidden))), "then:0:do");
        wrong.put(rule("case_registered", "then", List.of(map("do", "add_task", "dueDays", 2))), "then:0:title");
        wrong.put(rule("case_registered", "then", List.of(map("do", "add_task", "title", "Do it"))), "then:0:dueDays");
        wrong.put(rule("closure_requested", "then", List.of(task)), "then:0:do");
        wrong.put(rule("case_registered", "then", List.of(map("do", "run_agent", "agentId", UUID.randomUUID().toString(), "who", "officer"))), "then:0:agentId");
        for (var x : wrong.entrySet()) {
            HttpResponse<String> r = save(x.getKey());
            assertThat(r.statusCode()).as(x.getKey() + r.body()).isEqualTo(422);
            assertThat(((Map<String, String>) JsonPath.read(r.body(), "$.errors")).keySet()).as(x.getKey().toString()).containsExactly(x.getValue());
        }
        HttpResponse<String> r = signedInAs(ADMIN).post("/api/rules", mapper.writeValueAsString(map("name", "A", "rule", rule("case_registered"))));
        assertThat((Map<String, String>) JsonPath.read(r.body(), "$.errors")).containsExactly(Map.entry("confirmed", "agent_confirm"));
    }

    @Test
    void aRuleIsOffUntilTheDgApprovesAndAgainAfterEveryChange() throws Exception {
        Browser admin = signedInAs(ADMIN);
        String id = json201(save(rule("case_registered")));
        assertThat(on(id)).isFalse();
        assertThat((List<String>) JsonPath.read(signedInAs(DG).get("/api/notifications").body(), "$.items[?(@.code=='RULE_WAITING')].code")).isNotEmpty();
        assertThat(admin.send("PUT", "/api/rules/" + id + "/on", "{\"on\":true}").body()).contains("rule_not_approved");
        for (String login : List.of(ADMIN, SP, IO)) assertThat(decide(login, id, true, 1, null).statusCode()).as(login).isEqualTo(403);
        assertThat(decide(DG, id, false, 1, " ").statusCode()).as("sending back needs a reason").isEqualTo(422);
        assertThat(decide(DG, id, false, 1, "Only for Trap cases").statusCode()).isEqualTo(204);
        assertThat(on(id)).isFalse();
        assertThat((List<String>) json(admin.get("/api/rules/setup"), "$.rules[?(@.id=='" + id + "')].decisions[0].reason")).containsExactly("Only for Trap cases");

        String changed = mapper.writeValueAsString(map("name", "Test rule", "rule", rule("case_registered", "caseType", "TRAP"), "confirmed", true));
        assertThat(admin.send("PUT", "/api/rules/" + id, changed).statusCode()).isEqualTo(200);
        assertThat(decide(DG, id, true, 1, null).statusCode()).as("the version seen before the change").isEqualTo(409);
        assertThat(decide(DG, id, true, 2, null).statusCode()).isEqualTo(204);
        assertThat(on(id)).isTrue();
        assertThat(admin.send("PUT", "/api/rules/" + id + "/on", "{\"on\":false}").statusCode()).isEqualTo(204);
        assertThat(on(id)).isFalse();
        assertThat(admin.send("PUT", "/api/rules/" + id + "/on", "{\"on\":true}").statusCode()).isEqualTo(204);
        assertThat(signedInAs(DG).send("PUT", "/api/rules/" + id + "/director-on", "{\"on\":false}").statusCode()).isEqualTo(204);
        assertThat(on(id)).isFalse();
        admin.send("PUT", "/api/rules/" + id + "/on", "{\"on\":true}");
        admin.send("PUT", "/api/rules/" + id, changed);
        assertThat(on(id)).as("off after a change").isFalse();
        assertThat(jdbc.queryForList("select distinct action from audit.events where resource_id=?::uuid", String.class, id)).contains("create", "update", "approve_rule", "return_rule", "rule_on", "rule_off");
    }

    private static String json201(HttpResponse<String> r) {
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return JsonPath.read(r.body(), "$.id");
    }

    @Test
    void theDgSeesTheMatchesAndTheAdministratorNeverSeesACase() throws Exception {
        String caseId = registered("TRAP"), caseNo = jdbc.queryForObject("select case_no from casework.cases where case_id=?::uuid", String.class, caseId);
        String id = json201(save(rule("case_registered", "caseType", "TRAP")));
        HttpResponse<String> preview = signedInAs(DG).get("/api/rules/" + id + "/preview");
        assertThat((Integer) json(preview, "$.count")).isEqualTo(count("select count(*) from workflow.events e join casework.cases c using (case_id) join ref.case_types t using (case_type_id) where e.event_type='case_registered' and t.code='TRAP' and e.occurred_at > now() - interval '30 days'"));
        assertThat(preview.body()).contains(caseNo);
        assertThat(count("select count(*) from ai.rule_runs where rule_id=?::uuid", id)).as("looking does nothing").isZero();
        String late = json201(save(rule("overdue", "days", 1)));
        assertThat((Integer) json(signedInAs(DG).get("/api/rules/" + late + "/preview"), "$.count")).isNotNegative();

        decide(DG, id, true, 1, null);
        String next = registered("TRAP"), nextNo = jdbc.queryForObject("select case_no from casework.cases where case_id=?::uuid", String.class, next);
        engine.runAll();
        assertThat(signedInAs(DG).get("/api/rules/" + id + "/runs").body()).contains(nextNo);
        Browser admin = signedInAs(ADMIN);
        String setup = admin.get("/api/rules/setup").body();
        assertThat(setup).contains("\"status\":\"done\"").doesNotContain(nextNo, next, caseNo, caseId, "count");
        assertThat(admin.get("/api/audit").body()).doesNotContain(nextNo, next);
        for (String path : List.of("", "/" + id + "/preview", "/" + id + "/runs")) for (String login : List.of(ADMIN, SP, IO)) assertThat(signedInAs(login).get("/api/rules" + path).statusCode()).as(login + path).isEqualTo(403);
        for (String login : List.of(DG, SP, IO)) assertThat(signedInAs(login).get("/api/rules/setup").statusCode()).as(login).isEqualTo(403);
    }

    // ---------- Running ----------

    @Test
    void anEventRunsARuleOnceAndOnlyNewEventsCount() throws Exception {
        String before = registered("DA");
        String id = approved(rule("case_registered", "caseType", "DA", "then", List.of(map("do", "notify_officer"), map("do", "notify_supervisor"))));
        String after = registered("DA"), other = registered("TRAP");
        for (int i = 0; i < 3; i++) engine.runAll();
        assertThat(results(id, after)).as("the officer registered it themselves").containsExactly("notify_officer:skipped:own_action", "notify_supervisor:done");
        assertThat(bell(SP, after)).containsOnlyOnce("RULE");
        for (String none : List.of(before, other)) assertThat(bell(SP, none)).doesNotContain("RULE");
        assertThat(count("select count(*) from ai.rule_runs where rule_id=?::uuid", id)).isEqualTo(1);
        // Off, and on again: what happened in between is not made up for.
        signedInAs(ADMIN).send("PUT", "/api/rules/" + id + "/on", "{\"on\":false}");
        String between = registered("DA");
        engine.runAll();
        signedInAs(ADMIN).send("PUT", "/api/rules/" + id + "/on", "{\"on\":true}");
        engine.runAll();
        assertThat(bell(SP, between)).doesNotContain("RULE");
    }

    @Test
    void aTaskWaitsForTheOfficerAndNothingElseOfTheCaseChanges() throws Exception {
        String id = approved(rule("case_registered", "caseType", "TRAP", "then", List.of(map("do", "add_task", "title", "Read the FIR", "dueDays", 4))));
        String caseId = registered("TRAP");
        engine.runAll();
        assertThat(results(id, caseId)).containsExactly("add_task:waiting:not_confirmed");
        String state = "select status || coalesce(current_stage_id::text, '') || (select count(*) from casework.case_assignments a where a.case_id=c.case_id) from casework.cases c where case_id=?::uuid";
        readyToMove(caseId);
        String before = jdbc.queryForObject(state, String.class, caseId);
        engine.runAll();
        engine.runAll();
        assertThat(results(id, caseId)).containsExactly("add_task:done");
        assertThat(jdbc.queryForObject(state, String.class, caseId)).isEqualTo(before);
        assertThat(jdbc.queryForList("select title || ' ' || (due_at at time zone 'Asia/Kolkata')::date || ' ' || assigned_user_id from workflow.tasks where case_id=?::uuid and title='Read the FIR'", String.class, caseId)).containsExactly("Read the FIR " + today().plusDays(4) + " " + userId(IO));
        assertThat(bell(IO, caseId)).contains("TASK_NEW");
    }

    @Test
    void anOldLateCaseStaysQuietAndTheAppIsNotRepeated() throws Exception {
        String old = readyToMove(registered("CRIMINAL_MISCONDUCT")), fresh = readyToMove(registered("CRIMINAL_MISCONDUCT"));
        jdbc.update("update workflow.case_stages set due_at = now() - interval '9 days' where case_id=?::uuid and status='in_progress'", old);
        jdbc.update("update workflow.case_stages set due_at = now() + interval '30 days' where case_id=?::uuid and status='in_progress'", fresh);
        String first = approved(rule("overdue", "days", 1, "caseType", "CRIMINAL_MISCONDUCT")), third = approved(rule("overdue", "days", 3, "caseType", "CRIMINAL_MISCONDUCT"));
        engine.runAll();
        assertThat(count("select count(*) from ai.rule_runs where rule_id in (?::uuid, ?::uuid)", first, third)).isZero();
        time.ahead = Duration.ofDays(31);
        engine.runAll();
        assertThat(results(first, fresh)).as("ACMS tells them on the same day").containsExactly("notify_supervisor:skipped:already_sent");
        assertThat(results(third, fresh)).isEmpty();
        time.ahead = Duration.ofDays(33);
        engine.runAll();
        engine.runAll();
        assertThat(results(third, fresh)).as("a later reminder is new").containsExactly("notify_supervisor:done");
        assertThat(bell(SP, fresh)).containsOnlyOnce("RULE");
        assertThat(count("select count(*) from ai.rule_runs where case_id=?::uuid and rule_id in (?::uuid, ?::uuid)", old, first, third)).isZero();
    }

    @Test
    void evidenceStagesAndClosureStartRulesButRulesNeverStartRules() throws Exception {
        List<Map<String, Object>> both = List.of(map("do", "notify_supervisor"), map("do", "add_task", "title", "Follow up", "dueDays", 1));
        List<String> rules = new ArrayList<>();
        for (String when : List.of("evidence_added", "stage_changed", "overdue")) rules.add(approved(rule(when, "days", 1, "caseType", "REGULAR_ENQUIRY", "then", both)));
        String closing = approved(rule("closure_requested", "caseType", "REGULAR_ENQUIRY"));
        String caseId = readyToMove(registered("REGULAR_ENQUIRY"));
        String type = jdbc.queryForObject("select code from ref.lookup_values where lookup_type='evidence_type' and is_active order by sort_order limit 1", String.class);
        json(signedInAs(IO).upload("/api/cases/" + caseId + "/evidence", Map.of("type", type, "description", "Fictional register", "collectedOn", today().toString(), "collectedPlace", "Sample office", "collectedBy", userId(IO).toString(), "location", "Safe 1"), null, null), "$.id");
        String stage = "select s.code from casework.cases c join ref.lifecycle_stages s on s.stage_id=c.current_stage_id where c.case_id=?::uuid";
        String from = jdbc.queryForObject(stage, String.class, caseId);
        assertThat(post(IO, "/cases/" + caseId + "/stage", "move", "forward", "from", from, "date", today().toString(), "note", "Fictional note").statusCode()).isEqualTo(200);
        engine.runAll();
        assertThat(results(rules.get(0), caseId)).containsExactly("notify_supervisor:done", "add_task:done");
        assertThat(results(rules.get(1), caseId)).containsExactly("notify_supervisor:done", "add_task:done");
        // The tasks of the rules become late. That alone never makes the case overdue for a rule.
        time.ahead = Duration.ofDays(5);
        for (int i = 0; i < 4; i++) engine.runAll();
        assertThat(count("select count(*) from ai.rule_runs where case_id=?::uuid", caseId)).isEqualTo(2);
        assertThat(count("select count(*) from workflow.tasks where case_id=?::uuid and title='Follow up'", caseId)).isEqualTo(2);
        time.ahead = Duration.ZERO;

        while (!jdbc.queryForObject(stage, String.class, caseId).equals("INVESTIGATION")) post(IO, "/cases/" + caseId + "/stage", "move", "forward", "from", jdbc.queryForObject(stage, String.class, caseId), "date", today().toString(), "note", "Fictional note");
        jdbc.update("update workflow.tasks set status='completed' where case_id=?::uuid", caseId);
        HttpResponse<String> asked = signedInAs(IO).upload("/api/cases/" + caseId + "/closure", Map.of("outcome", "no_action", "summary", "Fictional final summary"), "report.png", HttpRequest.BodyPublishers.ofByteArray(REPORT));
        assertThat(asked.statusCode()).as(asked.body()).isEqualTo(204);
        engine.runAll();
        assertThat(results(closing, caseId)).as("ACMS has told the supervisor").containsExactly("notify_supervisor:skipped:already_sent");
    }

    @Test
    void newsAboutADiscreetEnquiryRevealsNothing() throws Exception {
        String id = approved(rule("case_registered", "caseType", "DISCREET_ENQUIRY", "then", List.of(map("do", "notify_supervisor"), map("do", "add_task", "title", "Check the register", "dueDays", 2))));
        String caseId = registered("DISCREET_ENQUIRY");
        engine.runAll();
        assertThat(results(id, caseId)).contains("notify_supervisor:done");
        List<Map<String, Object>> items = JsonPath.read(signedInAs(SP).get("/api/notifications").body(), "$.items[?(@.caseId=='" + caseId + "')]");
        assertThat(items).isNotEmpty().allSatisfy(i -> {
            assertThat(i.get("code")).isEqualTo("CASE_UPDATE");
            assertThat(i.get("rule")).isNull();
            assertThat(i.get("ruleWhen")).isNull();
        });
        for (String login : List.of("demo.io2", "demo.io3", "acb.ravi.003")) assertThat(signedInAs(login).get("/api/notifications").body()).as(login).doesNotContain(caseId);
        assertThat(count("select count(*) from iam.notifications where case_id=?::uuid and (title || body) ~* 'discreet|test rule|secretword'", caseId)).isZero();
    }

    @Test
    void aRuleThatFitsTooManyCasesStopsItselfBeforeDoingAnything() throws Exception {
        String id = approved(rule("case_registered", "caseType", "SURPRISE_CHECK"));
        String sample = registered("SURPRISE_CHECK");
        jdbc.update("insert into workflow.events(case_id, event_type, occurred_at) select ?::uuid, 'case_registered', now() from generate_series(1, 20)", sample);
        engine.runAll();
        assertThat(on(id)).isFalse();
        assertThat(count("select count(*) from ai.rule_runs where rule_id=?::uuid", id)).isZero();
        assertThat((List<String>) JsonPath.read(signedInAs(DG).get("/api/notifications").body(), "$.items[?(@.code=='RULE_PAUSED')].code")).isNotEmpty();
        assertThat(signedInAs(ADMIN).send("PUT", "/api/rules/" + id + "/on", "{\"on\":true}").body()).contains("rule_paused");
        assertThat(signedInAs(DG).send("PUT", "/api/rules/" + id + "/director-on", "{\"on\":true}").statusCode()).isEqualTo(204);
        engine.runAll();
        assertThat(on(id)).as("only new events count again").isTrue();
        assertThat(count("select count(*) from ai.rule_runs where rule_id=?::uuid", id)).isZero();
    }

    @Test
    void anAgentRunsWithTheAccessOfThePersonAndOnceInAnHour() throws Exception {
        String agent = json201(signedInAs(ADMIN).post("/api/agents", mapper.writeValueAsString(map("name", "Pending list", "description", "typed", "job", map("check", "pending"), "timing", map("every", "manual"), "confirmed", true))));
        String id = approved(rule("case_registered", "caseType", "TRAP", "then", List.of(map("do", "run_agent", "agentId", agent, "who", "officer"))));
        String first = registered("TRAP"), second = registered("TRAP");
        engine.runAll();
        assertThat(List.of(results(id, first), results(id, second))).containsExactlyInAnyOrder(List.of("run_agent:done"), List.of("run_agent:skipped:just_ran"));
        assertThat(jdbc.queryForList("select user_id from ai.agent_runs where case_agent_id=?::uuid", UUID.class, agent)).containsExactly(userId(IO));
        assertThat((List<String>) JsonPath.read(signedInAs(IO).get("/api/notifications").body(), "$.items[?(@.code=='AGENT_READY')].code")).isNotEmpty();
    }
}
