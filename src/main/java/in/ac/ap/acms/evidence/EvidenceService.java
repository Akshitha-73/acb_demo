package in.ac.ap.acms.evidence;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.registration.FieldReader;
import in.ac.ap.acms.registration.InvalidForm;
import in.ac.ap.acms.registration.Numbers;
import in.ac.ap.acms.search.DocumentIndexer;
import in.ac.ap.acms.workflow.AssignmentService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.time.Clock;
import java.time.LocalDate;
import java.util.*;

/**
 * Evidence items, their files and who holds them. Nothing here deletes an item. The rules are in docs/decisions.md.
 * An item of a case the user cannot open looks like a missing one.
 */
@Service
public class EvidenceService {
    static final long MAX_FILE = 200L * 1024 * 1024;

    record Download(Path path, String name, String mime) {
    }

    /** The part of an item that the rules need. */
    private record Item(UUID id, UUID caseId, String number, UUID holder, String status, UUID documentId, UUID versionId, String storageKey, String fileName, String mime, String sha256) {
        boolean hasFile() {
            return storageKey != null;
        }
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final CaseAccess access;
    private final AssignmentService assignment;
    private final EvidenceFiles files;
    private final TextReader text;
    private final Numbers numbers;
    private final AuditLog audit;
    private final DocumentIndexer indexer;
    private final Clock clock;

    EvidenceService(NamedParameterJdbcTemplate jdbc, TransactionTemplate transaction, CaseAccess access, AssignmentService assignment, EvidenceFiles files, TextReader text,
                    Numbers numbers, AuditLog audit, DocumentIndexer indexer, Clock clock) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.access = access;
        this.assignment = assignment;
        this.files = files;
        this.text = text;
        this.numbers = numbers;
        this.audit = audit;
        this.indexer = indexer;
        this.clock = clock;
    }

    // ---------- Reading ----------

    /** The evidence part of the case page. The caller has checked that the user can read the case, and records the view. */
    public Map<String, Object> view(UUID userId, UUID caseId) {
        boolean editor = access.canEditCase(userId, caseId), senior = editor && access.isSeniorOfficer(userId);
        List<Map<String, Object>> items = jdbc.queryForList("""
                select e.evidence_id::text id, e.evidence_no number, coalesce(l.label, e.evidence_type) type, e.description, h.display_name holder, e.storage_location location, e.custody_status status,
                       v.original_filename "fileName", v.size_bytes "fileSize", t.transfer_id::text "transferId", r.display_name "transferTo", t.purpose "transferPurpose", t.is_handover "handover",
                       e.current_custodian_id holder_id, t.to_user_id receiver_id, t.sent_by sender_id
                from docs.evidence_items e
                left join ref.lookup_values l on l.lookup_type = 'evidence_type' and l.locale = 'en' and l.code = e.evidence_type
                left join iam.users h on h.user_id = e.current_custodian_id
                left join docs.documents d on d.document_id = e.document_id
                left join docs.document_versions v on v.document_version_id = d.current_version_id and v.storage_key like 'evidence/%'
                left join docs.evidence_transfers t on t.evidence_id = e.evidence_id and t.status = 'sent' left join iam.users r on r.user_id = t.to_user_id
                where e.case_id = :id order by e.created_at desc, e.evidence_no desc
                """, Map.of("id", caseId));
        for (Map<String, Object> item : items) {
            Object holder = item.remove("holder_id"), receiver = item.remove("receiver_id"), sender = item.remove("sender_id");
            boolean open = !"withdrawn".equals(item.get("status")), onTheWay = item.get("transferId") != null;
            item.put("canTransfer", open && !onTheWay && (userId.equals(holder) || senior || editor && holder == null));
            item.put("canConfirm", onTheWay && userId.equals(receiver));
            item.put("canCancel", onTheWay && (userId.equals(sender) || senior));
            item.put("canWithdraw", open && !onTheWay && editor);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items);
        boolean active = isActive(caseId), started = started(caseId);
        result.put("canAdd", editor && active && started);
        result.put("notStarted", active && !started);
        if (editor) {
            result.put("types", jdbc.queryForList("select code, label from ref.lookup_values where lookup_type = 'evidence_type' and locale = 'en' and is_active order by sort_order", Map.of()));
            result.put("collectors", collectors(userId, caseId));
            result.put("me", userId.toString());
        }
        if (items.stream().anyMatch(i -> (Boolean) i.get("canTransfer"))) result.put("receivers", receivers(caseId));
        return result;
    }

