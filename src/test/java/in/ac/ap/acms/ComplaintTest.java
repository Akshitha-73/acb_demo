package in.ac.ap.acms;

import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The complaint page: who can open it, what it shows and how it is corrected. */
class ComplaintTest extends RegistrationForms {
    private record Registered(String caseId, String caseNo, String complaintId, String complaintNo) {
    }

    private Registered registerWithComplaint(String type, String officer) throws Exception {
        Browser browser = signedInAs(officer);
        Map<String, Object> form = form(type, officer);
        form.put("complaint", map("mode", "create", "receivedOn", "2026-11-30", "allegation", "Original wording", "reference", "REF-" + UUID.randomUUID()));
        HttpResponse<String> done = register(browser, form);
        String id = json(done, "$.caseId");
        HttpResponse<String> opened = browser.get("/api/cases/" + id);
        return new Registered(id, json(done, "$.caseNo"), json(opened, "$.complaints[0].id"), json(opened, "$.complaints[0].complaintNo"));
    }

    private Map<String, Object> correction(Object version) {
        return map("source", "OPT_02", "reference", "Corrected ref", "receivedOn", "2026-11-29", "allegation", "Corrected wording", "reason", "Typing mistake", "version", version);
    }

    private HttpResponse<String> correct(String login, String id, Map<String, Object> data) throws Exception {
        return signedInAs(login).send("PUT", "/api/complaints/" + id, mapper.writeValueAsString(data));
    }

    private void link(String caseId, String complaintId) {
        jdbc.update("insert into casework.case_complaints(case_id,complaint_id,link_type) values (?::uuid,?::uuid,'related')", caseId, complaintId);
    }

    @Test
    void opensFromTheCaseAndLeadsBackToIt() throws Exception {
        Registered r = registerWithComplaint("TRAP", "demo.io1");
        for (String login : List.of("demo.io1", "demo.range.a", "demo.dg")) {
            HttpResponse<String> page = signedInAs(login).get("/api/complaints/" + r.complaintId());
            assertThat((String) json(page, "$.complaintNo")).isEqualTo(r.complaintNo());
            assertThat((List<String>) json(page, "$.cases[*].caseId")).containsExactly(r.caseId());
            assertThat((Boolean) json(page, "$.canCorrect")).as(login).isEqualTo(!login.equals("demo.dg"));
        }
        for (String login : List.of("demo.io2", "demo.io3", "acb.arun.007", "acb.harika.020")) {
            HttpResponse<String> page = signedInAs(login).get("/api/complaints/" + r.complaintId());
            assertThat(page.statusCode()).as(login).isEqualTo(blockedStatus(login));
            assertThat(correct(login, r.complaintId(), correction(1)).statusCode()).as(login).isEqualTo(blockedStatus(login));
        }
        assertThat(signedInAs("demo.io2").get("/api/complaints/" + r.complaintId()).body()).isEqualTo(signedInAs("demo.io2").get("/api/complaints/" + UNKNOWN_ID).body());
    }

    @Test
    void theCaseRegisterFindsAComplaintNumber() throws Exception {
        Registered r = registerWithComplaint("DA", "demo.io1");
        assertThat((List<String>) json(signedInAs("demo.io1").get("/api/cases?q=" + r.complaintNo()), "$[*].caseNo")).containsExactly(r.caseNo());
        assertThat((List<?>) json(signedInAs("demo.io2").get("/api/cases?q=" + r.complaintNo()), "$")).isEmpty();
    }

