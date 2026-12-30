package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The dashboard and AI analytics. Expected numbers come from separate SQL that does not use the app's own query. */
class StatsTest extends RegistrationForms {
    private static final String OPEN = "lower(c.status) not in ('closed','disposed','judgement')", TYPE = "(select code from ref.case_types t where t.case_type_id=c.case_type_id)", STAGE = "(select code from ref.lifecycle_stages s where s.stage_id=c.current_stage_id)";

    private static int sql(String where) {
        return jdbc.queryForObject("select count(*) from casework.cases c where " + where, Integer.class);
    }

    private String ask(Browser browser, String question) throws Exception {
        var r = browser.post("/api/ai/analytics", "{\"question\":\"" + question + "\"}");
        assertThat(r.statusCode()).as(question + r.body()).isEqualTo(200);
        return r.body();
    }

    private static String outcome(String body) {
        return JsonPath.read(body, "$.outcome");
    }

    @Test
    void questionsInEnglishAndTeluguGiveTheNumberOfASeparateQuery() throws Exception {
        String late = OPEN + " and least((select (g.due_at at time zone 'Asia/Kolkata')::date from workflow.case_stages g where g.case_id=c.case_id and g.status='in_progress'), (select min(due_on) from workflow.escalations e where e.case_id=c.case_id and e.status='open' and e.reason_code='overdue' and e.source_key is not null)) < (now() at time zone 'Asia/Kolkata')::date";
        String registered = "(coalesce(c.registered_at,c.opened_at) at time zone 'Asia/Kolkata')", unit = "(select unit_name from org.units u where u.unit_id=c.primary_unit_id)", now = "(now() at time zone 'Asia/Kolkata')";
        Map<String, Integer> expected = new LinkedHashMap<>();
        expected.put("How many cases are pending?", sql(OPEN));
        expected.put("How many Trap cases are pending in Range A?", sql(OPEN + " and " + TYPE + "='TRAP' and " + unit + "='Demo Range A'"));
        expected.put("How many cases are overdue?", sql(late));
        expected.put("How many Discreet Enquiries are there?", sql(TYPE + "='DISCREET_ENQUIRY'"));
        expected.put("Show closed cases by case type", sql("not " + OPEN));
        expected.put("How many cases are at the investigation stage?", sql(OPEN + " and " + STAGE + "='INVESTIGATION'"));
        expected.put("How many cases were registered this year?", sql("date_trunc('year'," + registered + ")=date_trunc('year'," + now + ")"));
        expected.put("How many cases were registered last month?", sql("date_trunc('month'," + registered + ")=date_trunc('month'," + now + ")-interval '1 month'"));
        expected.put("How many cases were registered in Guntur?", sql("coalesce((select district from casework.case_registrations r where r.case_id=c.case_id), upper(split_part(" + unit + ",' ',1)))='GUNTUR'"));
        expected.put("Which officer has the most work?", sql(OPEN));
        expected.put("How many cases were escalated?", sql("exists (select 1 from workflow.escalations e where e.case_id=c.case_id)"));
        expected.put("How many cases were reassigned?", sql("exists (select 1 from casework.case_assignments a where a.case_id=c.case_id and a.status='reassigned')"));
        expected.put("ఎన్ని కేసులు పెండింగ్‌లో ఉన్నాయి?", sql(OPEN));
        expected.put("ఎన్ని ట్రాప్ కేసులు నమోదయ్యాయి?", sql(TYPE + "='TRAP'"));
        expected.put("గడువు దాటిన కేసులు ఎన్ని?", sql(late));
        expected.put("ఏ జిల్లాలో కేసులు ఎక్కువ నమోదయ్యాయి?", sql("true"));
        expected.put("రహస్య విచారణలు ఎన్ని?", sql(TYPE + "='DISCREET_ENQUIRY'"));
        Browser dg = signedInAs("demo.dg");
        List<String> wrong = new ArrayList<>();
        for (var e : expected.entrySet()) {
            String body = ask(dg, e.getKey());
            Object shown = outcome(body).equals("ok") ? JsonPath.read(body, "$.result.cases") : outcome(body);
            if (!shown.equals(e.getValue())) wrong.add(e.getKey() + " expected " + e.getValue() + ", shown " + shown);
        }
        assertThat(wrong).isEmpty();
        assertThat(ai.prompts).as("usual words are read without the AI").isEmpty();
    }

    @Test
    void everyNumberIsTheLengthOfItsList() throws Exception {
        for (String login : List.of("demo.dg", "demo.range.a", "demo.io1")) {
            Browser browser = signedInAs(login);
            for (String measure : List.of("registered", "pending", "disposed", "overdue", "stage_days", "escalated", "reassigned", "judged", "quiet"))
                for (String group : List.of("none", "month", "year", "case_type", "unit", "district", "department", "stage", "officer", "priority", "outcome", "source", "section", "evidence_type", "document_type", "task_status", "accused_department", "designation")) {
                    String figure = "{\"measure\":\"" + measure + "\",\"group\":\"" + group + "\"}", body = browser.post("/api/figures", figure).body();
                    int total = JsonPath.read(body, "$.cases");
                    assertThat(list(browser, figure, null)).as(login + figure).hasSize(total);
                    List<Map<String, Object>> rows = JsonPath.read(body, "$.rows");
                    for (var row : rows.stream().limit(2).toList()) assertThat(list(browser, figure, row.get("key") == null ? "none" : (String) row.get("key"))).as(login + figure + row).hasSize((int) row.get("cases"));
                }
        }
    }

