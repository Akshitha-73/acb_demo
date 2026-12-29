package in.ac.ap.acms.drafting;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.access.CaseAccess.Person;
import in.ac.ap.acms.drafting.DraftService.Draft;
import in.ac.ap.acms.evidence.CaseFiles;
import in.ac.ap.acms.registration.FieldReader;
import in.ac.ap.acms.registration.InvalidForm;
import in.ac.ap.acms.registration.Numbers;
import in.ac.ap.acms.workflow.NotificationService;
import in.ac.ap.acms.workflow.NotificationService.Code;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.*;

/** Sending a document for review, comments, the decision, and the files. An approved document gets a number and two files that never change. */
@Service
public class DraftReview {
    private final NamedParameterJdbcTemplate jdbc;
    private final CaseAccess access;
    private final AuditLog audit;
    private final Clock clock;
    private final DraftService drafts;
    private final NotificationService notifications;
    private final Numbers numbers;
    private final CaseFiles files;
    private final PdfMaker pdf;

    DraftReview(NamedParameterJdbcTemplate jdbc, CaseAccess access, AuditLog audit, Clock clock, DraftService drafts, NotificationService notifications, Numbers numbers, CaseFiles files, PdfMaker pdf) {
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
        this.drafts = drafts;
        this.notifications = notifications;
        this.numbers = numbers;
        this.files = files;
        this.pdf = pdf;
    }

    /** data: revision, and compared: the writer has compared the AI sentences with their sources. */
    @Transactional
    public void send(UUID userId, UUID draftId, Map<String, Object> data) {
        Draft d = locked(userId, draftId, data);
        drafts.requireEditor(userId, draftId);
        access.requireNotAwaitingClosure(d.caseId());
        if (!Blocks.aiSentences(d.content()).isEmpty() && !Boolean.TRUE.equals(data.get("compared")))
            throw new Problem(HttpStatus.BAD_REQUEST, "compare_ai_first", "First compare the AI sentences with their sources, and confirm it");
        List<DraftCheck.Finding> findings = drafts.findings(userId, d);
        if (findings.stream().anyMatch(f -> "send".equals(f.blocks()))) throw privacy();
        Person reviewer = drafts.reviewerFor(userId, d.caseId()).orElseThrow(() -> new Problem(HttpStatus.CONFLICT, "no_reviewer", "There is nobody who can review this document. An active ADG is needed for a document of the DG."));
        jdbc.update("update docs.drafts set status = 'in_review', sent_by = :user, sent_at = now(), reviewer_id = :reviewer, decided_by = null, decided_at = null, decision_comments = null, updated_at = now() where draft_id = :id",
                Map.of("id", draftId, "user", userId, "reviewer", reviewer.userId()));
        drafts.addVersion(userId, draftId, "sent");
        audit.record(userId, "send_draft", "document_draft", draftId, d.caseId(), Map.of("status", d.status()), Map.of("status", "in_review", "reviewer", reviewer.name(), "warnings", findings.size(), "aiComparedWithSources", Boolean.TRUE.equals(data.get("compared"))), "Document sent for review");
        notifications.tell(userId, reviewer.userId(), d.caseId(), null, Code.DOCUMENT_SENT);
    }

    private static Problem privacy() {
        return new Problem(HttpStatus.CONFLICT, "press_note_reveals", "This press note gives away something that must stay private. Run the final check and correct it.");
    }

    /** The text that the user was looking at, locked until the end of the transaction. */
    private Draft locked(UUID userId, UUID draftId, Map<String, Object> data) {
        drafts.open(userId, draftId);
        Draft d = drafts.find(draftId, true).orElseThrow();
        if (!(data.get("revision") instanceof Number n) || n.intValue() != d.revision()) throw DraftService.changed();
        return d;
    }

    private Draft requireReviewer(UUID userId, Draft d) {
        if (drafts.wroteOn(userId, d)) throw new Problem(HttpStatus.FORBIDDEN, "own_document", "Nobody reviews a document they wrote or changed themselves");
        if (!d.status().equals("in_review")) throw new Problem(HttpStatus.CONFLICT, "document_not_in_review", "This document is not waiting for a review");
        if (!drafts.isReviewer(userId, d)) throw new Problem(HttpStatus.FORBIDDEN, "not_the_reviewer", "Another officer reviews this document");
        return d;
    }

    /** data: blockId and body. */
    @Transactional
    public void comment(UUID userId, UUID draftId, Map<String, Object> data) {
        Draft d = requireReviewer(userId, drafts.open(userId, draftId));
        FieldReader form = new FieldReader(clock);
        String body = form.text("body", data.get("body"), true, 1000);
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        Map<String, Object> block = d.content().stream().filter(b -> b.get("id").equals(data.get("blockId"))).findFirst().orElseThrow(DraftService::changed);
        String quote = Blocks.plain(block).replaceAll("\\s+", " ").strip();
        jdbc.update("insert into docs.draft_comments(draft_id, block_id, quote, body, written_by) values (:draft, :block, :quote, :body, :user)",
                Map.of("draft", draftId, "block", block.get("id"), "quote", quote.length() > 160 ? quote.substring(0, 159) + "…" : quote, "body", body, "user", userId));
        audit.record(userId, "comment_draft", "document_draft", draftId, d.caseId(), null, Map.of("comment", body), "Comment on a paragraph");
    }

