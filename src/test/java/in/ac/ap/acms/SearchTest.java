package in.ac.ap.acms;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class SearchTest extends ApiTest {
    private static final String NOTHING_FOUND = "No matching information found in documents you can access.";

    @BeforeEach
    void index() throws Exception {
        indexDocuments();
    }

    private HttpResponse<String> search(String login, String question, String extraJson) throws Exception {
        return signedInAs(login).post("/api/ai/search", "{\"question\":\"" + question + "\"" + extraJson + "}");
    }

    private List<String> cases(String login, String question, String extraJson) throws Exception {
        return json(search(login, question, extraJson), "$.results[*].caseNo");
    }

    @Test
    void findsThePassageAndHighlightsIt() throws Exception {
        HttpResponse<String> r = search("demo.dg", "marked notes recovered from the desk drawer", "");
        assertThat((String) json(r, "$.results[0].title")).isEqualTo("Trap proceedings");
        assertThat((String) json(r, "$.results[0].highlighted")).contains("\u0001drawer\u0002");
        assertThat((String) json(r, "$.results[0].text")).contains("drawer").doesNotContain("\u0001");
    }

    @Test
    void exactCaseNumberComesFirst() throws Exception {
        assertThat(cases("demo.dg", "What is in ACB/2026/00057?", "").getFirst()).isEqualTo("ACB/2026/00057");
        assertThat(cases("demo.dg", "demo-012 permit bribe complaint", "").getFirst()).isEqualTo("DEMO-012");
    }

    @Test
    void personNameComesFirst() throws Exception {
        String name = jdbc.queryForObject("select person_name from casework.case_parties join casework.cases using(case_id) where case_no='ACB/2026/00022' limit 1", String.class);
        assertThat(cases("demo.dg", "Which file mentions " + name + "?", "").getFirst()).isEqualTo("ACB/2026/00022");
    }

    @Test
    void userNeverSeesAnotherAreasDocuments() throws Exception {
        String question = "marked notes recovered from the desk drawer";
        assertThat(cases("demo.io1", question, "")).contains("DEMO-014");
        for (String login : List.of("demo.io3", "acb.arun.007", "acb.rajesh.009", "acb.harika.020"))
            assertThat(search(login, question, "").body()).as(login).doesNotContain("DEMO-014").doesNotContain("drawer");
    }

    @Test
    void askingAboutABlockedCaseLooksLikeAMissingCase() throws Exception {
        HttpResponse<String> blocked = search("demo.io3", "Assets and income in DEMO-014", "");
        HttpResponse<String> missing = search("demo.io3", "Assets and income in DEMO-999", "");
        assertThat((List<?>) json(blocked, "$.results")).isEmpty();
        assertThat((String) json(blocked, "$.message")).isEqualTo(NOTHING_FOUND);
        assertThat(blocked.body()).isEqualTo(missing.body());
    }

    @Test
    void reassigningACaseChangesSearchWithoutReindexing() throws Exception {
        String question = "marked notes recovered from the desk drawer";
        String move = "update casework.case_assignments set user_id=? where case_id=? and user_id=?";
        UUID caseId = UUID.fromString(caseId("DEMO-014"));
        jdbc.update(move, userId("demo.io3"), caseId, userId("demo.io1"));
        try {
            assertThat(cases("demo.io1", question, "")).doesNotContain("DEMO-014");
            assertThat(cases("demo.io3", question, "")).contains("DEMO-014");
        } finally {
            jdbc.update(move, userId("demo.io1"), caseId, userId("demo.io3"));
        }
    }

    @Test
    void unrelatedQuestionFindsNothing() throws Exception {
        HttpResponse<String> r = search("demo.dg", "biryani recipe", "");
        assertThat((List<?>) json(r, "$.results")).isEmpty();
        assertThat((String) json(r, "$.message")).isEqualTo(NOTHING_FOUND);
    }

    @Test
    void keywordSearchWorksWhenAiIsDownInEnglishAndTelugu() throws Exception {
        ai.down = true;
        HttpResponse<String> english = search("demo.dg", "marked notes drawer", "");
        assertThat((Boolean) json(english, "$.aiAvailable")).isFalse();
        assertThat((String) json(english, "$.message")).contains("not available");
        assertThat((String) json(english, "$.results[0].title")).isEqualTo("Trap proceedings");
        // "clerk" with a different ending from the one in the document
        HttpResponse<String> telugu = search("demo.dg", "గుమస్తాకు", "");
        assertThat((String) json(telugu, "$.results[0].title")).isEqualTo("Witness 4 statement");
        assertThat((String) json(telugu, "$.results[0].highlighted")).contains("\u0001");
    }

    @Test
    void nearDuplicatesAreGrouped() throws Exception {
        HttpResponse<String> r = search("demo.dg", "fictional text concerning procurement and public service records", "");
        List<String> texts = json(r, "$.results[*].text");
        assertThat(texts.stream().filter(t -> t.startsWith("Fictional extracted text"))).hasSize(1);
        assertThat((Integer) json(r, "$.results[0].similarCount")).isEqualTo(99);
        assertThat((List<?>) json(r, "$.results[0].similarDocuments")).hasSize(20);
    }

    @Test
    void filtersNarrowTheResults() throws Exception {
        String question = "fictional text concerning procurement and public service records";
        Map<String, Object> target = jdbc.queryForMap("select c.case_no, t.code type, t.name type_name, s.code stage, c.primary_unit_id::text unit, (c.registered_at at time zone 'Asia/Kolkata')::date::text registered "
                + "from casework.cases c join ref.case_types t using(case_type_id) join ref.lifecycle_stages s on s.stage_id=c.current_stage_id where c.case_no='ACB/2026/00033'");
        assertThat((List<String>) json(search("demo.dg", question, ",\"caseType\":\"" + target.get("type") + "\""), "$.results[*].caseType")).isNotEmpty().containsOnly((String) target.get("type_name"));
        String all = ",\"caseType\":\"" + target.get("type") + "\",\"stage\":\"" + target.get("stage") + "\",\"unitId\":\"" + target.get("unit")
                + "\",\"from\":\"" + target.get("registered") + "\",\"to\":\"" + target.get("registered") + "\"";
        assertThat(cases("demo.dg", question, all)).containsExactly("ACB/2026/00033");
        assertThat(cases("demo.dg", question, ",\"to\":\"2001-01-01\"")).isEmpty();
        assertThat(cases("demo.dg", question, ",\"caseType\":\"NOT_A_TYPE\"")).isEmpty();
    }

    private static String inDocument(String id) {
        return ",\"documentId\":\"" + id + "\"";
    }

    @Test
    void askingAboutOneDocumentNeverReturnsAnother() throws Exception {
        String notes = "marked notes recovered from the desk drawer of the office assistant";
        assertThat((List<String>) json(search("demo.dg", notes, ""), "$.results[*].title")).contains("Trap proceedings").hasSizeGreaterThan(1);
        assertThat((List<String>) json(search("demo.dg", notes, inDocument(trapProceedings())), "$.results[*].title")).isNotEmpty().containsOnly("Trap proceedings");
        // One of 100 near-identical documents must be found itself, not hidden behind another one.
        String copy = documentId("ACB/2026/00033");
        assertThat((List<String>) json(search("demo.dg", "fictional text concerning procurement and public service records", inDocument(copy)), "$.results[*].documentId")).containsExactly(copy);
        assertThat(jdbc.queryForObject("select after_data->'filters'->>'documentId' from audit.events where action='document_search' order by occurred_at desc limit 1", String.class)).isEqualTo(copy);
    }

    @Test
    void askingAboutABlockedDocumentLooksLikeAMissingOne() throws Exception {
        String notes = "marked notes recovered from the desk drawer";
        assertThat(search("acb.harika.020", notes, inDocument(trapProceedings())).statusCode()).isEqualTo(403);
        for (String login : List.of("demo.io3", "acb.arun.007", "acb.rajesh.009")) {
            HttpResponse<String> blocked = search(login, notes, inDocument(trapProceedings()));
            assertThat((List<?>) json(blocked, "$.results")).as(login).isEmpty();
            assertThat((String) json(blocked, "$.message")).isEqualTo(NOTHING_FOUND);
            assertThat(blocked.body()).isEqualTo(search(login, notes, inDocument(UNKNOWN_ID)).body());
            HttpResponse<String> answer = signedInAs(login).post("/api/ai/search/answer", "{\"question\":\"" + notes + "\"" + inDocument(trapProceedings()) + "}");
            assertThat(answer.body()).as(login).contains(NOTHING_FOUND).doesNotContain("drawer").doesNotContain("DEMO-014");
        }
        assertThat(search("demo.dg", notes, ",\"documentId\":\"not-an-id\"").statusCode()).isEqualTo(400);
    }

    @Test
    void filterChoicesShowOnlyTheUsersOwnCases() throws Exception {
        List<String> units = json(signedInAs("demo.io3").get("/api/ai/search/filters"), "$.units[*].name");
        assertThat(units).containsExactly("Demo Range B");
    }

    @Test
    void eachSearchIsAudited() throws Exception {
        String question = "marked notes recovered from the desk drawer";
        search("demo.io1", question, "");
        Map<String, Object> event = jdbc.queryForMap("select actor_user_id, result, after_data->>'question' question, after_data->'documentIds' ? ? has_document, occurred_at "
                .replace(" ? ? ", " @> to_jsonb(?::text) ") + "from audit.events where action='document_search' order by occurred_at desc limit 1", trapProceedings());
        assertThat(event).containsEntry("actor_user_id", userId("demo.io1")).containsEntry("result", "found")
                .containsEntry("question", question).containsEntry("has_document", true);
        search("demo.dg", "biryani recipe", "");
        assertThat(jdbc.queryForObject("select result from audit.events where action='document_search' order by occurred_at desc limit 1", String.class)).isEqualTo("not_found");
    }

    private String trapProceedings() {
        return jdbc.queryForObject("select document_id::text from docs.documents where title='Trap proceedings'", String.class);
    }

    @Test
    void oddInputIsHandled() throws Exception {
        assertThat(new Browser().post("/api/ai/search", "{\"question\":\"notes\"}").statusCode()).isEqualTo(401);
        assertThat(search("demo.dg", "  ", "").statusCode()).isEqualTo(400);
        assertThat(search("demo.dg", "x".repeat(501), "").statusCode()).isEqualTo(400);
        for (String question : List.of("the of and", "it's 'quoted' & (odd) | !:* text", "back\\\\slash \\\\' ", "???", "'; drop table docs.documents; --"))
            assertThat(search("demo.dg", question, "").statusCode()).as(question).isEqualTo(200);
    }
}
