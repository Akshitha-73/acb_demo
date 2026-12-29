package in.ac.ap.acms;

import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Every opened case, complaint and document is recorded with the user and the time. */
class ViewLogTest extends ApiTest {
    private String complaintId() {
        return jdbc.queryForObject("select l.complaint_id::text from casework.case_complaints l where l.case_id=?::uuid", String.class, caseId("ACB/2026/00007"));
    }

    private int views() {
        return jdbc.queryForObject("select (select count(*) from audit.events where action='view')+(select count(*) from docs.document_access_events)", Integer.class);
    }

    @Test
    void openingACaseAComplaintOrADocumentIsRecordedButAListIsNot() throws Exception {
        Browser director = signedInAs("demo.dg");
        String caseId = caseId("DEMO-012");
        int before = views();
        for (String list : List.of("cases", "cases?q=DEMO", "documents", "dashboard", "workflow", "reports", "audit", "audit?kind=views"))
            assertThat(director.get("/api/" + list).statusCode()).as(list).isEqualTo(200);
        assertThat(views()).isEqualTo(before);

        assertThat(director.get("/api/cases/" + caseId).statusCode()).isEqualTo(200);
        assertThat(director.get("/api/complaints/" + complaintId()).statusCode()).isEqualTo(200);
        assertThat(director.get("/api/documents/" + documentId("DEMO-012")).statusCode()).isEqualTo(200);
        assertThat(views()).isEqualTo(before + 3);
        assertThat(jdbc.queryForObject("select count(*) from audit.events where action='view' and resource_type='case' and case_id=?::uuid and actor_user_id=? and occurred_at>now()-interval '1 minute'",
                Integer.class, caseId, userId("demo.dg"))).isPositive();

        // A refused opening shows nothing, so it is not a view.
        assertThat(signedInAs("demo.io1").get("/api/cases/" + caseId).statusCode()).isEqualTo(404);
        assertThat(views()).isEqualTo(before + 3);
    }

    @Test
    void theAuditScreenShowsViewsAndMarksTheDemoOnes() throws Exception {
        Browser director = signedInAs("demo.dg");
        director.get("/api/cases/" + caseId("DEMO-012"));
        director.get("/api/complaints/" + complaintId());
        director.get("/api/documents/" + documentId("DEMO-012"));
        HttpResponse<String> shown = director.get("/api/audit?kind=views");
        List<Map<String, Object>> newest = json(shown, "$[0:3]");
        assertThat(newest).allSatisfy(e -> {
            assertThat(e.get("actor")).isEqualTo("Demo Director General");
            assertThat(e.get("demo")).isEqualTo(false);
        });
        assertThat(newest.stream().map(e -> (String) e.get("detail"))).satisfiesExactly(d -> assertThat(d).startsWith("document · DEMO-012"),
                d -> assertThat(d).isEqualTo("complaint · ACB/COMP/2026/00007"), d -> assertThat(d).isEqualTo("case · DEMO-012"));
        assertThat((List<?>) json(shown, "$[?(@.kind != 'views')]")).isEmpty();
        assertThat((List<?>) json(shown, "$[?(@.demo == true)]")).isNotEmpty();

        assertThat((List<?>) json(signedInAs("acb.harika.020").get("/api/audit?kind=views"), "$")).as("administrator").isEmpty();
        assertThat(signedInAs("demo.io1").get("/api/audit?kind=views").statusCode()).isEqualTo(403);
    }

    @Test
    void nothingOpensIfTheViewCannotBeRecorded() throws Exception {
        Browser director = signedInAs("demo.dg");
        jdbc.execute("revoke insert on audit.events, docs.document_access_events from acms_app");
        try {
            for (String path : List.of("cases/" + caseId("DEMO-012"), "complaints/" + complaintId(), "documents/" + documentId("DEMO-012"))) {
                HttpResponse<String> answer = director.get("/api/" + path);
                assertThat(answer.statusCode()).as(path).isEqualTo(500);
                assertThat(answer.body()).doesNotContain("DEMO-012").doesNotContain("ACB/COMP");
            }
        } finally {
            SchemaUpdate.run(System.getenv("TEST_DB_URL"), "acms_owner", System.getenv("TEST_DB_OWNER_PASSWORD"));
        }
        assertThat(director.get("/api/cases/" + caseId("DEMO-012")).statusCode()).isEqualTo(200);
    }
}
