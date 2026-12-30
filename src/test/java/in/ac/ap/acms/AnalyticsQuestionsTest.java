package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Questions about every field of a case. The answers are in analytics-questions.tsv as separate SQL that does not use the app's own query. */
class AnalyticsQuestionsTest extends RegistrationForms {
    private static final tools.jackson.databind.ObjectMapper JSON = new tools.jackson.databind.ObjectMapper();

    private static String ask(Browser browser, String question, Object before) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("question", question));
        body.put("before", before);
        var r = browser.post("/api/ai/analytics", JSON.writeValueAsString(body));
        assertThat(r.statusCode()).as(question + r.body()).isEqualTo(200);
        return r.body();
    }

    /** Trap cases with known amounts, one without the amount recovered. */
    private void trap(int demanded, Integer recovered) throws Exception {
        Browser officer = signedInAs("demo.io1");
        String id = json(register(officer, form("TRAP", "demo.io1")), "$.caseId");
        jdbc.update("update casework.trap_details set amount_demanded=?, amount_recovered=? where case_id=?::uuid", demanded, recovered, id);
    }

    @Test
    void theTwentyFiveQuestionsGiveTheAnswersOfTheDatabase() throws Exception {
        trap(25000, 25000);
        trap(40000, 15000);
        trap(3000, null);
        Browser dg = signedInAs("demo.dg");
        List<String> wrong = new ArrayList<>(), lines;
        try (var file = getClass().getResourceAsStream("/analytics-questions.tsv")) {
            lines = new String(file.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
        assertThat(lines).hasSize(25);
        Object before = null;
        for (String line : lines) {
            String[] part = line.split("\t");
            String question = part[0].replaceFirst("^> ", ""), expected = sorted(jdbc.queryForObject(part[2], String.class)), body = ask(dg, question, before);
            Map<String, Object> result = JsonPath.<Map<String, Object>>read(body, "$").containsKey("result") ? JsonPath.read(body, "$.result") : null;
            if (result != null) before = result.get("figure");
            String shown = sorted(shown(part[1], body, result));
            if (!shown.equals(expected)) wrong.add(question + ": expected " + expected + ", shown " + shown);
        }
        assertThat(wrong).isEmpty();
        assertThat(ai.prompts).as("none of these needs the AI").isEmpty();
    }

    private static String shown(String kind, String body, Map<String, Object> result) {
        if (result == null) {
            String outcome = JsonPath.read(body, "$.outcome");
            List<String> choices = JsonPath.read(body, "$.choices");
            if (!outcome.equals(kind)) return outcome;
            return outcome.equals("which_amount") ? choices.size() == 9 ? "nine" : String.join(", ", choices) : JsonPath.<String>read(body, "$.name").toLowerCase();
        }
        return switch (kind) {
            case "cases" -> result.get("cases").toString();
            case "list" -> JsonPath.<Boolean>read(body, "$.list") ? result.get("cases").toString() : "not a list";
            case "value" -> plain(result.get("value"));
            default -> {
                String group = JsonPath.read(body, "$.result.figure.group");
                Map<String, String> rows = new TreeMap<>();
                for (Map<String, Object> r : JsonPath.<List<Map<String, Object>>>read(body, "$.result.rows")) {
                    String name = r.get("key") == null ? "none" : (String) r.get(List.of("DISTRICT", "MONTH").contains(group) ? "key" : "name");
                    if (kind.equals("values") ? r.get("value") != null : (int) r.get("cases") > 0) rows.put(name, kind.equals("values") ? plain(r.get("value")) : r.get("cases").toString());
                }
                yield rows.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining(", "));
            }
        };
    }

    private static String plain(Object value) {
        return value == null ? "none" : new java.math.BigDecimal(value.toString()).stripTrailingZeros().toPlainString();
    }

    private static String sorted(String rows) {
        return rows == null ? "" : Stream.of(rows.split(", ")).sorted().collect(Collectors.joining(", "));
    }

    @Test
    void whatIsNotUnderstoodShowsNoNumber() throws Exception {
        Browser dg = signedInAs("demo.dg");
        for (String question : List.of("Cases that are not overdue", "Cases except Trap", "Cases not in Guntur", "Cases registered before 2026", "Cases registered last week", "గడువు దాటని కేసులు", "Trap cases where nothing was recovered",
                "How many Trap cases have amount recovered more than demanded?", "What percentage of cases are overdue?", "Cases by complainant", "Which officers are slow?", "Cases in Guntur and Tirupati", "Pending cases by district and stage", "Explain ACB/2026/00101",
                "Which officer in Paris has the most work?", "Total amount demanded and recovered", "Cases where more than 1 officer is accused")) {
            String body = ask(dg, question, null);
            assertThat(JsonPath.<Map<String, Object>>read(body, "$")).as(question).doesNotContainKey("result");
            assertThat(JsonPath.<List<Object>>read(body, "$.close")).as(question).hasSize(3);
        }
    }

    @Test
    void amountsOfOtherKindsAreNeverAddedAndMissingOnesAreCounted() throws Exception {
        trap(1000, null);
        Browser dg = signedInAs("demo.dg");
        String choice = dg.post("/api/ai/analytics", "{\"question\":\"How much amount was received in Trap cases?\",\"amount\":\"amountRecovered\"}").body();
        assertThat(plain(JsonPath.read(choice, "$.result.value"))).isEqualTo(plain(jdbc.queryForObject("select sum(amount_recovered) from casework.trap_details", java.math.BigDecimal.class)));
        assertThat((Integer) JsonPath.read(choice, "$.result.missing.n")).isEqualTo(jdbc.queryForObject("select count(*)::int from casework.cases c join ref.case_types t using (case_type_id) left join casework.trap_details d using (case_id) where t.code='TRAP' and d.amount_recovered is null", Integer.class));
        assertThat(dg.post("/api/figures", "{\"measure\":\"registered\",\"calc\":\"total\",\"field\":\"amountDemanded\",\"caseType\":\"DA\"}").statusCode()).as("no such amount on that form").isEqualTo(400);
        for (String bad : List.of("\"calc\":\"total\",\"field\":\"summary\"", "\"calc\":\"total\"", "\"where\":[{\"field\":\"password\",\"op\":\"HAS\"}]", "\"where\":[{\"field\":\"amountDemanded\",\"op\":\"MORE\",\"value\":\"1 or 1=1\"}]", "\"on\":\"summary\""))
            assertThat(dg.post("/api/figures", "{\"measure\":\"registered\"," + bad + "}").statusCode()).as(bad).isEqualTo(400);
    }

    /** A row, a total and a condition open as many cases as they show, for everybody. */
    @Test
    void amountsAndConditionsOpenTheSameNumberOfCases() throws Exception {
        for (String login : List.of("demo.dg", "demo.range.a", "demo.io1")) {
            Browser browser = signedInAs(login);
            for (String more : List.of("\"calc\":\"total\",\"field\":\"amountDemanded\"", "\"calc\":\"average\",\"field\":\"evidenceCount\"", "\"where\":[{\"field\":\"statement\",\"op\":\"MISSING\"}]", "\"where\":[{\"field\":\"amountDemanded\",\"op\":\"AT_LEAST\",\"value\":\"5000\"}]", "\"on\":\"incidentDate\""))
                for (String group : List.of("none", "month", "district", "evidence_type")) {
                    String figure = "{\"measure\":\"registered\",\"group\":\"" + group + "\"," + more + "}", body = browser.post("/api/figures", figure).body();
                    assertThat(opened(browser, figure, null)).as(login + figure).isEqualTo((int) JsonPath.read(body, "$.cases"));
                    for (Map<String, Object> row : JsonPath.<List<Map<String, Object>>>read(body, "$.rows").stream().limit(3).toList())
                        assertThat(opened(browser, figure, row.get("key") == null ? "none" : (String) row.get("key"))).as(login + figure + row).isEqualTo(row.get("cases"));
                }
        }
    }

    private static int opened(Browser browser, String figure, String key) throws Exception {
        return JsonPath.<List<Object>>read(browser.post("/api/figures/cases", "{\"figure\":" + figure + (key == null ? "" : ",\"key\":\"" + key + "\"") + "}").body(), "$").size();
    }

    @Test
    void nobodyLearnsOfADiscreetEnquiryThroughAFieldOrAnInsight() throws Exception {
        Browser other = signedInAs("demo.io2");
        List<String> questions = List.of("Discreet Enquiries by confidentiality", "Cases by priority", "Cases with no witness statement", "Cases by district");
        List<String> before = new ArrayList<>();
        for (String q : questions) before.add(ask(other, q, null));
        String options = other.get("/api/figures/options").body();
        json(register(signedInAs("demo.io1"), form("DISCREET_ENQUIRY", "demo.io1")), "$.caseId");
        for (int i = 0; i < questions.size(); i++) assertThat(ask(other, questions.get(i), null)).as(questions.get(i)).isEqualTo(before.get(i));
        assertThat(other.get("/api/figures/options").body()).isEqualTo(options);
        assertThat(signedInAs("acb.harika.020").post("/api/figures/shown", "{\"measure\":\"pending\"}").statusCode()).isEqualTo(403);
    }

    @Test
    void whatStandsOutHasTheNumbersOfTheRows() throws Exception {
        Browser dg = signedInAs("demo.dg");
        String few = ask(dg, "Trap cases with more than ₹39,000 demanded", null), big = ask(dg, "Cases by case type", null), officers = ask(dg, "Which officer has the most work?", null);
        if ((int) JsonPath.read(few, "$.result.cases") > 0) assertThat((String) JsonPath.read(few, "$.insight[0].code")).isEqualTo("few");
        List<Integer> rows = JsonPath.read(big, "$.result.rows[*].cases");
        int most = rows.stream().mapToInt(x -> x).max().orElseThrow();
        if (JsonPath.read(big, "$.insight[0].code").equals("biggest")) {
            assertThat((Integer) JsonPath.read(big, "$.insight[0].values.n")).isEqualTo(most);
            assertThat((Integer) JsonPath.read(big, "$.insight[0].values.share")).isEqualTo((int) Math.round(most * 100.0 / (int) JsonPath.read(big, "$.result.cases")));
        } else assertThat(rows.stream().filter(x -> x == most).count()).isGreaterThan(1);
        assertThat(JsonPath.<List<String>>read(officers, "$.insight[*].code")).contains("workload");
    }

    /** The case with the highest amount, all of them if several have the same, and never a case that this user cannot open. */
    @Test
    void theHighestShowsEveryCaseWithThatAmountAndNoHiddenOne() throws Exception {
        trap(900000, null);
        trap(900000, 900000);
        Browser dg = signedInAs("demo.dg"), other = signedInAs("demo.io2");
        String tie = ask(dg, "What is the highest amount demanded?", null);
        assertThat(plain(JsonPath.read(tie, "$.result.value"))).isEqualTo(plain(jdbc.queryForObject("select max(amount_demanded) from casework.trap_details", java.math.BigDecimal.class)));
        int same = jdbc.queryForObject("select count(*)::int from casework.trap_details where amount_demanded=(select max(amount_demanded) from casework.trap_details)", Integer.class);
        assertThat(same).isGreaterThan(1);
        assertThat((Integer) JsonPath.read(tie, "$.result.cases")).isEqualTo(same);
        assertThat(opened(dg, JSON.writeValueAsString(JsonPath.read(tie, "$.result.figure")), null)).isEqualTo(same);
        assertThat((Integer) JsonPath.read(tie, "$.result.missing.n")).isPositive();

        String question = "Which case has the most evidence?", before = ask(other, question, null), id = json(register(signedInAs("demo.io1"), form("DISCREET_ENQUIRY", "demo.io1")), "$.caseId"), no = jdbc.queryForObject("select case_no from casework.cases where case_id=?::uuid", String.class, id);
        try {
            jdbc.update("insert into docs.evidence_items(case_id,evidence_no,evidence_type,description,custody_status) select ?::uuid,'HIDDEN-'||n,'document','Hidden','held' from generate_series(1,40) n", id);
            assertThat(plain(JsonPath.read(ask(dg, question, null), "$.result.value"))).isEqualTo("40");
            String after = ask(other, question, null);
            assertThat(after).isEqualTo(before);
            assertThat(other.post("/api/figures/cases", "{\"figure\":" + JSON.writeValueAsString(JsonPath.read(after, "$.result.figure")) + "}").body()).doesNotContain(no);
        } finally {
            jdbc.update("update docs.evidence_items set set_aside_at=now() where case_id=?::uuid", id);
        }
    }

    /** Complainants and witnesses are never counted, grouped, filtered or listed, and people who are accused are never ranked. */
    @Test
    void namesOfPrivatePeopleAreNotInFigures() throws Exception {
        Browser dg = signedInAs("demo.dg");
        String id = json(register(signedInAs("demo.io1"), form("TRAP", "demo.io1")), "$.caseId");
        jdbc.update("update casework.trap_details set complainant='Okapi Person', witnesses='Okapi Witness' where case_id=?::uuid", id);
        for (String question : List.of("Cases by complainant", "Trap cases with no complainant", "Cases with a complainant", "List the witnesses", "Trap cases by witness", "ఫిర్యాదుదారు లేని కేసులు"))
            assertThat((String) JsonPath.read(ask(dg, question, null), "$.outcome")).as(question).isEqualTo("private_name");
        for (String question : List.of("Which accused has the most cases?", "Cases by accused officer", "Rank the accused officers", "Top 5 accused officers", "Accused officers with the most cases"))
            assertThat(JsonPath.<String>read(ask(dg, question, null), "$.outcome")).as(question).isIn("no_ranking", "judges");
        for (String field : List.of("complainant", "witnesses"))
            for (String op : List.of("HAS", "MISSING", "IS")) assertThat(dg.post("/api/figures", "{\"measure\":\"registered\",\"where\":[{\"field\":\"" + field + "\",\"op\":\"" + op + "\",\"value\":\"Okapi\"}]}").statusCode()).isEqualTo(400);
        assertThat(dg.get("/api/figures/options").body()).doesNotContain("complainant\"").doesNotContain("Okapi");
        for (String figure : List.of("{\"measure\":\"registered\",\"caseType\":\"TRAP\"}", "{\"measure\":\"registered\",\"group\":\"case_type\"}", "{\"measure\":\"registered\",\"calc\":\"highest\",\"field\":\"amountDemanded\"}"))
            assertThat(dg.post("/api/figures/download", figure).body()).contains("Total,").doesNotContain("Okapi");
        assertThat((Integer) JsonPath.read(ask(dg, "Cases against Okapi Person", null), "$.result.cases")).as("only the accused are searched").isZero();
    }
}
