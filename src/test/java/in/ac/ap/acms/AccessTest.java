package in.ac.ap.acms;

import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Who can read which documents, on every route that returns them. DEMO-014 is in Range A (demo.io1), DEMO-012 in Range B (demo.io3). */
class AccessTest extends ApiTest {
    private List<String> casesListedFor(String login) throws Exception {
        return json(signedInAs(login).get("/api/documents"), "$[*].caseId");
    }

    @Test
    void everyDocumentRouteNeedsASession() throws Exception {
        Browser visitor = new Browser();
        assertThat(visitor.get("/api/documents").statusCode()).isEqualTo(401);
        assertThat(visitor.get("/api/documents/" + documentId("DEMO-014")).statusCode()).isEqualTo(401);
        assertThat(visitor.post("/api/cases/" + caseId("DEMO-014") + "/drafts", "{}").statusCode()).isEqualTo(401);
    }

    @Test
    void userCannotBeChosenWithARequestParameter() throws Exception {
        String dg = userId("demo.dg").toString();
        assertThat(new Browser().get("/api/documents?userId=" + dg + "&username=demo.dg").statusCode()).isEqualTo(401);
        List<String> cases = json(signedInAs("demo.io3").get("/api/documents?userId=" + dg), "$[*].caseId");
        assertThat(cases).containsOnly("DEMO-012");
    }

    @Test
    void directorSeesEveryDocument() throws Exception {
        int all = jdbc.queryForObject("select count(*) from docs.documents where status='active'", Integer.class);
        assertThat(casesListedFor("demo.dg")).hasSize(all);
        assertThat(casesListedFor("acb.kiran.002")).hasSize(all);
    }

    @Test
    void middleRankSeesItsUnitAndTheUnitsBelow() throws Exception {
        assertThat(casesListedFor("demo.range.a")).isNotEmpty().contains("DEMO-014").doesNotContain("DEMO-012");
        List<String> expected = jdbc.queryForList("with recursive t as (select unit_id from iam.user_jurisdictions where user_id=? union "
                + "select u.unit_id from t join org.units u on u.parent_unit_id=t.unit_id) select c.case_no from t join casework.cases c on c.primary_unit_id=t.unit_id "
                + "join docs.documents d using(case_id) join ref.case_types ct using(case_type_id) where ct.code<>'DISCREET_ENQUIRY'", String.class, userId("acb.arun.007"));
        assertThat(expected).hasSizeGreaterThan(1);
        assertThat(casesListedFor("acb.arun.007")).containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    void inspectorSeesOnlyAssignedCasesEvenWithAUnitGrant() throws Exception {
        UUID inspector = userId("acb.anusha.018");
        List<String> inGrantedUnit = jdbc.queryForList("select c.case_no from iam.user_jurisdictions j join casework.cases c on c.primary_unit_id=j.unit_id "
                + "where j.user_id=? and not exists(select 1 from casework.case_assignments a where a.case_id=c.case_id and a.user_id=j.user_id)", String.class, inspector);
        List<String> assigned = jdbc.queryForList("select c.case_no from casework.case_assignments a join casework.cases c using(case_id) join docs.documents d using(case_id) where a.user_id=?", String.class, inspector);
        assertThat(inGrantedUnit).isNotEmpty();
        assertThat(casesListedFor("acb.anusha.018")).containsExactlyInAnyOrderElementsOf(assigned).doesNotContainAnyElementsOf(inGrantedUnit);
    }

    @Test
    void subInspectorWithNoCasesAndAdministratorSeeNothing() throws Exception {
        assertThat(casesListedFor("acb.rajesh.009")).isEmpty();
        assertThat(signedInAs("acb.harika.020").get("/api/documents").statusCode()).isEqualTo(403);
    }

    @Test
    void openingABlockedDocumentByIdLooksLikeAMissingOne() throws Exception {
        String rangeA = "/api/documents/" + documentId("DEMO-014");
        assertThat(((List<?>) json(signedInAs("demo.io1").get(rangeA), "$.pages"))).isNotEmpty();
        for (String login : List.of("demo.io3", "demo.io4", "acb.rajesh.009", "acb.harika.020", "acb.arun.007")) {
            HttpResponse<String> blocked = signedInAs(login).get(rangeA);
            assertThat(blocked.statusCode()).as(login).isEqualTo(blockedStatus(login));
            assertThat(blocked.body()).doesNotContain("DEMO-014");
        }
        assertThat(signedInAs("demo.dg").get("/api/documents/" + UNKNOWN_ID).statusCode()).isEqualTo(404);
        assertThat(signedInAs("demo.dg").get("/api/documents/not-an-id").statusCode()).isEqualTo(404);
    }

    @Test
    void draftingForABlockedCaseFails() throws Exception {
        assertThat(signedInAs("demo.io3").post("/api/cases/" + caseId("DEMO-014") + "/drafts", "{}").statusCode()).isEqualTo(404);
        assertThat(signedInAs("acb.harika.020").post("/api/cases/" + caseId("DEMO-014") + "/drafts", "{}").statusCode()).isEqualTo(403);
    }

    @Test
    void reassigningACaseMovesAccessImmediately() throws Exception {
        String path = "/api/documents/" + documentId("DEMO-014");
        Browser io1 = signedInAs("demo.io1"), io3 = signedInAs("demo.io3");
        UUID caseId = UUID.fromString(caseId("DEMO-014"));
        String move = "update casework.case_assignments set user_id=? where case_id=? and user_id=?";
        jdbc.update(move, userId("demo.io3"), caseId, userId("demo.io1"));
        try {
            assertThat(io1.get(path).statusCode()).isEqualTo(404);
            assertThat(io3.get(path).statusCode()).isEqualTo(200);
        } finally {
            jdbc.update(move, userId("demo.io1"), caseId, userId("demo.io3"));
        }
        assertThat(io1.get(path).statusCode()).isEqualTo(200);
    }

    @Test
    void changingUserGivesANewSessionAndTheRankComesFromIt() throws Exception {
        Browser browser = signedInAs("demo.dg");
        String first = browser.sessionId();
        assertThat((String) json(browser.get("/api/auth/me"), "$.roleCode")).isEqualTo("DG");
        HttpResponse<String> login = browser.post("/api/auth/demo-login", "{\"username\":\"demo.io3\",\"role\":\"DG\"}");
        assertThat((String) json(login, "$.roleCode")).isEqualTo("INSPECTOR");
        assertThat(login.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith("JSESSIONID"))).singleElement().asString().contains("HttpOnly").containsIgnoringCase("SameSite=Strict");
        assertThat(browser.sessionId()).isNotNull().isNotEqualTo(first);

        browser.post("/api/auth/logout", null);
        assertThat((Boolean) json(browser.get("/api/auth/me"), "$.signedIn")).isFalse();
    }

    @Test
    void unknownUserCannotSignIn() throws Exception {
        assertThat(new Browser().post("/api/auth/demo-login", "{\"username\":\"nobody\"}").statusCode()).isEqualTo(401);
    }

    @Test
    void openingADocumentIsRecorded() throws Exception {
        String id = documentId("DEMO-012");
        String count = "select count(*) from docs.document_access_events where document_id=?::uuid and user_id=? and action='view'";
        int before = jdbc.queryForObject(count, Integer.class, id, userId("demo.io3"));
        signedInAs("demo.io3").get("/api/documents/" + id);
        assertThat(jdbc.queryForObject(count, Integer.class, id, userId("demo.io3"))).isEqualTo(before + 1);
    }
}
