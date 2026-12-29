package in.ac.ap.acms;


import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Evidence sent to an office without an account. Every name is fictional. */
class OutsideTransferTest extends RegistrationForms {
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    private static final byte[] PNG = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==");
    private String caseId, id;

    @BeforeEach
    void anItemHeldByTheOfficer() throws Exception {
        caseId = readyToMove(json(register(signedInAs("demo.io1"), form("SURPRISE_CHECK", "demo.io1")), "$.caseId"));
        Map<String, String> fields = Map.of("type", "OPT_01", "description", "Fictional phone", "collectedOn", TODAY.toString(), "collectedPlace", "Sample office", "collectedBy", userId("demo.io1").toString(), "location", "Safe 1");
        String type = jdbc.queryForObject("select code from ref.lookup_values where lookup_type='evidence_type' and is_active order by sort_order limit 1", String.class);
        fields = new HashMap<>(fields);
        fields.put("type", type);
        id = json(signedInAs("demo.io1").upload("/api/cases/" + caseId + "/evidence", fields, null, null), "$.id");
    }

    private HttpResponse<String> send(String login, byte[] receipt, String... changes) throws Exception {
        Map<String, String> fields = new HashMap<>(Map.of("kind", "laboratory", "organisation", "Sample State Laboratory", "person", "Fictional Clerk, Intake", "purpose", "Read the messages", "sentOn", TODAY.minusDays(2).toString(), "reference", "LAB/77"));
        for (int i = 0; i < changes.length; i += 2) fields.put(changes[i], changes[i + 1]);
        return signedInAs(login).upload("/api/evidence/" + id + "/outside", fields, "receipt.png", receipt == null ? null : HttpRequest.BodyPublishers.ofByteArray(receipt));
    }

    private HttpResponse<String> takeBack(String login, byte[] report, String transfer, String... values) throws Exception {
        Map<String, String> fields = new HashMap<>(Map.of("returnedOn", TODAY.toString(), "location", "Safe 2", "note", "Seal intact"));
        for (int i = 0; i < values.length; i += 2) fields.put(values[i], values[i + 1]);
        return signedInAs(login).upload("/api/evidence/" + id + "/outside/" + transfer + "/return", fields, "report.png", report == null ? null : HttpRequest.BodyPublishers.ofByteArray(report));
    }

    private Map<String, Object> item(String login) throws Exception {
        return json(signedInAs(login).get("/api/cases/" + caseId), "$.evidence.items[0]");
    }

    private HttpResponse<String> detail() throws Exception {
        return signedInAs("demo.io1").get("/api/evidence/" + id);
    }

    private static long storedFiles() throws Exception {
        try (var files = Files.list(Path.of("target/evidence-test"))) {
            return files.count();
        }
    }

    @Test
    void theOfficerRecordsTheTransferTheReturnAndTheReport() throws Exception {
        assertThat(send("demo.io1", PNG).statusCode()).isEqualTo(204);
        assertThat(item("demo.io1")).containsEntry("outsideName", "Sample State Laboratory").containsEntry("outsideReference", "LAB/77").containsEntry("canReturn", true).containsEntry("canTransfer", false).containsEntry("canWithdraw", false);
        assertThat(item("demo.io1").get("holder")).as("the officer stays responsible").isEqualTo(jdbc.queryForObject("select display_name from iam.users where login_name='demo.io1'", String.class));
        String transfer = (String) item("demo.io1").get("outsideId");

        assertThat(takeBack("demo.io1", null, transfer, "returnedOn", TODAY.minusDays(3).toString()).body()).contains("before_sent");
        assertThat(takeBack("demo.io1", null, transfer, "location", "").body()).contains("\"location\":\"required\"");
        assertThat(takeBack("demo.io1", PNG, transfer).statusCode()).isEqualTo(204);
        assertThat(takeBack("demo.io1", PNG, transfer).body()).contains("outside_ended");

        HttpResponse<String> after = detail();
        assertThat((Map<String, Object>) json(after, "$.outside[0]")).containsEntry("organisation", "Sample State Laboratory").containsEntry("person", "Fictional Clerk, Intake").containsEntry("purpose", "Read the messages")
                .containsEntry("sentOn", TODAY.minusDays(2).toString()).containsEntry("returnedOn", TODAY.toString()).containsEntry("returnNote", "Seal intact");
        assertThat((String) json(after, "$.location")).isEqualTo("Safe 2");
        assertThat((List<String>) json(after, "$.history[*].event")).contains("sent_outside", "returned_from_outside");
        for (String file : List.of("receiptId", "reportId")) {
            String document = json(after, "$.outside[0]." + file);
            var answer = signedInAs("demo.range.a").bytes("/api/cases/" + caseId + "/files/" + document);
            assertThat(answer.statusCode()).isEqualTo(200);
            assertThat(answer.body()).isEqualTo(PNG);
            assertThat(answer.headers().firstValue("Content-Disposition").orElse("")).startsWith("attachment");
            assertThat(signedInAs("demo.io3").get("/api/cases/" + caseId + "/files/" + document).statusCode()).as("another unit").isEqualTo(404);
            assertThat(signedInAs("demo.io1").get("/api/cases/" + caseId("DEMO-014") + "/files/" + document).statusCode()).as("under another case").isEqualTo(404);
            assertThat(count("select count(*) from docs.document_access_events where document_id=?::uuid and action='download'", document)).isEqualTo(1);
        }
        assertThat(count("select count(*) from audit.events where resource_id=?::uuid and action in ('send_outside','return_from_outside') and after_data->>'organisation'='Sample State Laboratory'", id)).isEqualTo(2);
        assertThat(send("demo.io1", PNG).statusCode()).as("it can go out again").isEqualTo(204);
    }