    private List<?> list(Browser browser, String figure, String key) throws Exception {
        return json(browser.post("/api/figures/cases", "{\"figure\":" + figure + (key == null ? "" : ",\"key\":\"" + key + "\"") + "}"), "$");
    }

    @Test
    void nobodyLearnsOfADiscreetEnquiryTheyCannotOpen() throws Exception {
        Browser dg = signedInAs("demo.dg"), sp = signedInAs("demo.range.a"), other = signedInAs("demo.io2"), owner = signedInAs("demo.io1");
        String question = "How many Discreet Enquiries are there?";
        List<Browser> all = List.of(dg, sp, other, owner);
        List<Integer> before = new ArrayList<>();
        for (Browser b : all) before.add(JsonPath.read(ask(b, question), "$.result.cases"));
        String filters = "{}", seen = other.post("/api/figures/overview", filters).body(), options = other.get("/api/figures/options").body();
        json(register(signedInAs("demo.io1"), form("DISCREET_ENQUIRY", "demo.io1")), "$.caseId");
        assertThat((Integer) JsonPath.read(ask(dg, question), "$.result.cases")).isEqualTo(before.get(0) + 1);
        assertThat((Integer) JsonPath.read(ask(owner, question), "$.result.cases")).isEqualTo(before.get(3) + 1);
        assertThat((Integer) JsonPath.read(ask(other, question), "$.result.cases")).isEqualTo(before.get(2));
        assertThat(other.post("/api/figures/overview", filters).body()).isEqualTo(seen);
        assertThat(other.get("/api/figures/options").body()).isEqualTo(options);
        assertThat(signedInAs("acb.harika.020").post("/api/ai/analytics", "{\"question\":\"" + question + "\"}").statusCode()).isEqualTo(403);
    }

    @Test
    void whatCannotBeAnsweredIsSaid() throws Exception {
        Browser dg = signedInAs("demo.dg");
        assertThat(outcome(ask(dg, "How many sanctions are waiting?"))).isEqualTo("not_recorded");
        assertThat(outcome(ask(dg, "Which officer is guilty?"))).isEqualTo("judges");
        assertThat(outcome(ask(dg, "Good morning"))).isEqualTo("unclear");
        assertThat(outcome(ask(dg, "Trap or Surprise Check cases pending?"))).isEqualTo("one_type");
        assertThat(ask(dg, "How many cases are pending in Range Q?")).contains("unknown_name", "Range Q");
        assertThat(ai.prompts).isEmpty();
        assertThat(outcome(ask(dg, "Tell me something about cases"))).isEqualTo("not_understood");
        assertThat(ai.prompts).hasSize(1);
    }

    @Test
    void theAiMayOnlyChooseFromTheLists() throws Exception {
        Browser dg = signedInAs("demo.dg");
        ai.answer = List.of("{\"measure\": \"pending\", ", "\"group\": \"officer\"}");
        String guess = ask(dg, "Share of cases on each desk");
        assertThat((String) JsonPath.read(guess, "$.figure.group")).isEqualTo("OFFICER");
        assertThat(outcome(guess)).as("the person says first whether the AI is right").isEqualTo("confirm");
        assertThat(guess).doesNotContain("\"result\"");
        for (String bad : List.of("{\"measure\":\"drop table\"}", "Sorry, 42", "{\"measure\":", "{\"measure\":\"PENDING' or 1=1\"}")) {
            ai.answer = List.of(bad);
            assertThat(outcome(ask(dg, "Share of cases on each desk"))).as(bad).isEqualTo("not_understood");
        }
        ai.chatDown = true;
        assertThat(outcome(ask(dg, "Share of cases on each desk"))).isEqualTo("ai_unavailable");
        assertThat((Integer) JsonPath.read(ask(dg, "How many cases are pending?"), "$.result.cases")).isEqualTo(sql(OPEN));
        for (String bad : List.of("{}", "{\"measure\":\"secrets\"}", "{\"measure\":\"pending\",\"caseType\":\"x' or 1=1\"}", "{\"measure\":\"pending\",\"period\":\"ever\"}", "{\"measure\":\"pending\",\"unitId\":\"1\"}"))
            assertThat(dg.post("/api/figures", bad).statusCode()).as(bad).isEqualTo(400);
    }

    @Test
    void anUnknownWordOrPlaceIsNeverPassedOver() throws Exception {
        Browser dg = signedInAs("demo.dg");
        ai.answer = List.of("{\"measure\": \"disposed\", \"group\": \"year\"}");
        assertThat((String) JsonPath.read(ask(dg, "How many files did we wrap up every year?"), "$.figure.measure")).isEqualTo("DISPOSED");
        ai.chatDown = true;
        assertThat(outcome(ask(dg, "How many files did we wrap up every year?"))).isEqualTo("ai_unavailable");
        assertThat(ask(dg, "How many cases are pending in Paris?")).contains("unknown_name", "Paris");
        for (String plain : List.of("How many cases are there?", "How many Trap cases do we have in Guntur this year?", "Which district has the most cases?", "Total number of cases in October 2026"))
            assertThat(outcome(ask(dg, plain))).as(plain).isEqualTo("ok");
    }

