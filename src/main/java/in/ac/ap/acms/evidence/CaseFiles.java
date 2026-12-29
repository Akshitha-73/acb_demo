package in.ac.ap.acms.evidence;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.registration.FieldReader;
import in.ac.ap.acms.registration.InvalidForm;
import in.ac.ap.acms.search.DocumentIndexer;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/** Uploaded files of a case: evidence, signed receipts, laboratory reports and final reports. Each one is checked, stored once and never changed. */
@Component
public class CaseFiles {
    static final long MAX_FILE = 200L * 1024 * 1024;
    /** The kinds that are opened by their document. An evidence file is opened by its evidence item. */
    static final String FINAL_REPORT = "final_report", RECEIPT = "transfer_receipt", OUTSIDE_REPORT = "transfer_report";

    record Download(Path path, String name, String mime) {
    }

    /** A checked and stored file that is not recorded yet. */
    static final class Upload {
        final String name;
        final EvidenceFiles.Stored stored;
        final FileType kind;
        final TextReader.Text content;

        private Upload(String name, EvidenceFiles.Stored stored, FileType kind, TextReader.Text content) {
            this.name = name;
            this.stored = stored;
            this.kind = kind;
            this.content = content;
        }
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final CaseAccess access;
    private final EvidenceFiles files;
    private final TextReader text;
    private final DocumentIndexer indexer;

    CaseFiles(NamedParameterJdbcTemplate jdbc, TransactionTemplate transaction, CaseAccess access, EvidenceFiles files, TextReader text, DocumentIndexer indexer) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.access = access;
        this.files = files;
        this.text = text;
        this.indexer = indexer;
    }

    /**
     * Finishes the checks of a form that has a file, stores the file, and then runs the work in one transaction. If anything fails, the file is removed again.
     * The work gets null if no file was sent.
     */
    <T> T receive(FieldReader form, String field, MultipartFile sent, boolean required, Function<Upload, T> work) throws IOException {
        // An empty file field arrives as a file without a name.
        boolean hasFile = sent != null && !(sent.isEmpty() && Objects.toString(sent.getOriginalFilename(), "").isEmpty());
        if (!hasFile && required) form.errors.put(field, "required");
        if (hasFile && sent.isEmpty()) form.errors.put(field, "file_empty");
        if (hasFile && sent.getSize() > MAX_FILE) form.errors.put(field, "file_too_large");
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        if (!hasFile) return transaction.execute(status -> work.apply(null));

        String name = cleanName(sent.getOriginalFilename());
        EvidenceFiles.Stored stored = files.save(sent.getInputStream());
        boolean recorded = false;
        try {
            FileType kind = FileType.of(stored.path()).orElse(null);
            if (kind == null) form.errors.put(field, "file_type_not_allowed");
            else if (!kind.fits(name)) form.errors.put(field, "file_name_does_not_match");
            if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
            Upload upload = new Upload(name, stored, kind, text.read(stored.path(), kind));
            T result = transaction.execute(status -> work.apply(upload));
            recorded = true;
            if (!upload.content.pages().isEmpty()) indexer.request();
            return result;
        } finally {
            if (!recorded) files.discard(stored);
        }
    }

    /** The same, for a caller in another package that only needs the new document's ID. */
    public void receiveFinalReport(UUID userId, UUID caseId, FieldReader form, String field, MultipartFile sent, String title, Runnable firstCheck, java.util.function.Consumer<UUID> work) throws IOException {
        receive(form, field, sent, true, upload -> {
            firstCheck.run();
            work.accept(record(userId, caseId, FINAL_REPORT, title, upload));
            return null;
        });
    }

    /** Adds the document, its file and its text. */
    UUID record(UUID userId, UUID caseId, String type, String title, Upload file) {
        String line = title.replaceAll("\\s+", " ");
        UUID document = jdbc.queryForObject("insert into docs.documents(case_id, document_type, title, uploaded_by) values (:case, :type, :title, :user) returning document_id",
                Map.of("case", caseId, "type", type, "title", line.length() > 120 ? line.substring(0, 119) + "…" : line, "user", userId), UUID.class);
        UUID version = jdbc.queryForObject("""
                insert into docs.document_versions(document_id, version_no, storage_key, original_filename, mime_type, size_bytes, sha256, uploaded_by, ocr_status)
                values (:document, 1, :key, :name, :mime, :size, :sha, :user, :text) returning document_version_id
                """, new MapSqlParameterSource("document", document).addValue("key", file.stored.key()).addValue("name", file.name).addValue("mime", file.kind.mime).addValue("size", file.stored.size())
                .addValue("sha", file.stored.sha256()).addValue("user", userId).addValue("text", file.content.status()), UUID.class);
        jdbc.update("update docs.documents set current_version_id = :version where document_id = :document", Map.of("version", version, "document", document));
        addText(version, file.content);
        return document;
    }

    private void addText(UUID version, TextReader.Text content) {
        int chunk = 0;
        for (TextReader.Page page : content.pages())
            jdbc.update("insert into docs.text_chunks(document_version_id, chunk_no, page_from, page_to, text_content) values (:version, :no, :page, :page, :text)",
                    new MapSqlParameterSource("version", version).addValue("no", ++chunk).addValue("page", page.number(), Types.INTEGER).addValue("text", page.text()));
    }