    /** One item with its file details and history. Opening it is recorded. */
    @Transactional
    public Map<String, Object> open(UUID userId, UUID evidenceId) {
        Item item = item(userId, evidenceId, false);
        Map<String, Object> id = Map.of("id", evidenceId);
        Map<String, Object> result = new LinkedHashMap<>(jdbc.queryForMap("""
                select e.evidence_id::text id, e.case_id::text "caseId", e.evidence_no number, coalesce(l.label, e.evidence_type) type, e.description, h.display_name holder, e.storage_location location, e.custody_status status,
                       (e.collected_at at time zone 'Asia/Kolkata')::date::text "collectedOn", e.collected_place "collectedPlace", c.display_name "collectedBy", e.withdrawal_reason "withdrawalReason"
                from docs.evidence_items e left join ref.lookup_values l on l.lookup_type = 'evidence_type' and l.locale = 'en' and l.code = e.evidence_type
                left join iam.users h on h.user_id = e.current_custodian_id left join iam.users c on c.user_id = e.collected_by where e.evidence_id = :id
                """, id));
        result.put("file", !item.hasFile() ? null : jdbc.queryForMap("""
                select v.original_filename name, v.size_bytes size, v.mime_type type, v.sha256, to_char(v.uploaded_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "uploadedAt", u.display_name "uploadedBy", v.ocr_status text,
                       exists (select 1 from docs.search_index_state s where s.document_id = v.document_id and s.status = 'indexed') searchable
                from docs.document_versions v left join iam.users u on u.user_id = v.uploaded_by where v.document_version_id = :version
                """, Map.of("version", item.versionId())));
        if (result.get("file") instanceof Map<?, ?> file) result.put("canPreview", FileType.canPreview((String) file.get("type")));
        result.put("history", jdbc.queryForList("""
                select to_char(e.occurred_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "time", e.event_type event, f.display_name "from", t.display_name "to", u.display_name actor, e.notes
                from docs.evidence_custody_events e left join iam.users f on f.user_id = e.from_custodian_id left join iam.users t on t.user_id = e.to_custodian_id left join iam.users u on u.user_id = e.recorded_by
                where e.evidence_id = :id order by e.occurred_at desc
                """, id));
        audit.record(userId, "view", "evidence", evidenceId, item.caseId(), null, null, "Opened " + item.number());
        return result;
    }

    /** Checks access and records the download before any of the file is sent. */
    @Transactional
    Download download(UUID userId, UUID evidenceId, boolean preview) {
        Item item = item(userId, evidenceId, false);
        if (!item.hasFile()) throw noFile();
        if (preview && !FileType.canPreview(item.mime())) throw new Problem(HttpStatus.CONFLICT, "no_preview", "Only images can be shown here. Download the file instead.");
        Path path = files.path(item.storageKey());
        if (!Files.isRegularFile(path)) throw new Problem(HttpStatus.CONFLICT, "file_missing", "The file is missing from the evidence storage. Tell the administrator.");
        jdbc.update("insert into docs.document_access_events(document_id, document_version_id, user_id, action, purpose) values (:document, :version, :user, :action, 'Evidence file')",
                Map.of("document", item.documentId(), "version", item.versionId(), "user", userId, "action", preview ? "view" : "download"));
        return new Download(path, item.fileName(), item.mime());
    }

    /** Compares the stored file with the fingerprint taken when it was uploaded. */
    Map<String, Object> verify(UUID userId, UUID evidenceId) throws IOException {
        Item item = item(userId, evidenceId, false);
        if (!item.hasFile()) throw noFile();
        Path path = files.path(item.storageKey());
        String result = !Files.isRegularFile(path) ? "missing" : EvidenceFiles.fingerprint(path).equals(item.sha256()) ? "same" : "changed";
        audit.record(userId, "verify", "evidence", evidenceId, item.caseId(), null, Map.of("evidence", item.number(), "result", result), "File fingerprint checked");
        return Map.of("result", result);
    }

