package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** Questions about the recorded details of one case. The answers are in search-questions.tsv as separate SQL that does not use the app's own query. */
class CaseQuestionsTest extends RegistrationForms {
    private static final String IO = "demo.io1";

    private String ask(String login, String question, Object... more) throws Exception {
        Map<String, Object> body = map(more);
        body.put("question", question);
        var r = signedInAs(login).post("/api/ai/search/answer", mapper.writeValueAsString(body));
        assertThat(r.statusCode()).as(question + r.body()).isEqualTo(200);
        return r.body().lines().findFirst().orElse("");
    }

    private String create(String type) throws Exception {
        return json(register(signedInAs(IO), form(type, IO)), "$.caseId");
    }

    private static String number(String id) {
        return jdbc.queryForObject("select case_no from casework.cases where case_id=?::uuid", String.class, id);
    }

    private static String shown(String body) {
        if (!JsonPath.read(body, "$.type").equals("record")) return "documents";
        String outcome = JsonPath.read(body, "$.record.outcome");
        if (!outcome.equals("record")) return outcome;
        List<Map<String, Object>> lines = JsonPath.read(body, "$.record.lines");
        return lines.stream().map(l -> l.get("field") + "=" + switch ((String) l.get("state")) {
            case "missing" -> "-";
            case "other_type" -> "other_type";
            default -> ((List<List<Map<String, String>>>) l.get("rows")).stream().map(r -> r.stream().map(p -> p.get("value")).collect(Collectors.joining(","))).collect(Collectors.joining("|"));
        }).collect(Collectors.joining("; "));
    }

    /** 5000.00 and 5000 are the same, and so are line breaks and spaces. */
    private static String same(String text) {
        return Pattern.compile("(?<=[=,|])(\\d+)(?:\\.0+|(\\.\\d*[1-9])0*)(?=$|[;,|])").matcher(String.valueOf(text).replaceAll("\\s+", " ").strip()).replaceAll(m -> m.group(1) + (m.group(2) == null ? "" : m.group(2)));
    }

