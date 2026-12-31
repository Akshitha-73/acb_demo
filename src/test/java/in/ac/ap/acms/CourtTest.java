package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The court result and the municipality of a case, and what the reports and the questions say about them. */
class CourtTest extends RegistrationForms {
    private static final String DG = "demo.dg", IO = "demo.io1", OTHER = "demo.io3", ADMIN = "acb.harika.020";

    @AfterEach
    void nothingIsRecorded() {
        jdbc.update("delete from casework.court_results");
        jdbc.update("delete from casework.case_municipalities");
    }

    private String newCase() throws Exception {
        return json(register(signedInAs(IO), form("TRAP", IO)), "$.caseId");
    }

    /** Straight to Judgement. How a case gets there is tested elsewhere. */
    private String judged() throws Exception {
        String id = newCase();
        jdbc.update("update workflow.case_stages set status = 'completed', completed_at = now() where case_id = ?::uuid and status = 'in_progress'", id);
        jdbc.update("insert into workflow.case_stages(case_id, stage_id, status, started_at, completed_at) select ?::uuid, stage_id, 'completed', now(), now() from ref.lifecycle_stages where code = 'JUDGEMENT'", id);
        jdbc.update("update casework.cases set status = 'disposed', closed_at = now(), current_stage_id = (select stage_id from ref.lifecycle_stages where code = 'JUDGEMENT') where case_id = ?::uuid", id);
        return id;
    }

    private HttpResponse<String> put(String login, String caseId, String what, Map<String, Object> body) throws Exception {
        return signedInAs(login).send("PUT", "/api/cases/" + caseId + "/" + what, mapper.writeValueAsString(body));
    }

    private String page(String login, String caseId) throws Exception {
        return signedInAs(login).get("/api/cases/" + caseId).body();
    }

    private String report(String login, String kind) throws Exception {
        return signedInAs(login).post("/api/reports/run", mapper.writeValueAsString(Map.of("kind", kind, "period", "all"))).body();
    }

    private String ask(String question) throws Exception {
        return signedInAs(DG).post("/api/ai/analytics", mapper.writeValueAsString(Map.of("question", question))).body();
    }

    @Test
    void theResultIsRecordedOnlyAfterJudgementAndAChangeNeedsAReason() throws Exception {
        String open = newCase(), id = judged();
        assertThat(put(IO, open, "court-result", Map.of("result", "convicted")).body()).contains("no_judgement_yet");
        assertThat((Boolean) JsonPath.read(page(IO, open), "$.court.canSetResult")).isFalse();
        assertThat(put(IO, id, "court-result", Map.of("result", "guilty")).statusCode()).isEqualTo(422);
        assertThat(put(IO, id, "court-result", Map.of("result", "convicted", "court", "Fictional Special Court")).statusCode()).isEqualTo(204);
        String page = page(IO, id);
        assertThat((String) JsonPath.read(page, "$.court.result.result")).isEqualTo("convicted");
        assertThat((String) JsonPath.read(page, "$.court.judgedOn")).isNotBlank();
        assertThat((Boolean) JsonPath.read(page, "$.court.canSetMunicipality")).as("a closed case").isFalse();
        assertThat(put(IO, id, "court-result", Map.of("result", "acquitted")).body()).contains("reason", "required");
        assertThat(put(IO, id, "court-result", Map.of("result", "acquitted", "reason", "Typing mistake")).statusCode()).isEqualTo(204);
        List<Map<String, Object>> audit = jdbc.queryForList("select e::text x from audit.events e where action = 'court_result' and case_id = ?::uuid order by occurred_at desc limit 1", id);
        assertThat(audit.getFirst().toString()).contains("convicted", "acquitted", "Typing mistake");
    }

    @Test
    void onlyAnEditorOfTheCaseRecordsAnything() throws Exception {
        String open = newCase(), id = judged();
        for (String login : List.of(DG, OTHER, ADMIN)) {
            assertThat(put(login, id, "court-result", Map.of("result", "convicted")).statusCode()).as(login).isIn(403, 404);
            assertThat(put(login, open, "municipality", Map.of("municipality", "GUNTUR")).statusCode()).as(login).isIn(403, 404);
        }
        assertThat(jdbc.queryForObject("select count(*) from casework.court_results", Integer.class)).isZero();
        assertThat(put(IO, open, "municipality", Map.of("municipality", "ATLANTIS")).statusCode()).isEqualTo(422);
        assertThat(put(IO, open, "municipality", Map.of("municipality", "GUNTUR")).statusCode()).isEqualTo(204);
        assertThat((String) JsonPath.read(page(IO, open), "$.court.municipality.name")).isEqualTo("Guntur");
        assertThat(put(IO, id, "municipality", Map.of("municipality", "GUNTUR")).body()).contains("case_closed");
    }