    // ---------- Adding ----------

    /** The file is stored first, then recorded. If it cannot be recorded, it is removed again. */
    Map<String, Object> add(UUID userId, UUID caseId, Map<String, String> data, MultipartFile upload) throws IOException {
        requireOpenCase(userId, caseId);
        FieldReader form = new FieldReader(clock);
        String type = form.text("type", data.get("type"), true, 50), description = form.text("description", data.get("description"), true, 1000);
        LocalDate collectedOn = form.date("collectedOn", data.get("collectedOn"), true, true);
        String place = form.text("collectedPlace", data.get("collectedPlace"), true, 300), location = form.text("location", data.get("location"), true, 300);
        UUID collectedBy = form.id("collectedBy", data.get("collectedBy"), true);
        if (type != null && jdbc.queryForList("select 1 from ref.lookup_values where lookup_type = 'evidence_type' and locale = 'en' and is_active and code = :code", Map.of("code", type)).isEmpty())
            form.errors.put("type", "unknown_choice");
        if (collectedBy != null && collectors(userId, caseId).stream().noneMatch(c -> c.get("id").equals(collectedBy.toString()))) form.errors.put("collectedBy", "unknown_choice");
        // An empty file field arrives as a file without a name.
        boolean hasFile = upload != null && !(upload.isEmpty() && Objects.toString(upload.getOriginalFilename(), "").isEmpty());
        String fileName = hasFile ? cleanName(upload.getOriginalFilename()) : null;
        if (hasFile && upload.isEmpty()) form.errors.put("file", "file_empty");
        if (hasFile && upload.getSize() > MAX_FILE) form.errors.put("file", "file_too_large");
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);