    @Test
    void theFortyQuestionsGiveTheAnswersOfTheDatabase() throws Exception {
        Map<String, String> cases = new HashMap<>();
        for (String type : List.of("TRAP", "DA", "CRIMINAL_MISCONDUCT", "SURPRISE_CHECK", "REGULAR_ENQUIRY")) cases.put(type, create(type));
        String trap = cases.get("TRAP");
        jdbc.update("update casework.trap_details set witnesses='Fictional Witness One, Fictional Witness Two', trap_place='Market road', chemical_test_result='Positive' where case_id=?::uuid", trap);
        jdbc.update("insert into workflow.tasks(case_id,title,status,assigned_user_id,created_by,due_at) select ?::uuid,'Read the notes','open',user_id,user_id,now() from iam.users where login_name=?", trap, IO);
        List<String> lines, wrong = new ArrayList<>();
        try (var file = getClass().getResourceAsStream("/search-questions.tsv")) {
            lines = new String(file.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
        assertThat(lines).hasSize(40);
        for (String line : lines) {
            String question = line.split("\t")[0], sql = line.split("\t")[1];
            Matcher m = Pattern.compile("\\{(\\w+)}").matcher(question);
            if (m.find()) {
                String id = cases.get(m.group(1));
                question = question.replace(m.group(), number(id));
                sql = sql.replace("$C", "'" + id + "'::uuid");
            }
            String expected = same(jdbc.queryForObject(sql, String.class)), got = same(shown(ask("demo.dg", question)));
            if (!got.equals(expected)) wrong.add(question + ": expected " + expected + ", shown " + got);
        }
        assertThat(wrong).isEmpty();
        assertThat(ai.prompts).as("the AI writes none of these").isEmpty();
    }

    @Test
    void whatTheFormDoesNotExplainGoesToTheDocuments() throws Exception {
        String no = number(create("TRAP"));
        for (String question : List.of("What did the witness say in " + no + "?", "Why was " + no + " registered?", "Where was the money recovered in " + no + "?", "Who demanded the bribe in " + no + "?", "Which tasks are not completed in " + no + "?",
                "Was the amount recovered in " + no + " more than the amount demanded?", "What is the phone number of the complainant in " + no + "?", "marked notes recovered from the desk drawer"))
            assertThat(shown(ask("demo.dg", question))).as(question).isEqualTo("documents");
        assertThat(shown(ask("demo.dg", "What amount was demanded in " + no + "?", "documentsOnly", true))).isEqualTo("documents");
    }

    /** Days and closing dates are those of the case in the question, also when other cases have others. */
    @Test
    void daysAndDatesAreThoseOfThisCase() throws Exception {
        String open = create("TRAP"), closed = create("TRAP"), other = create("DA"), no = number(open);
        jdbc.update("update workflow.case_stages set started_at=now()-interval '9 days' where case_id=?::uuid and status='in_progress'", open);
        jdbc.update("update casework.cases set registered_at=now()-interval '12 days' where case_id=?::uuid", open);
        jdbc.update("update casework.cases set status='closed', closed_at='2026-11-20T06:00:00Z' where case_id=?::uuid", closed);
        for (String question : List.of("How long has " + no + " been in this stage?", "Days in this stage of " + no, "How many days has " + no + " been in the current stage?")) assertThat(shown(ask("demo.dg", question))).as(question).isEqualTo("stageDays=9");
        assertThat(shown(ask("demo.dg", "Days since registration of " + no))).isEqualTo("ageDays=12");
        assertThat(shown(ask("demo.dg", "Days without activity in " + no))).matches("quietDays=\\d+");
        assertThat(shown(ask("demo.dg", "When was " + no + " closed?"))).as("another case is closed").isEqualTo("closedOn=still_open");
        assertThat(shown(ask("demo.dg", "When was " + number(closed) + " closed?"))).isEqualTo("closedOn=2026-11-20");
        assertThat(shown(ask("demo.dg", "Days in this stage of " + number(closed)))).isEqualTo("stageDays=closed");
        assertThat(shown(ask("demo.dg", "Days in this stage of " + number(other)))).isEqualTo("stageDays=0");
    }

    /** Every field in the list can be asked by its name, for every case type, without an error. */
    @Test
    void everyFieldCanBeAsked() throws Exception {
        List<String> names = List.of("Case number", "Case type", "Status", "Priority", "Stage", "Source", "Summary of facts", "Registered on", "Incident date", "Incident place", "Due date", "Days overdue", "Closed on", "Outcome", "Range", "District", "Department",
                "Officer", "Supervisor", "Accused", "Accused designation", "Accused department", "Legal sections", "Amount demanded", "Amount recovered", "Opening assets", "Closing assets", "Income", "Expenditure", "Excess assets", "Percentage", "Estimated loss", "Unaccounted cash",
                "Trap date", "Trap place", "Chemical test result", "Check period", "Office checked", "Irregularities", "Order reference", "Findings", "Evidence", "Who holds the evidence", "Documents", "Tasks", "Escalations", "Reassignments", "Days in each stage", "Days in this stage",
                "Days since registration", "Days without activity", "Linked cases", "Number of accused", "Progress notes", "Complainant", "Witnesses");
        List<String> wrong = new ArrayList<>();
        for (String type : List.of("TRAP", "DA", "CRIMINAL_MISCONDUCT", "SURPRISE_CHECK", "REGULAR_ENQUIRY", "DISCREET_ENQUIRY")) {
            String no = number(create(type));
            create(type);
            for (String name : names) {
                String got = shown(ask("demo.dg", name + " of " + no));
                if (!got.contains("=")) wrong.add(type + ", " + name + ": " + got);
            }
        }
        assertThat(wrong).isEmpty();
    }

    /** Names are shown only to somebody who can open the case. For others the case looks like one that does not exist. */
    @Test
    void aCaseThatCannotBeOpenedGivesNothing() throws Exception {
        String id = create("DISCREET_ENQUIRY"), no = number(id), trap = create("TRAP"), trapNo = number(trap);
        jdbc.update("update casework.trap_details set complainant='Zebra Complainant', witnesses='Zebra Witness' where case_id=?::uuid", trap);
        assertThat(shown(ask(IO, "What is the subject of " + no + "?"))).startsWith("subject=").doesNotEndWith("-");
        assertThat(ask(IO, "Who are the complainant and the witnesses in " + trapNo + "?")).contains("Zebra Complainant", "Zebra Witness");
        for (String question : List.of("What is the subject of " + no + "?", "Explain " + no, "Who is the officer of " + no + "?", "Who are the complainant and the witnesses in " + trapNo + "?"))
            assertThat(ask("demo.io3", question)).as(question).contains("\"type\":\"passages\"").doesNotContain("Zebra").doesNotContain("\"caseNo\":\"" + no);
        assertThat(ask("demo.io3", "Who is the officer of this case?", "caseId", id)).doesNotContain(no);
        // A link to a hidden case is not shown either.
        jdbc.update("insert into casework.case_links(from_case_id,to_case_id,linked_by) select ?::uuid,?::uuid,user_id from iam.users where login_name=?", trap, id, IO);
        assertThat(shown(ask(IO, "Linked cases of " + trapNo))).contains(no);
        for (String login : List.of("demo.io3", "acb.arun.007")) assertThat(ask(login, "Linked cases of " + trapNo)).as(login).doesNotContain(no);
        assertThat(signedInAs("acb.harika.020").post("/api/ai/search/answer", "{\"question\":\"Explain " + no + "\"}").statusCode()).isEqualTo(403);
    }

    @Test
    void theAuditLogHasTheQuestionAndTheCaseButNotTheValue() throws Exception {
        String id = create("TRAP"), no = number(id);
        jdbc.update("update casework.trap_details set complainant='Quokka Complainant' where case_id=?::uuid", id);
        assertThat(ask(IO, "Who is the complainant in " + no + "?")).contains("Quokka");
        Map<String, Object> event = jdbc.queryForMap("select result, after_data::text data from audit.events where action='document_search' order by occurred_at desc limit 1");
        assertThat(event.get("result")).isEqualTo("record");
        assertThat((String) event.get("data")).contains(id, "Who is the complainant").doesNotContain("Quokka");
    }
}
