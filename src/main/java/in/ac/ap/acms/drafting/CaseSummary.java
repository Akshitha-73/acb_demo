package in.ac.ap.acms.drafting;

import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.drafting.CaseRecord.Details;
import in.ac.ap.acms.search.KeyLines;
import in.ac.ap.acms.search.SectionWriter;
import in.ac.ap.acms.search.SectionWriter.Found;
import in.ac.ap.acms.search.SectionWriter.Result;
import in.ac.ap.acms.search.SectionWriter.Sentence;
import in.ac.ap.acms.search.SectionWriter.Source;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * The part of a case summary that comes from its documents: at most three checked sentences, one document at a time, because the small model mixes up many papers.
 * Each sentence passes the same source check as a drafted document. Where the AI writes none, a line of the document is quoted.
 * Everything else on the summary comes from the database, not from here. The text is not stored.
 */
@Service
class CaseSummary {
    /** One line for the browser: a document that is being read, or a checked sentence. A quoted one is copied from the document, not written by the AI. */
    interface Lines {
        void document(String title, int no, int of);

        void sentence(Sentence sentence, boolean quoted);
    }

    /** version changes when anything in the case changes. */
    record State(String version, String madeAt) {
    }

    private static final String TOPIC = "what this paper records: who did what, when, where and with what result";
    private static final int SENTENCES = 3, PIECES = 5, DOCUMENTS_FOR_AI = 5;
    /** What a summary is made from. */
    private static final List<String> TABLES = List.of("casework.cases", "casework.case_registrations", "casework.case_parties", "casework.case_legal_sections", "casework.case_assignments", "casework.trap_details", "casework.da_details",
            "casework.misconduct_details", "casework.surprise_check_details", "casework.discreet_enquiry_details", "casework.regular_enquiry_details", "workflow.case_stages", "workflow.tasks", "workflow.events",
            "workflow.escalations", "workflow.closure_requests", "workflow.deadline_extensions", "docs.evidence_items", "docs.documents");
    private static final String VERSION = "select md5(concat_ws('|', " + String.join(", ", TABLES.stream().map(t -> "(select string_agg(md5(to_jsonb(x)::text), ',' order by md5(to_jsonb(x)::text)) from " + t + " x where x.case_id = :id)").toList())
            + ")) version, to_char(now() at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') made_at";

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

    /** To show when a summary was made, and to see later whether the case has changed. */
    State state(UUID userId, UUID caseId) {
        access.requireReader(userId, caseId);
        return jdbc.queryForObject(VERSION, Map.of("id", caseId), (r, i) -> new State(r.getString(1), r.getString(2)));
    }

    Result write(UUID userId, Details c, Lines lines) {
        // Notices to witnesses and to the press say little about the case on purpose, so they come last.
        List<UUID> documents = jdbc.queryForList("""
                select d.document_id from docs.documents d where d.case_id = :id and d.status = 'active'
                  and exists (select 1 from docs.text_chunks t where t.document_version_id = d.current_version_id and t.text_content ~ '\\S')
                order by d.document_type in ('witness_notice', 'press_note', 'transfer_receipt'), d.created_at, d.title""", Map.of("id", c.caseId()), UUID.class);
        Map<UUID, List<Source>> pieces = new LinkedHashMap<>();
        documents.forEach(d -> pieces.put(d, new ArrayList<>()));
        for (Source s : writer.passages(userId, documents, null)) pieces.get(s.documentId()).add(s);
        pieces.values().removeIf(List::isEmpty);
        List<List<Source>> read = List.copyOf(pieces.values());
        StringBuilder written = new StringBuilder();
        Set<Integer> done = new HashSet<>();
        int[] sentences = new int[1];
        int removed = 0, most = Math.max(1, Math.ceilDiv(SENTENCES, Math.max(1, read.size())));
        boolean available = true;
        for (int no = 0; no < Math.min(DOCUMENTS_FOR_AI, read.size()) && available && sentences[0] < SENTENCES; no++) {
            List<Source> own = read.get(no);
            // English sentences about a Telugu paper cannot be checked, so a line of it is quoted below.
            if (own.getFirst().text().codePoints().anyMatch(x -> x >= 0x0C00 && x <= 0x0C7F)) continue;
            lines.document(own.getFirst().title(), no + 1, read.size());
            int before = sentences[0], place = no;
            Result result = writer.write(TOPIC, null, written.toString(), most, own.subList(0, Math.min(PIECES, own.size())), DraftService.roles(c), check.allowed(DraftType.OTHER_DOCUMENT, c), s -> {
                // The small model often writes one sentence more than it is asked for.
                if (sentences[0] == SENTENCES || sentences[0] - before == most) return;
                written.append(s.text()).append(" ");
                lines.sentence(s, false);
                sentences[0]++;
                done.add(place);
            });
            removed += result.removed();
            available = !result.outcome().equals("ai_unavailable");
        }
        for (int no = 0; no < read.size() && sentences[0] < SENTENCES; no++) {
            if (done.contains(no)) continue;
            List<Source> own = read.get(no);
            for (String line : KeyLines.of(own.stream().map(Source::text).toList(), Math.min(most, SENTENCES - sentences[0]), written.toString())) {
                Integer page = own.stream().filter(s -> s.text().contains(line)).map(Source::page).filter(Objects::nonNull).findFirst().orElse(null);
                lines.sentence(new Sentence(line, List.of(new Found(own.getFirst().documentId(), own.getFirst().title(), page, line, false))), true);
                sentences[0]++;
            }
        }
        return new Result(!available ? "ai_unavailable" : sentences[0] == 0 ? "nothing_supported" : "written", sentences[0], removed);
    }

    void record(UUID userId, UUID caseId, String outcome, int sentences, int removed) {
        audit.record(userId, "summarise_case", "case", caseId, caseId, null, Map.of("outcome", outcome, "sentences", sentences, "removed", removed), "AI summary of a case. The text is not in the audit log.");
    }
}