    public record Approved(UUID documentId, String pdfSha256, String wordSha256) {
    }

    /**
     * A document that was written and approved in the app. The Word file is version 1. The PDF is version 2, the one that is shown and searched.
     * The caller has the transaction. If it fails, the files are removed again.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public Approved recordApproved(UUID userId, UUID caseId, String type, String title, String name, byte[] word, byte[] pdf, String plainText) {
        EvidenceFiles.Stored wordFile = saveUntilRollback(word), pdfFile = saveUntilRollback(pdf);
        TextReader.Text read = text.read(pdfFile.path(), FileType.PDF);
        // The letters of a PDF can come back in another order in Telugu, so then the text of the draft is searched instead.
        boolean telugu = plainText.codePoints().anyMatch(c -> c >= 0x0C00 && c <= 0x0C7F);
        TextReader.Text searched = telugu || read.pages().isEmpty() ? new TextReader.Text("complete", java.util.List.of(new TextReader.Page(1, plainText))) : read;
        UUID document = record(userId, caseId, type, title, new Upload(name + ".docx", wordFile, FileType.DOCX, new TextReader.Text("none", java.util.List.of())));
        UUID version = jdbc.queryForObject("""
                insert into docs.document_versions(document_id, version_no, storage_key, original_filename, mime_type, size_bytes, sha256, uploaded_by, ocr_status)
                values (:document, 2, :key, :name, :mime, :size, :sha, :user, :text) returning document_version_id
                """, Map.of("document", document, "key", pdfFile.key(), "name", name + ".pdf", "mime", FileType.PDF.mime, "size", pdfFile.size(), "sha", pdfFile.sha256(), "user", userId, "text", searched.status()), UUID.class);
        jdbc.update("update docs.documents set current_version_id = :version where document_id = :document", Map.of("version", version, "document", document));
        addText(version, searched);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                indexer.request();
            }
        });
        return new Approved(document, pdfFile.sha256(), wordFile.sha256());
    }

    private EvidenceFiles.Stored saveUntilRollback(byte[] content) {
        try {
            EvidenceFiles.Stored stored = files.save(new java.io.ByteArrayInputStream(content));
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) files.discard(stored);
                }
            });
            return stored;
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** The caller has checked the access. */
    public byte[] approvedFile(UUID userId, UUID documentId, String mime) {
        Map<String, Object> found = jdbc.queryForMap("select document_version_id, storage_key, original_filename from docs.document_versions where document_id = :id and mime_type = :mime", Map.of("id", documentId, "mime", mime));
        Download file = recorded(userId, documentId, (UUID) found.get("document_version_id"), (String) found.get("storage_key"), (String) found.get("original_filename"), mime, "download", "Approved document");
        try {
            return Files.readAllBytes(file.path());
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** A receipt or report. Checks access and records the download before any of the file is sent. */
    @Transactional
    Download download(UUID userId, UUID caseId, UUID documentId) {
        access.requireReader(userId, caseId);
        Map<String, Object> found = jdbc.queryForList("""
                select v.document_version_id, v.storage_key, v.original_filename, v.mime_type from docs.documents d join docs.document_versions v on v.document_version_id = d.current_version_id
                where d.document_id = :id and d.case_id = :case and d.document_type in (:types) and v.storage_key like 'evidence/%'
                """, Map.of("id", documentId, "case", caseId, "types", java.util.List.of(FINAL_REPORT, RECEIPT, OUTSIDE_REPORT, "press_note", "witness_notice", "enquiry_report", "government_letter", "chargesheet_draft", "other_document"))).stream().findFirst()
                .orElseThrow(() -> new Problem(HttpStatus.NOT_FOUND, "document_not_found", "Document not found"));
        return recorded(userId, documentId, (UUID) found.get("document_version_id"), (String) found.get("storage_key"), (String) found.get("original_filename"), (String) found.get("mime_type"), "download", "Case file");
    }

    Download recorded(UUID userId, UUID documentId, UUID versionId, String key, String name, String mime, String action, String purpose) {
        Path path = files.path(key);
        if (!Files.isRegularFile(path)) throw new Problem(HttpStatus.CONFLICT, "file_missing", "The file is missing from the evidence storage. Tell the administrator.");
        jdbc.update("insert into docs.document_access_events(document_id, document_version_id, user_id, action, purpose) values (:document, :version, :user, :action, :purpose)",
                Map.of("document", documentId, "version", versionId, "user", userId, "action", action, "purpose", purpose));
        return new Download(path, name, mime);
    }

    /** Only the last part of a path, without characters that could hide the real ending. */
    static String cleanName(String name) {
        String last = Objects.toString(name, "").replaceAll("^.*[/\\\\]", "").replaceAll("[\\p{Cntrl}\\p{Cf}\"<>:|?*]", "").strip();
        if (last.isEmpty()) return "file";
        return last.length() <= 150 ? last : last.substring(last.length() - 150);
    }
}