    @Transactional
    public void resolve(UUID userId, UUID draftId, UUID commentId) {
        Draft d = drafts.requireEditor(userId, draftId);
        if (jdbc.update("update docs.draft_comments set resolved_at = now(), resolved_by = :user where comment_id = :id and draft_id = :draft and resolved_at is null", Map.of("id", commentId, "draft", draftId, "user", userId)) == 1)
            audit.record(userId, "resolve_draft_comment", "document_draft", draftId, d.caseId(), null, Map.of("comment", commentId.toString()), "Comment dealt with");
    }

    /** data: revision, decision ("approve" or "return") and comments. */
    @Transactional
    public void decide(UUID userId, UUID draftId, Map<String, Object> data) {
        Draft d = requireReviewer(userId, locked(userId, draftId, data));
        access.requireOpen(userId, d.caseId());
        boolean approve = "approve".equals(data.get("decision"));
        FieldReader form = new FieldReader(clock);
        if (!approve && !"return".equals(data.get("decision"))) form.errors.put("decision", "unknown_choice");
        boolean commented = !jdbc.queryForList("select 1 from docs.draft_comments where draft_id = :id and resolved_at is null", Map.of("id", draftId)).isEmpty();
        String comments = form.text("comments", data.get("comments"), !approve && !commented, 2000);
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        MapSqlParameterSource values = new MapSqlParameterSource("id", draftId).addValue("user", userId).addValue("comments", comments, java.sql.Types.VARCHAR);
        Map<String, Object> after = new LinkedHashMap<>();
        if (approve) {
            access.requireNotAwaitingClosure(d.caseId());
            List<DraftCheck.Finding> findings = drafts.findings(userId, d);
            if (findings.stream().anyMatch(f -> "send".equals(f.blocks()))) throw privacy();
            if (findings.stream().anyMatch(f -> "approve".equals(f.blocks()))) throw new Problem(HttpStatus.CONFLICT, "document_unfinished", "Parts of this document still say [To be completed]. Return it with comments.");
            String no = numbers.next(Numbers.Series.DOCUMENT, LocalDate.now(clock.withZone(FieldReader.INDIA)).getYear());
            byte[] word = drafts.word(d, no), made = pdf.pdf(word);
            CaseFiles.Approved stored = files.recordApproved(userId, d.caseId(), d.type().code, no + " · " + d.title(), fileName(d), word, made, Blocks.all(d.content()));
            values.addValue("no", no).addValue("document", stored.documentId());
            jdbc.update("update docs.drafts set status = 'approved', decided_by = :user, decided_at = now(), decision_comments = :comments, document_no = :no, document_id = :document, updated_at = now() where draft_id = :id", values);
            after.putAll(Map.of("status", "approved", "documentNo", no, "pdfSha256", stored.pdfSha256(), "wordSha256", stored.wordSha256()));
        } else {
            jdbc.update("update docs.drafts set status = 'returned', decided_by = :user, decided_at = now(), decision_comments = :comments, updated_at = now() where draft_id = :id", values);
            after.put("status", "returned");
        }
        audit.record(userId, approve ? "approve_draft" : "return_draft", "document_draft", draftId, d.caseId(), Map.of("status", "in_review"), after, comments == null ? approve ? "Approved" : "Returned with comments on paragraphs" : comments);
        for (UUID to : new LinkedHashSet<>(List.of(d.sentBy(), d.author()))) notifications.tell(userId, to, d.caseId(), null, approve ? Code.DOCUMENT_APPROVED : Code.DOCUMENT_RETURNED);
    }

    /** Case number and type, such as ACB-2026-00101_Witness-notice. A case number may have slashes, a file name may not. */
    private String fileName(Draft d) {
        String type = d.type().code.replace('_', '-');
        return jdbc.queryForObject("select case_no from casework.cases where case_id = :id", Map.of("id", d.caseId()), String.class).replaceAll("[^\\p{L}\\p{Nd}-]+", "-") + "_" + Character.toUpperCase(type.charAt(0)) + type.substring(1);
    }

    record FileToSend(String name, String mime, byte[] content) {
    }

    /** format: docx or pdf. An approved document is sent exactly as it was stored. */
    @Transactional
    public FileToSend file(UUID userId, UUID draftId, String format) {
        Draft d = drafts.open(userId, draftId);
        boolean word = "docx".equals(format);
        if (!word && !"pdf".equals(format)) throw new Problem(HttpStatus.BAD_REQUEST, "unknown_format", "Choose Word or PDF");
        String mime = word ? WordFile.MIME : "application/pdf", name = fileName(d);
        byte[] content;
        if (d.documentId() != null) content = files.approvedFile(userId, d.documentId(), mime);
        else {
            content = drafts.word(d, null);
            if (!word) content = pdf.pdf(content);
        }
        audit.record(userId, "download_draft", "document_draft", draftId, d.caseId(), null, Map.of("format", format, "status", d.status(), "revision", d.revision()), "Document downloaded");
        return new FileToSend(name + "." + format, mime, content);
    }
}