    @Test
    void theRateLeavesOutOtherResultsAndCasesWithoutOne() throws Exception {
        for (String result : List.of("convicted", "convicted", "acquitted", "other")) assertThat(put(IO, judged(), "court-result", Map.of("result", result)).statusCode()).isEqualTo(204);
        String none = judged();
        String report = report(DG, "convictions");
        List<Number> cells = JsonPath.read(report, "$.sections[0].rows[0].cells");
        assertThat(cells.subList(1, 5)).isEqualTo(List.of(2, 1, 1, 67));
        assertThat(cells.getFirst().intValue()).isGreaterThanOrEqualTo(5);
        assertThat((List<?>) JsonPath.read(report, "$.sections[*].group")).isEqualTo(List.of("NONE", "CASE_TYPE", "UNIT", "YEAR"));
        // An officer who cannot open these cases sees none of them in the numbers.
        assertThat((List<Number>) JsonPath.read(report(OTHER, "convictions"), "$.sections[0].rows[0].cells")).element(1).isEqualTo(0);
        // Reopened: the result does not count until the next judgement.
        jdbc.update("update casework.cases set status = 'investigation', closed_at = null, current_stage_id = (select stage_id from ref.lifecycle_stages where code = 'INVESTIGATION') where case_id in (select case_id from casework.court_results where result = 'acquitted')");
        assertThat((List<Number>) JsonPath.read(report(DG, "convictions"), "$.sections[0].rows[0].cells")).element(4).isEqualTo(100);
        assertThat(none).isNotBlank();
    }

    @Test
    void theMunicipalitiesWithMostCasesComeFirst() throws Exception {
        for (String place : List.of("KAKINADA", "GUNTUR", "GUNTUR")) put(IO, newCase(), "municipality", Map.of("municipality", place));
        String report = report(IO, "municipalities");
        List<String> names = JsonPath.read(report, "$.sections[0].rows[?(@.key != 'none')].name");
        assertThat(names).containsExactly("Guntur", "Kakinada");
        assertThat((List<Integer>) JsonPath.read(report, "$.sections[0].rows[?(@.name == 'Guntur')].cells[0]")).containsExactly(2);
        String list = signedInAs(IO).post("/api/reports/run", mapper.writeValueAsString(Map.of("kind", "list", "period", "all", "columns", List.of("municipality", "court_result")))).body();
        assertThat((List<String>) JsonPath.read(list, "$.cases[*].municipality")).contains("Guntur", "Kakinada");
    }

    @Test
    void questionsAboutResultsAndMunicipalities() throws Exception {
        for (String result : List.of("convicted", "acquitted", "convicted")) put(IO, judged(), "court-result", Map.of("result", result));
        for (String place : List.of("GUNTUR", "GUNTUR", "KAKINADA")) put(IO, newCase(), "municipality", Map.of("municipality", place));
        for (Map.Entry<String, Integer> q : Map.of("How many cases were convicted?", 2, "How many convictions this year?", 2, "Acquitted cases", 1, "శిక్ష పడిన కేసులు ఎన్ని?", 2, "How many cases in Guntur municipality?", 2, "Cases with a municipality", 3, "Cases ended in conviction", 2).entrySet()) {
            String answer = ask(q.getKey());
            assertThat((String) JsonPath.read(answer, "$.outcome")).as(q.getKey() + answer).isEqualTo("ok");
            assertThat((Integer) JsonPath.read(answer, "$.result.cases")).as(q.getKey()).isEqualTo(q.getValue());
        }
        for (String q : List.of("What is the conviction rate?", "conviction rate this year", "శిక్షల శాతం ఎంత?", "Judgements by court result")) {
            String answer = ask(q);
            assertThat((String) JsonPath.read(answer, "$.outcome")).as(q + answer).isEqualTo("ok");
            assertThat((List<Integer>) JsonPath.read(answer, "$.result.rows[?(@.key == 'convicted')].cases")).as(q).containsExactly(2);
        }
        String most = ask("Which municipality has the most cases?");
        assertThat((String) JsonPath.read(most, "$.result.rows[?(@.key)].name").toString()).as(most).contains("Guntur");
        // Two answers in one, and people: no number.
        for (String q : List.of("Convicted and acquitted cases", "Conviction rate by officer", "Which accused were convicted most?")) assertThat((String) JsonPath.read(ask(q), "$.outcome")).as(q).isNotEqualTo("ok");
    }
}