        EvidenceFiles.Stored stored = null;
        boolean recorded = false;
        try {
            FileType kind = null;
            TextReader.Text content = null;
            if (hasFile) {
                stored = files.save(upload.getInputStream());
                kind = FileType.of(stored.path()).orElse(null);
                if (kind == null) form.errors.put("file", "file_type_not_allowed");
                else if (!kind.fits(fileName)) form.errors.put("file", "file_name_does_not_match");
                if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
                content = text.read(stored.path(), kind);
            }
            EvidenceFiles.Stored file = stored;
            FileType fileType = kind;
            TextReader.Text pages = content;
            String[] number = new String[1];
            UUID id = transaction.execute(status -> {
                jdbc.queryForList("select 1 from casework.cases where case_id = :id for update", Map.of("id", caseId));
                // Reading a large file takes time. The user may have lost the case since.
                requireOpenCase(userId, caseId);
                number[0] = numbers.next(Numbers.Series.EVIDENCE, 0);
                UUID document = file == null ? null : saveDocument(userId, caseId, number[0], type, description, fileName, file, fileType, pages);
                UUID evidence = jdbc.queryForObject("""
                        insert into docs.evidence_items(case_id, document_id, evidence_no, evidence_type, description, collected_at, collected_by, collected_place, custody_status, current_custodian_id, storage_location, created_by)
                        values (:case, cast(:document as uuid), :no, :type, :description, :collected, :by, :place, 'held', :user, :location, :user) returning evidence_id
                        """, new MapSqlParameterSource("case", caseId).addValue("document", document == null ? null : document.toString(), Types.VARCHAR).addValue("no", number[0]).addValue("type", type)
                        .addValue("description", description).addValue("collected", collectedOn.atStartOfDay(FieldReader.INDIA).toOffsetDateTime()).addValue("by", collectedBy).addValue("place", place)
                        .addValue("user", userId).addValue("location", location), UUID.class);
                custody(evidence, "collected", null, userId, userId, location);
                Map<String, Object> after = new LinkedHashMap<>(Map.of("evidence", number[0], "type", type, "description", description, "collectedOn", collectedOn.toString(), "collectedPlace", place, "location", location));
                if (file != null) after.putAll(Map.of("file", fileName, "size", file.size(), "sha256", file.sha256()));
                audit.record(userId, "add_evidence", "evidence", evidence, caseId, null, after, "Evidence added");
                return evidence;
            });
            recorded = true;
            if (pages != null && !pages.pages().isEmpty()) indexer.request();
            return Map.of("id", id.toString(), "number", number[0], "text", pages == null ? "none" : pages.status());
        } finally {
            if (stored != null && !recorded) files.discard(stored);
        }
    }

    private UUID saveDocument(UUID userId, UUID caseId, String number, String type, String description, String fileName, EvidenceFiles.Stored file, FileType kind, TextReader.Text content) {
        String line = description.replaceAll("\\s+", " ");
        UUID document = jdbc.queryForObject("insert into docs.documents(case_id, document_type, title, uploaded_by) values (:case, :type, :title, :user) returning document_id",
                Map.of("case", caseId, "type", type, "title", number + " · " + (line.length() > 100 ? line.substring(0, 99) + "…" : line), "user", userId), UUID.class);
        UUID version = jdbc.queryForObject("""
                insert into docs.document_versions(document_id, version_no, storage_key, original_filename, mime_type, size_bytes, sha256, uploaded_by, ocr_status)
                values (:document, 1, :key, :name, :mime, :size, :sha, :user, :text) returning document_version_id
                """, new MapSqlParameterSource("document", document).addValue("key", file.key()).addValue("name", fileName).addValue("mime", kind.mime).addValue("size", file.size())
                .addValue("sha", file.sha256()).addValue("user", userId).addValue("text", content.status()), UUID.class);
        jdbc.update("update docs.documents set current_version_id = :version where document_id = :document", Map.of("version", version, "document", document));
        int chunk = 0;
        for (TextReader.Page page : content.pages())
            jdbc.update("insert into docs.text_chunks(document_version_id, chunk_no, page_from, page_to, text_content) values (:version, :no, :page, :page, :text)",
                    new MapSqlParameterSource("version", version).addValue("no", ++chunk).addValue("page", page.number(), Types.INTEGER).addValue("text", page.text()));
        return document;
    }

    // ---------- Moving and withdrawing ----------

    /** The holder stays responsible until the receiver confirms. */
    @Transactional
    void send(UUID userId, UUID evidenceId, Map<String, Object> data) {
        Item item = item(userId, evidenceId, true);
        requireNotWithdrawn(item);
        boolean senior = access.isSeniorOfficer(userId) && access.canEditCase(userId, item.caseId());
        if (!userId.equals(item.holder()) && !senior && !(item.holder() == null && access.canEditCase(userId, item.caseId())))
            throw new Problem(HttpStatus.FORBIDDEN, "not_the_holder", "Only the present holder, or a DSP, Additional SP or SP, can send this item");
        requireNotOnTheWay(evidenceId);
        FieldReader form = new FieldReader(clock);
        UUID to = form.id("to", data.get("to"), true);
        String purpose = form.text("purpose", data.get("purpose"), true, 500);
        if (to != null && (to.equals(item.holder()) || receivers(item.caseId()).stream().noneMatch(r -> r.get("id").equals(to.toString())))) form.errors.put("to", "unknown_choice");
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        jdbc.update("insert into docs.evidence_transfers(evidence_id, from_user_id, to_user_id, purpose, sent_by) values (:id, cast(:from as uuid), :to, :purpose, :user)",
                new MapSqlParameterSource("id", evidenceId).addValue("from", item.holder() == null ? null : item.holder().toString(), Types.VARCHAR).addValue("to", to).addValue("purpose", purpose).addValue("user", userId));
        custody(evidenceId, "transfer_sent", item.holder(), to, userId, purpose);
        audit.record(userId, "send_evidence", "evidence", evidenceId, item.caseId(), null, Map.of("evidence", item.number(), "to", name(to)), purpose);
    }

    @Transactional
    void confirm(UUID userId, UUID evidenceId, UUID transferId, Map<String, Object> data) {
        Item item = item(userId, evidenceId, true);
        Map<String, Object> transfer = transfer(evidenceId, transferId);
        if (!userId.equals(transfer.get("to_user_id"))) throw new Problem(HttpStatus.FORBIDDEN, "not_the_receiver", "Only the person it was sent to can confirm that it arrived");
        FieldReader form = new FieldReader(clock);
        String location = form.text("location", data.get("location"), true, 300);
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("holder", item.holder() == null ? null : name(item.holder()));
        before.put("location", jdbc.queryForObject("select storage_location from docs.evidence_items where evidence_id = :id", Map.of("id", evidenceId), String.class));
        endTransfer(transferId, "confirmed");
        jdbc.update("update docs.evidence_items set current_custodian_id = :user, storage_location = :location, custody_status = 'held' where evidence_id = :id", Map.of("user", userId, "location", location, "id", evidenceId));
        custody(evidenceId, "transfer_confirmed", item.holder(), userId, userId, location);
        audit.record(userId, "receive_evidence", "evidence", evidenceId, item.caseId(), before, Map.of("evidence", item.number(), "holder", name(userId), "location", location), "Arrival confirmed by the receiver");
    }

    @Transactional
    void cancel(UUID userId, UUID evidenceId, UUID transferId, Map<String, Object> data) {
        Item item = item(userId, evidenceId, true);
        Map<String, Object> transfer = transfer(evidenceId, transferId);
        if (!userId.equals(transfer.get("sent_by")) && !(access.isSeniorOfficer(userId) && access.canEditCase(userId, item.caseId())))
            throw new Problem(HttpStatus.FORBIDDEN, "not_the_sender", "Only the sender, or a DSP, Additional SP or SP, can cancel this transfer");
        String reason = reason(data);
        endTransfer(transferId, "cancelled");
        custody(evidenceId, "transfer_cancelled", item.holder(), (UUID) transfer.get("to_user_id"), userId, reason);
        audit.record(userId, "cancel_transfer", "evidence", evidenceId, item.caseId(), null, Map.of("evidence", item.number()), reason);
    }

    /** The item, its file and its history stay. Its text leaves the AI search. */
    @Transactional
    void withdraw(UUID userId, UUID evidenceId, Map<String, Object> data) {
        Item item = item(userId, evidenceId, true);
        access.requireEditor(userId, item.caseId());
        requireNotWithdrawn(item);
        requireNotOnTheWay(evidenceId);
        String reason = reason(data);
        jdbc.update("update docs.evidence_items set custody_status = 'withdrawn', withdrawn_at = now(), withdrawn_by = :user, withdrawal_reason = :reason where evidence_id = :id", Map.of("user", userId, "reason", reason, "id", evidenceId));
        if (item.hasFile()) {
            Map<String, Object> document = Map.of("id", item.documentId());
            jdbc.update("update docs.documents set status = 'withdrawn' where document_id = :id", document);
            jdbc.update("delete from docs.search_passages where document_id = :id", document);
            jdbc.update("delete from docs.search_index_state where document_id = :id", document);
        }
        custody(evidenceId, "withdrawn", item.holder(), null, userId, reason);
        audit.record(userId, "withdraw_evidence", "evidence", evidenceId, item.caseId(), Map.of("status", item.status()), Map.of("evidence", item.number(), "status", "withdrawn"), reason);
    }

    // ---------- Rules and helpers ----------

    private void requireOpenCase(UUID userId, UUID caseId) {
        access.requireEditor(userId, caseId);
        if (!isActive(caseId)) throw new Problem(HttpStatus.CONFLICT, "case_closed", "This case is closed");
        assignment.requireStarted(caseId);
    }

    private boolean isActive(UUID caseId) {
        return jdbc.queryForObject("select status not in ('closed', 'disposed') from casework.cases where case_id = :id", Map.of("id", caseId), Boolean.class);
    }

    private boolean started(UUID caseId) {
        try {
            assignment.requireStarted(caseId);
            return true;
        } catch (Problem notYet) {
            return false;
        }
    }

    private Item item(UUID userId, UUID evidenceId, boolean lock) {
        List<Item> found = jdbc.query("""
                select e.evidence_id, e.case_id, e.evidence_no, e.current_custodian_id, e.custody_status, v.document_id, v.document_version_id, v.storage_key, v.original_filename, v.mime_type, v.sha256
                from docs.evidence_items e left join docs.documents d on d.document_id = e.document_id
                left join docs.document_versions v on v.document_version_id = d.current_version_id and v.storage_key like 'evidence/%'
                where e.evidence_id = :id""" + (lock ? " for update of e" : ""), Map.of("id", evidenceId), (r, i) -> new Item(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getString(3), r.getObject(4, UUID.class),
                r.getString(5), r.getObject(6, UUID.class), r.getObject(7, UUID.class), r.getString(8), r.getString(9), r.getString(10), r.getString(11)));
        if (found.isEmpty() || !access.canReadCase(userId, found.getFirst().caseId())) throw new Problem(HttpStatus.NOT_FOUND, "evidence_not_found", "Evidence item not found");
        return found.getFirst();
    }

    private Map<String, Object> transfer(UUID evidenceId, UUID transferId) {
        return jdbc.queryForList("select to_user_id, sent_by from docs.evidence_transfers where transfer_id = :transfer and evidence_id = :id and status = 'sent'", Map.of("transfer", transferId, "id", evidenceId)).stream().findFirst()
                .orElseThrow(() -> new Problem(HttpStatus.CONFLICT, "transfer_ended", "This transfer was already confirmed or cancelled"));
    }

    private void endTransfer(UUID transferId, String status) {
        jdbc.update("update docs.evidence_transfers set status = :status, ended_at = now() where transfer_id = :id", Map.of("status", status, "id", transferId));
    }

    private static void requireNotWithdrawn(Item item) {
        if (item.status().equals("withdrawn")) throw new Problem(HttpStatus.CONFLICT, "evidence_withdrawn", "This item was withdrawn");
    }

    private void requireNotOnTheWay(UUID evidenceId) {
        if (!jdbc.queryForList("select 1 from docs.evidence_transfers where evidence_id = :id and status = 'sent'", Map.of("id", evidenceId)).isEmpty())
            throw new Problem(HttpStatus.CONFLICT, "transfer_open", "This item is on its way to someone. They must confirm it, or the transfer must be cancelled first.");
    }

    private static Problem noFile() {
        return new Problem(HttpStatus.CONFLICT, "no_file", "No file attached");
    }

    private String reason(Map<String, Object> data) {
        FieldReader form = new FieldReader(clock);
        String reason = form.text("reason", data.get("reason"), true, 1000);
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        return reason;
    }

    /** Officers of the case's unit, and the person adding the item. */
    private List<Map<String, Object>> collectors(UUID userId, UUID caseId) {
        return jdbc.queryForList("""
                select u.user_id::text id, u.display_name name from iam.users u
                where u.is_active and (u.user_id = :user or u.home_unit_id = (select primary_unit_id from casework.cases where case_id = :id)) order by u.display_name
                """, Map.of("user", userId, "id", caseId));
    }

    /** People who can open the case and so can receive evidence: its officer, its senior officers, DG and ADG. */
    private List<Map<String, Object>> receivers(UUID caseId) {
        Map<String, String> people = new LinkedHashMap<>();
        assignment.current(caseId).ifPresent(o -> people.put(o.userId().toString(), o.name()));
        access.seniorOfficers(caseId).forEach(p -> people.put(p.userId().toString(), p.name()));
        access.directors().forEach(p -> people.putIfAbsent(p.userId().toString(), p.name()));
        return people.entrySet().stream().map(e -> Map.<String, Object>of("id", e.getKey(), "name", e.getValue())).toList();
    }

    private String name(UUID userId) {
        return jdbc.queryForObject("select display_name from iam.users where user_id = :id", Map.of("id", userId), String.class);
    }

    private void custody(UUID evidenceId, String event, UUID from, UUID to, UUID userId, String notes) {
        jdbc.update("insert into docs.evidence_custody_events(evidence_id, event_type, from_custodian_id, to_custodian_id, recorded_by, notes) values (:id, :event, cast(:from as uuid), cast(:to as uuid), :user, :notes)",
                new MapSqlParameterSource("id", evidenceId).addValue("event", event).addValue("from", Objects.toString(from, null), Types.VARCHAR).addValue("to", Objects.toString(to, null), Types.VARCHAR)
                        .addValue("user", userId).addValue("notes", notes));
    }

    /** Only the last part of a path, without characters that could hide the real ending. */
    static String cleanName(String name) {
        String last = Objects.toString(name, "").replaceAll("^.*[/\\\\]", "").replaceAll("[\\p{Cntrl}\\p{Cf}\"<>:|?*]", "").strip();
        if (last.isEmpty()) return "file";
        return last.length() <= 150 ? last : last.substring(last.length() - 150);
    }
}
