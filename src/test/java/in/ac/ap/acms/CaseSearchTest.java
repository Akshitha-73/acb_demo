package in.ac.ap.acms;

import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The details of a case are read from the database at the moment of the question, so there is nothing to wait for. */
class CaseSearchTest extends RegistrationForms {
    private static final String IO = "demo.io1";

    private HttpResponse<String> search(String login, String question, Object... filters) throws Exception {
        Map<String, Object> body = map(filters);
        body.put("question", question);
        return signedInAs(login).post("/api/ai/search", mapper.writeValueAsString(body));
    }

    private List<String> records(HttpResponse<String> response) {
        return json(response, "$.results[?(@.documentType=='case_record')].caseNo");
    }

    private String caseNo(String id) {
        return jdbc.queryForObject("select case_no from casework.cases where case_id=?::uuid", String.class, id);
    }

    @Test
    void aNewCaseIsFoundAtOnceAndAnEditToo() throws Exception {
        String id = json(register(signedInAs(IO), form("TRAP", IO)), "$.caseId"), no = caseNo(id);
        jdbc.update("update casework.cases set summary='Fictional quillwort licence at the Elephant Lane counter' where case_id=?::uuid", id);
        HttpResponse<String> byNumber = search(IO, "What amount was demanded in " + no + "?");
        assertThat(records(byNumber)).containsExactly(no);
        assertThat((String) json(byNumber, "$.results[0].text")).contains("Amount demanded: ₹5,000");
        assertThat((String) json(byNumber, "$.results[0].documentId")).isNull();
        assertThat(records(search(IO, "quillwort licence Elephant Lane"))).containsExactly(no);
        assertThat(records(search(IO, "Who is the officer?", "caseId", id))).as("the user chose this case").containsExactly(no);
        assertThat(records(search(IO, "quillwort licence", "documentType", "statement"))).isEmpty();
        assertThat(records(search(IO, "quillwort licence", "documentType", "case_record"))).containsExactly(no);

        jdbc.update("update casework.trap_details set amount_demanded=8100 where case_id=?::uuid", id);
        assertThat((String) json(search(IO, "What amount was demanded in " + no + "?"), "$.results[0].text")).contains("Amount demanded: ₹8,100").doesNotContain("Amount demanded: ₹5,000");
        ai.down = true;
        HttpResponse<String> off = search(IO, "quillwort licence Elephant Lane");
        assertThat(records(off)).as("without the AI").containsExactly(no);
        assertThat((Boolean) json(off, "$.aiAvailable")).isFalse();
    }

    @Test
    void theAnswerRestsOnTheCaseDetails() throws Exception {
        String id = json(register(signedInAs(IO), form("TRAP", IO)), "$.caseId"), no = caseNo(id);
        ai.answer = List.of("The amount demanded was ₹5,000 [1]. ", "The minister took ₹9,000 [1].");
        String answer = signedInAs(IO).post("/api/ai/search/answer", mapper.writeValueAsString(map("question", "What amount was demanded in " + no + "?", "documentsOnly", true))).body();
        assertThat(ai.lastPrompt).contains("Amount demanded: ₹5,000");
        assertThat(answer).contains("The amount demanded was ₹5,000 [1]").doesNotContain("minister");
        String logged = jdbc.queryForObject("select after_data::text from audit.events where action='document_search' order by occurred_at desc limit 1", String.class);
        assertThat(logged).contains(id);
        assertThat(signedInAs(IO).post("/api/ai/search/report", mapper.writeValueAsString(map("question", "x", "caseId", id, "note", "Wrong amount"))).statusCode()).isEqualTo(204);
        assertThat(signedInAs("demo.io3").post("/api/ai/search/report", mapper.writeValueAsString(map("question", "x", "caseId", id, "note", "Wrong amount"))).statusCode()).isEqualTo(404);
    }

    @Test
    void aHiddenCaseLooksLikeAMissingOne() throws Exception {
        Map<String, Object> form = form("DISCREET_ENQUIRY", IO);
        String id = json(register(signedInAs(IO), form), "$.caseId"), no = caseNo(id), subject = (String) part(form, "details").get("subject");
        assertThat(records(search(IO, "enquiry about " + subject))).contains(no);
        for (String login : List.of("demo.io2", "demo.io3", "acb.arun.007"))
            for (String question : List.of("What is " + no + " about?", "enquiry about " + subject, "Secretword tender favouritism"))
                assertThat(search(login, question).body()).as(login + ": " + question).doesNotContain(subject).doesNotContain("Secretword").doesNotContain("\"caseNo\":\"" + no);
        assertThat(search("demo.io3", "case", "caseId", id).body()).doesNotContain(no);
        assertThat(search("acb.harika.020", "case").statusCode()).as("administrator").isEqualTo(403);
        assertThat(signedInAs("acb.harika.020").post("/api/ai/search/states", "{\"ids\":[]}").statusCode()).isEqualTo(403);
    }
}
