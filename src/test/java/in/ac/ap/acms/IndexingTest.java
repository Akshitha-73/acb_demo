package in.ac.ap.acms;

import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class IndexingTest extends ApiTest {
    private static final String TEXT_OF = "from docs.text_chunks tc join docs.documents d on d.current_version_id=tc.document_version_id where d.document_id=?::uuid";

    private int documents() {
        return jdbc.queryForObject("select count(*) from docs.documents where status='active'", Integer.class);
    }

    private List<Map<String, Object>> passages() {
        return jdbc.queryForList("select passage_id, document_id, content from docs.search_passages order by passage_id");
    }

    private int count(HttpResponse<String> status, String field) {
        return json(status, "$.progress." + field);
    }

    @Test
    void indexesEveryDocumentThenSkipsUnchangedOnes() throws Exception {
        jdbc.update("delete from docs.search_index_state");
        HttpResponse<String> first = indexDocuments();
        assertThat(count(first, "indexed")).isEqualTo(documents());
        assertThat(count(first, "failed")).isZero();
        List<Map<String, Object>> before = passages();

        HttpResponse<String> second = indexDocuments();
        assertThat(count(second, "indexed")).isZero();
        assertThat(count(second, "unchanged")).isEqualTo(documents());
        assertThat(passages()).isEqualTo(before);
    }

    @Test
    void reindexesOnlyTheChangedDocumentWithoutDuplicates() throws Exception {
        indexDocuments();
        String id = documentId("DEMO-012");
        int before = passages().size();
        String original = jdbc.queryForObject("select tc.text_content " + TEXT_OF, String.class, id);
        String update = "update docs.text_chunks set text_content=? where document_version_id=(select current_version_id from docs.documents where document_id=?::uuid)";
        jdbc.update(update, "Corrected statement: one motorcycle.", id);
        try {
            assertThat(count(indexDocuments(), "indexed")).isEqualTo(1);
            assertThat(jdbc.queryForList("select content from docs.search_passages where document_id=?::uuid", String.class, id))
                    .containsExactly("Corrected statement: one motorcycle.");
            assertThat(passages()).hasSizeLessThanOrEqualTo(before);
        } finally {
            jdbc.update(update, original, id);
            indexDocuments();
        }
    }

    @Test
    void changingTheEmbeddingModelReindexesEverything() throws Exception {
        indexDocuments();
        int before = passages().size();
        ai.embeddingModel = "another-model";
        assertThat(count(indexDocuments(), "indexed")).isEqualTo(documents());
        assertThat(passages()).hasSize(before);
    }

    @Test
    void oneFailedDocumentDoesNotStopTheRest() throws Exception {
        jdbc.update("delete from docs.search_index_state");
        ai.failOnText = "Income declared by the employee";
        HttpResponse<String> status = indexDocuments();
        assertThat(count(status, "failed")).isEqualTo(1);
        assertThat(count(status, "indexed")).isEqualTo(documents() - 1);
        assertThat((Integer) json(status, "$.failedDocuments")).isEqualTo(1);

        ai.failOnText = null;
        HttpResponse<String> retry = indexDocuments();
        assertThat(count(retry, "indexed")).isEqualTo(1);
        assertThat((Integer) json(retry, "$.failedDocuments")).isZero();
    }

    @Test
    void reportsWhenAiIsDownAndKeepsTheIndex() throws Exception {
        indexDocuments();
        List<Map<String, Object>> before = passages();
        ai.down = true;
        assertThat((String) json(indexDocuments(), "$.progress.error")).contains("AI service is not available");
        assertThat(passages()).isEqualTo(before);
    }

    @Test
    void onlyAdministratorsCanIndex() throws Exception {
        assertThat(new Browser().post("/api/admin/search-index", null).statusCode()).isEqualTo(401);
        for (String login : List.of("demo.dg", "demo.range.a", "demo.io1")) {
            assertThat(signedInAs(login).post("/api/admin/search-index", null).statusCode()).as(login).isEqualTo(403);
            assertThat(signedInAs(login).get("/api/admin/search-index").statusCode()).as(login).isEqualTo(403);
        }
    }
}
