package in.ac.ap.acms.evidence;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.registration.FieldReader;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.sql.Types;
import java.time.Clock;
import java.time.LocalDate;
import java.util.*;

/**
 * Evidence sent to a laboratory, a court or another office that has no account here. Nobody there can confirm it in the app,
 * so the officer records it with the signed receipt, and stays responsible for the item. The rules are in docs/decisions.md.
 */
@Service
public class OutsideTransferService {
    private static final Set<String> KINDS = Set.of("laboratory", "court", "other");

    private final NamedParameterJdbcTemplate jdbc;
    private final EvidenceService evidence;
    private final CaseFiles files;
    private final AuditLog audit;
    private final Clock clock;

    OutsideTransferService(NamedParameterJdbcTemplate jdbc, EvidenceService evidence, CaseFiles files, AuditLog audit, Clock clock) {
        this.jdbc = jdbc;
        this.evidence = evidence;
        this.files = files;
        this.audit = audit;
        this.clock = clock;
    }

    /** data: kind, organisation, person, purpose, sentOn, reference. The receipt is the signed paper from the other office. */
    void send(UUID userId, UUID evidenceId, Map<String, String> data, MultipartFile receipt) throws IOException {
        evidence.requireSendable(userId, evidenceId);
        FieldReader form = new FieldReader(clock);
        String kind = form.text("kind", data.get("kind"), true, 50), organisation = form.text("organisation", data.get("organisation"), true, 200), person = form.text("person", data.get("person"), true, 200);
        String purpose = form.text("purpose", data.get("purpose"), true, 500), reference = form.text("reference", data.get("reference"), true, 100);
        LocalDate sentOn = form.date("sentOn", data.get("sentOn"), true, true);
        if (kind != null && !KINDS.contains(kind)) form.errors.put("kind", "unknown_choice");
        files.receive(form, "file", receipt, true, upload -> {
            // Reading a large file takes time, so the rules are checked again, now with the item locked.
            EvidenceService.Item item = evidence.requireSendable(userId, evidenceId);
            UUID document = files.record(userId, item.caseId(), CaseFiles.RECEIPT, item.number() + " · Receipt from " + organisation, upload);
            jdbc.update("""
                    insert into docs.outside_transfers(evidence_id, organisation_type, organisation, person, purpose, sent_on, reference_no, receipt_document_id, recorded_by)
                    values (:id, :kind, :organisation, :person, :purpose, :on, :reference, :document, :user)
                    """, Map.of("id", evidenceId, "kind", kind, "organisation", organisation, "person", person, "purpose", purpose, "on", sentOn, "reference", reference, "document", document, "user", userId));
            custody(item, "sent_outside", userId, organisation + ", " + person + " · " + reference + " · " + purpose, document);
            audit.record(userId, "send_outside", "evidence", evidenceId, item.caseId(), null, Map.of("evidence", item.number(), "kind", kind, "organisation", organisation, "person", person, "sentOn", sentOn.toString(),
                    "reference", reference, "receipt", upload.name, "receiptSha256", upload.stored.sha256()), purpose);
            return null;
        });
    }

    /** data: returnedOn, note, location. The report is optional. */
    void takeBack(UUID userId, UUID evidenceId, UUID transferId, Map<String, String> data, MultipartFile report) throws IOException {
        LocalDate sentOn = open(evidence.requireHandler(userId, evidenceId), transferId);
        FieldReader form = new FieldReader(clock);
        LocalDate returnedOn = form.date("returnedOn", data.get("returnedOn"), true, true);
        String location = form.text("location", data.get("location"), true, 300), note = form.text("note", data.get("note"), false, 1000);
        if (returnedOn != null && returnedOn.isBefore(sentOn)) form.errors.put("returnedOn", "before_sent");
        files.receive(form, "file", report, false, upload -> {
            EvidenceService.Item item = evidence.requireHandler(userId, evidenceId);
            open(item, transferId);
            String organisation = jdbc.queryForObject("select organisation from docs.outside_transfers where transfer_id = :id", Map.of("id", transferId), String.class);
            UUID document = upload == null ? null : files.record(userId, item.caseId(), CaseFiles.OUTSIDE_REPORT, item.number() + " · Report from " + organisation, upload);
            jdbc.update("update docs.outside_transfers set returned_on = :on, return_note = :note, report_document_id = :document, return_recorded_by = :user, return_recorded_at = now() where transfer_id = :id",
                    new MapSqlParameterSource("on", returnedOn).addValue("note", note, Types.VARCHAR).addValue("document", document, Types.OTHER).addValue("user", userId).addValue("id", transferId));
            jdbc.update("update docs.evidence_items set storage_location = :location where evidence_id = :id", Map.of("location", location, "id", evidenceId));
            custody(item, "returned_from_outside", userId, organisation + (note == null ? "" : " · " + note), document);
            Map<String, Object> after = new LinkedHashMap<>(Map.of("evidence", item.number(), "organisation", organisation, "returnedOn", returnedOn.toString(), "location", location));
            if (upload != null) after.putAll(Map.of("report", upload.name, "reportSha256", upload.stored.sha256()));
            audit.record(userId, "return_from_outside", "evidence", evidenceId, item.caseId(), null, after, note == null ? "Item came back" : note);
            return null;
        });
    }

    private LocalDate open(EvidenceService.Item item, UUID transferId) {
        return jdbc.queryForList("select sent_on from docs.outside_transfers where transfer_id = :transfer and evidence_id = :id and returned_on is null", Map.of("transfer", transferId, "id", item.id()), LocalDate.class).stream().findFirst()
                .orElseThrow(() -> new Problem(HttpStatus.CONFLICT, "outside_ended", "This item is already back"));
    }

    /** The holder does not change: the officer who sent the item stays responsible for it. */
    private void custody(EvidenceService.Item item, String event, UUID userId, String notes, UUID document) {
        jdbc.update("insert into docs.evidence_custody_events(evidence_id, event_type, from_custodian_id, to_custodian_id, recorded_by, notes, receipt_document_id) values (:id, :event, :holder, :holder, :user, :notes, :document)",
                new MapSqlParameterSource("id", item.id()).addValue("event", event).addValue("holder", item.holder(), Types.OTHER).addValue("user", userId).addValue("notes", notes).addValue("document", document, Types.OTHER));
    }
}