    @Test
    void aCorrectionNeedsAReasonAndKeepsTheOldValues() throws Exception {
        Registered r = registerWithComplaint("TRAP", "demo.io1");
        Map<String, Object> noReason = correction(1);
        noReason.put("reason", " ");
        assertThat(correct("demo.io1", r.complaintId(), noReason).body()).contains("\"reason\":\"required\"");
        assertThat(correct("demo.dg", r.complaintId(), correction(1)).statusCode()).isEqualTo(403);

        HttpResponse<String> saved = correct("demo.io1", r.complaintId(), correction(1));
        assertThat((String) json(saved, "$.allegation")).isEqualTo("Corrected wording");
        assertThat((String) json(saved, "$.history[0].reason")).isEqualTo("Typing mistake");
        assertThat((String) json(saved, "$.history[0].actor")).isEqualTo("Demo Investigating Officer 1");
        assertThat((List<String>) json(saved, "$.history[0].changes[?(@.field=='allegation')].before")).containsExactly("Original wording");
        assertThat((List<String>) json(saved, "$.history[0].changes[*].field")).containsExactlyInAnyOrder("source", "reference", "receivedOn", "allegation");
        assertThat(jdbc.queryForObject("select summary from casework.complaints where complaint_id=?::uuid", String.class, r.complaintId())).isEqualTo("Corrected wording");
        assertThat(jdbc.queryForObject("select complaint_no from casework.complaints where complaint_id=?::uuid", String.class, r.complaintId())).isEqualTo(r.complaintNo());

        assertThat(correct("demo.io1", r.complaintId(), correction(1)).statusCode()).as("old copy").isEqualTo(409);
        assertThat(correct("demo.io1", r.complaintId(), correction(2)).body()).contains("nothing_changed");
        Map<String, Object> number = correction(2);
        number.put("complaintNo", "ACB/COMP/2026/99999");
        assertThat(correct("demo.io1", r.complaintId(), number).body()).contains("complaint_number_fixed");
        Map<String, Object> wrong = correction(2);
        wrong.putAll(map("source", "NOPE", "receivedOn", "2099-01-01", "allegation", "x".repeat(4001)));
        assertThat(correct("demo.io1", r.complaintId(), wrong).body()).contains("\"source\":\"unknown_choice\"", "\"receivedOn\":\"future_date\"", "\"allegation\":\"too_long\"");
    }

    @Test
    void anotherLinkedCaseIsNeverMentioned() throws Exception {
        Registered mine = registerWithComplaint("TRAP", "demo.io1"), hidden = registerWithComplaint("DISCREET_ENQUIRY", "demo.io3");
        link(hidden.caseId(), mine.complaintId());
        assertThat(correct("demo.io3", mine.complaintId(), correction(1)).statusCode()).isEqualTo(200);
        for (String login : List.of("demo.io1", "demo.range.a")) {
            HttpResponse<String> page = signedInAs(login).get("/api/complaints/" + mine.complaintId());
            assertThat((List<String>) json(page, "$.cases[*].caseNo")).as(login).containsExactly(mine.caseNo());
            assertThat(page.body()).as(login).doesNotContain(hidden.caseId()).doesNotContain(hidden.caseNo()).doesNotContain("Demo Investigating Officer 3");
            assertThat((Object) json(page, "$.history[0].actor")).isNull();
        }
        assertThat((List<String>) json(signedInAs("demo.dg").get("/api/complaints/" + mine.complaintId()), "$.cases[*].caseNo")).containsExactlyInAnyOrder(mine.caseNo(), hidden.caseNo());
    }

    @Test
    void anUnlinkedComplaintBelongsToTheReceivingUnitAndWhoeverEnteredIt() throws Exception {
        String no = "TEST/" + UUID.randomUUID();
        String id = jdbc.queryForObject("insert into casework.complaints(complaint_no,source_type,allegation,submitted_by) values (?,'written','Original wording',?) returning complaint_id::text", String.class, no, userId("demo.io3"));
        jdbc.update("insert into casework.receipts(receipt_no,complaint_id,receiving_unit_id) select ?,?::uuid,home_unit_id from iam.users where login_name='demo.io1'", "R-" + no, id);
        for (String login : List.of("demo.io1", "demo.io2", "demo.io3", "demo.range.a", "demo.dg"))
            assertThat((Boolean) json(signedInAs(login).get("/api/complaints/" + id), "$.canCorrect")).as(login).isEqualTo(!login.equals("demo.dg"));
        assertThat(signedInAs("demo.io4").get("/api/complaints/" + id).statusCode()).isEqualTo(404);
        // The old source is not on the list any more. It may stay, but nobody can choose it anew.
        Map<String, Object> data = correction(1);
        data.put("source", "written");
        assertThat(correct("demo.io2", id, data).statusCode()).isEqualTo(200);
        // Once it is linked, only the case decides.
        link(registerWithComplaint("TRAP", "demo.io1").caseId(), id);
        assertThat(signedInAs("demo.io1").get("/api/complaints/" + id).statusCode()).isEqualTo(200);
        for (String login : List.of("demo.io2", "demo.io3")) assertThat(signedInAs(login).get("/api/complaints/" + id).statusCode()).as(login).isEqualTo(404);
    }
}
