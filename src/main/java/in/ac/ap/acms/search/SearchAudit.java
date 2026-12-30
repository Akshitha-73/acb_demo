package in.ac.ap.acms.search;

import in.ac.ap.acms.search.PassageSearch.Filters;
import in.ac.ap.acms.search.PassageSearch.Result;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Records who searched, when, the question, which documents and case details came back and how it ended. The AI's answer is not stored. */
@Component
public class SearchAudit {
    private final JdbcTemplate jdbc;

    public SearchAudit(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void record(UUID userId, String question, Filters filters, List<Result> results, String outcome) {
        String documentIds = String.join(",", results.stream().filter(r -> !r.caseRecord()).map(r -> r.documentId().toString()).distinct().toList());
        write(userId, question, filters, documentIds, String.join(",", results.stream().filter(Result::caseRecord).map(r -> r.caseUuid().toString()).toList()), outcome);
    }

    /** An answer from the recorded details of one case. The values are not in the audit log. */
    public void record(UUID userId, String question, Filters filters, UUID caseId, String outcome) {
        write(userId, question, filters, "", Objects.toString(caseId, ""), outcome);
    }

    private void write(UUID userId, String question, Filters filters, String documentIds, String caseIds, String outcome) {
        jdbc.update("""
                        insert into audit.events(actor_user_id, action, resource_type, reason, result, after_data)
                        values (?, 'document_search', 'document_search', 'AI document search', ?,
                                jsonb_build_object('question', ?::text, 'filters', jsonb_strip_nulls(jsonb_build_object(
                                    'caseType', ?::text, 'stage', ?::text, 'unitId', ?::text, 'from', ?::text, 'to', ?::text, 'documentId', ?::text, 'caseId', ?::text, 'documentType', ?::text)),
                                    'documentIds', to_jsonb(coalesce(string_to_array(nullif(?, ''), ','), '{}')),
                                    'caseRecords', to_jsonb(coalesce(string_to_array(nullif(?, ''), ','), '{}'))))""",
                userId, outcome, question, filters.caseType(), filters.stage(), text(filters.unitId()), text(filters.from()), text(filters.to()), text(filters.documentId()), text(filters.caseId()), filters.documentType(), documentIds, caseIds);
    }

    /** The note is kept as the reason, which the audit page shows only to people who can open the case. */
    public void reportWrong(UUID userId, String question, UUID documentId, UUID caseId, String note) {
        jdbc.update("""
                insert into audit.events(actor_user_id, action, resource_type, resource_id, case_id, reason, result, after_data)
                values (?, 'wrong_answer_reported', 'ai_answer', ?, ?, ?, 'success', jsonb_build_object('question', ?::text))""", userId, documentId, caseId, note, question);
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }
}