    @Test
    void everyDetailAndTheSignedReceiptAreNeeded() throws Exception {
        long before = storedFiles();
        assertThat(send("demo.io1", null).body()).contains("\"file\":\"required\"");
        assertThat(send("demo.io1", PNG, "kind", "friend", "organisation", " ", "person", "", "purpose", "", "reference", "").body())
                .contains("\"kind\":\"unknown_choice\"", "\"organisation\":\"required\"", "\"person\":\"required\"", "\"purpose\":\"required\"", "\"reference\":\"required\"");
        assertThat(send("demo.io1", PNG, "sentOn", TODAY.plusDays(1).toString()).body()).contains("future_date");
        assertThat(send("demo.io1", "<html>not a receipt</html>".getBytes()).body()).contains("file_type_not_allowed");
        assertThat(storedFiles()).as("refused files are not kept").isEqualTo(before);
        assertThat(count("select count(*) from docs.outside_transfers where evidence_id=?::uuid", id)).isZero();
    }

    @Test
    void onlyTheHolderOrASeniorOfficerCanRecordIt() throws Exception {
        assertThat(send("demo.dg", PNG).statusCode()).isEqualTo(403);
        for (String login : List.of("demo.io2", "demo.io3", "acb.harika.020")) assertThat(send(login, PNG).statusCode()).as(login).isEqualTo(blockedStatus(login));
        assertThat(send("demo.range.a", PNG).statusCode()).isEqualTo(204);
    }

    @Test
    void anItemThatIsOutsideCannotBeSentAgainOrWithdrawn() throws Exception {
        send("demo.io1", PNG);
        assertThat(send("demo.io1", PNG).body()).contains("evidence_outside");
        assertThat(signedInAs("demo.io1").post("/api/evidence/" + id + "/transfers", "{\"to\":\"" + userId("demo.range.a") + "\",\"purpose\":\"x\"}").body()).contains("evidence_outside");
        assertThat(signedInAs("demo.io1").post("/api/evidence/" + id + "/withdraw", "{\"reason\":\"x\"}").body()).contains("evidence_outside");
    }

    @Test
    void anItemOnItsWayInsideCannotAlsoGoOutside() throws Exception {
        assertThat(signedInAs("demo.io1").post("/api/evidence/" + id + "/transfers", "{\"to\":\"" + userId("demo.range.a") + "\",\"purpose\":\"x\"}").statusCode()).isEqualTo(204);
        assertThat(send("demo.io1", PNG).body()).contains("transfer_open");
    }

    @Test
    void afterAReassignmentTheNewOfficerRecordsTheReturn() throws Exception {
        send("demo.io1", PNG);
        assertThat(assign("demo.range.a", caseId, "demo.io2", map("reason", "Fictional leave", "handover", "Fictional notes")).statusCode()).isEqualTo(200);
        String inside = (String) item("demo.io2").get("transferId"), outside = (String) item("demo.io2").get("outsideId");
        assertThat(inside).as("the new officer confirms that they are now responsible").isNotNull();
        assertThat(signedInAs("demo.io2").post("/api/evidence/" + id + "/transfers/" + inside + "/confirm", "{\"location\":\"With the laboratory\"}").statusCode()).isEqualTo(204);
        assertThat(takeBack("demo.io1", null, outside).statusCode()).isEqualTo(404);
        assertThat(takeBack("demo.io2", null, outside).statusCode()).isEqualTo(204);
    }
}
