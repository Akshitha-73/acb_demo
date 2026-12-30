package in.ac.ap.acms.drafting;

import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.drafting.CaseRecord.Details;
import in.ac.ap.acms.search.KeyLines;
import in.ac.ap.acms.search.SectionWriter;
import in.ac.ap.acms.search.SectionWriter.Result;
import in.ac.ap.acms.search.SectionWriter.Sentence;
import in.ac.ap.acms.search.SectionWriter.Source;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * The written part of a case summary: a few sentences about each document of the case, one document at a time, because the small model mixes up many papers.
 * Each sentence passes the same source check as a drafted document. If few do, key lines of the document are quoted as well.
 * Dates, officers, tasks and evidence on the summary page come from the database, not from here. The text is not stored.
 */
@Service
class CaseSummary {
    /** One line for the browser: a document that is being read, a checked sentence, or a quote. */
    interface Lines {
        void document(UUID id, String title, int no, int of);

        void sentence(UUID document, Sentence sentence);

        void quote(UUID document, List<String> lines);
    }

    private static final String TOPIC = "what this paper records: who did what, when, where and with what result";
    /** More than these are not read by the AI. The page says so. */
    private static final int DOCUMENTS = 20, PIECES = 15, PIECES_AT_ONCE = 5, SENTENCES = 3, ENOUGH = 4, MOST = 8, LETTERS_PER_LINE = 500;

    private final NamedParameterJdbcTemplate jdbc;
    private final CaseAccess access;
    private final CaseRecord records;
    private final SectionWriter writer;
    private final DraftCheck check;
    private final AuditLog audit;

    CaseSummary(NamedParameterJdbcTemplate jdbc, CaseAccess access, CaseRecord records, SectionWriter writer, DraftCheck check, AuditLog audit) {
        this.jdbc = jdbc;
        this.access = access;
        this.records = records;
        this.writer = writer;
        this.check = check;
        this.audit = audit;
    }

    /** A case that the user cannot open looks like one that does not exist. */
    Details open(UUID userId, UUID caseId) {
        access.requireReader(userId, caseId);
        return records.read(caseId);
    }

    Result write(UUID userId, Details c, Lines lines) {
        List<Map<String, Object>> documents = jdbc.queryForList("""
                select d.document_id, d.title from docs.documents d where d.case_id = :id and d.status = 'active'
                  and exists (select 1 from docs.text_chunks t where t.document_version_id = d.current_version_id and t.text_content ~ '\\S') order by d.created_at, d.title""", Map.of("id", c.caseId()));
        Map<UUID, List<Source>> pieces = new HashMap<>();
        for (Source s : writer.passages(userId, documents.stream().map(d -> (UUID) d.get("document_id")).toList(), null)) pieces.computeIfAbsent(s.documentId(), x -> new ArrayList<>()).add(s);
        List<Map<String, Object>> read = documents.subList(0, Math.min(DOCUMENTS, documents.size()));
        StringBuilder written = new StringBuilder();
        int sentences = 0, removed = 0;
        boolean available = true;
        for (int no = 1; no <= read.size(); no++) {
            UUID id = (UUID) read.get(no - 1).get("document_id");
            List<Source> own = pieces.getOrDefault(id, List.of());
            if (own.isEmpty()) continue;
            lines.document(id, (String) read.get(no - 1).get("title"), no, documents.size());
            StringBuilder about = new StringBuilder();
            int before = sentences;
            List<String> texts = own.stream().map(Source::text).toList();
            // English sentences about a Telugu paper cannot be checked, so its own lines are quoted.
            boolean telugu = texts.getFirst().codePoints().anyMatch(x -> x >= 0x0C00 && x <= 0x0C7F);
            for (int from = 0; available && !telugu && from < Math.min(PIECES, own.size()); from += PIECES_AT_ONCE) {
                Result result = writer.write(TOPIC, null, written.toString(), SENTENCES, own.subList(from, Math.min(from + PIECES_AT_ONCE, own.size())), DraftService.roles(c), check.allowed(DraftType.OTHER_DOCUMENT, c), s -> {
                    written.append(s.text()).append(" ");
                    about.append(s.text()).append(" ");
                    lines.sentence(id, s);
                });
                sentences += result.sentences();
                removed += result.removed();
                available = !result.outcome().equals("ai_unavailable");
            }
            List<String> key = KeyLines.of(texts, Math.max(0, Math.clamp(texts.stream().mapToInt(String::length).sum() / LETTERS_PER_LINE + ENOUGH - 1, ENOUGH, MOST) - (sentences - before)), about.toString());
            if (!key.isEmpty()) lines.quote(id, key);
        }
        return new Result(!available ? "ai_unavailable" : read.isEmpty() ? "nothing_supported" : "written", sentences, removed);
    }

    void record(UUID userId, UUID caseId, String outcome, int sentences, int removed) {
        audit.record(userId, "summarise_case", "case", caseId, caseId, null, Map.of("outcome", outcome, "sentences", sentences, "removed", removed), "AI summary of a case. The text is not in the audit log.");
    }
}