    @Test
    void aFollowUpKeepsTheRestOfTheQuestion() throws Exception {
        Browser dg = signedInAs("demo.dg");
        String first = ask(dg, "How many Trap cases are pending in Range A?"), figure = new tools.jackson.databind.ObjectMapper().writeValueAsString(JsonPath.read(first, "$.result.figure"));
        String next = dg.post("/api/ai/analytics", "{\"question\":\"and in Range B?\",\"before\":" + figure + "}").body();
        assertThat((Integer) JsonPath.read(next, "$.result.cases")).isEqualTo(sql(OPEN + " and " + TYPE + "='TRAP' and (select unit_name from org.units u where u.unit_id=c.primary_unit_id)='Demo Range B'"));
    }

    @Test
    void aRiseIsFoundOnlyWithEnoughHistory() throws Exception {
        Browser dg = signedInAs("demo.dg");
        if (sql("c.registered_at < now() - interval '9 months'") == 0) assertThat((String) JsonPath.read(ask(dg, "Which case type is rising?"), "$.rise")).isEqualTo("short");
        Browser officer = signedInAs("demo.io1");
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 3; i++) ids.add(json(register(officer, form("SURPRISE_CHECK", "demo.io1")), "$.caseId"));
        try {
            for (String id : ids) jdbc.update("update casework.cases set registered_at=now()-interval '11 months' where case_id=?::uuid", id);
            assertThat((String) JsonPath.read(ask(dg, "Which case type is rising?"), "$.rise")).isIn("found", "none");
        } finally {
            for (String id : ids) jdbc.update("update casework.cases set registered_at=now() where case_id=?::uuid", id);
        }
    }

    @Test
    void questionsAreAuditedWithoutShowingThemToAdministrators() throws Exception {
        ask(signedInAs("demo.dg"), "How many cases are pending in Guntur?");
        assertThat(jdbc.queryForObject("select count(*) from audit.events where action='analytics' and after_data->>'question' = 'How many cases are pending in Guntur?'", Integer.class)).isPositive();
        assertThat(signedInAs("acb.harika.020").get("/api/audit").body()).doesNotContain("pending in Guntur").doesNotContain("ai_interaction");
        var csv = signedInAs("demo.dg").post("/api/figures/download", "{\"measure\":\"pending\",\"group\":\"stage\"}");
        assertThat(csv.body()).contains("stage,cases\r\n", "\"Investigation\"," + sql(OPEN + " and " + STAGE + "='INVESTIGATION'"), "Total," + sql(OPEN));
        assertThat(jdbc.queryForObject("select count(*) from audit.events where action='download_figures'", Integer.class)).isPositive();
    }

    @Test
    void theAdministratorSetsWhatIsWorthChecking() throws Exception {
        Browser admin = signedInAs("acb.harika.020");
        try {
            assertThat((Integer) json(admin.send("PUT", "/api/pattern-limits/quiet_days", "{\"value\":\"45\"}"), "$.quiet_days")).isEqualTo(45);
            for (String bad : List.of("0", "x", "1001", "")) assertThat(admin.send("PUT", "/api/pattern-limits/quiet_days", "{\"value\":\"" + bad + "\"}").statusCode()).as(bad).isEqualTo(422);
            assertThat(admin.send("PUT", "/api/pattern-limits/other", "{\"value\":\"5\"}").statusCode()).isEqualTo(404);
        } finally {
            jdbc.update("update workflow.pattern_limits set value=30 where code='quiet_days'");
        }
    }

    @Test
    void theOverviewAddsUp() throws Exception {
        String body = signedInAs("demo.dg").post("/api/figures/overview", "{}").body();
        assertThat((Integer) JsonPath.read(body, "$.pending")).isEqualTo(sql(OPEN));
        assertThat(((List<Integer>) JsonPath.<List<Integer>>read(body, "$.stages[*].cases")).stream().mapToInt(x -> x).sum()).isEqualTo(sql(OPEN));
        assertThat(((List<Integer>) JsonPath.<List<Integer>>read(body, "$.stages[*].overdue")).stream().mapToInt(x -> x).sum()).isEqualTo((int) JsonPath.<Integer>read(body, "$.overdue"));
        assertThat(((List<Integer>) JsonPath.<List<Integer>>read(body, "$.registeredByMonth[*].cases")).stream().mapToInt(x -> x).sum()).isEqualTo((int) JsonPath.<Integer>read(body, "$.registered"));
        assertThat(((List<Integer>) JsonPath.<List<Integer>>read(body, "$.districts[*].cases")).stream().mapToInt(x -> x).sum()).isEqualTo((int) JsonPath.<Integer>read(body, "$.registered"));
    }
}
