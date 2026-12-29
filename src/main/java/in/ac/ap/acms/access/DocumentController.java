package in.ac.ap.acms.access;

import in.ac.ap.acms.Problem;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Every route that returns document text. Each query joins visible_cases, so blocked documents never leave the database. */
@RestController
@RequestMapping("/api/documents")
public class DocumentController {
    private final NamedParameterJdbcTemplate jdbc;
    private final CurrentUser currentUser;

    public DocumentController(NamedParameterJdbcTemplate jdbc, CurrentUser currentUser) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
    }

    @GetMapping
    @Needs("document:read")
    public List<Map<String, Object>> list() {
        return jdbc.queryForList(CaseAccess.WITH_VISIBLE_CASES + """
                select d.document_id::text id, d.title name, c.case_id::text "caseUuid", c.case_no "caseId", d.document_type type,
                       coalesce(d.classification, 'Unclassified') classification, d.created_at::date::text "date"
                from docs.documents d
                join visible_cases v on v.case_id = d.case_id
                join casework.cases c on c.case_id = d.case_id
                where d.status = 'active'
                order by c.case_no like 'DEMO-%' desc, c.case_no desc, d.title
                """, Map.of("userId", currentUser.requireId()));
    }

    /** A blocked document and a missing one look the same: 404. Opening one is recorded. If that fails, nothing is returned. */
    @GetMapping("/{id}")
    @Needs("document:read")
    @Transactional
    public Map<String, Object> open(@PathVariable String id) {
        UUID userId = currentUser.requireId();
        Problem notFound = new Problem(HttpStatus.NOT_FOUND, "document_not_found", "Document not found");
        UUID documentId;
        try {
            documentId = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            throw notFound;
        }
        Map<String, Object> params = Map.of("userId", userId, "documentId", documentId);
        List<Map<String, Object>> rows = jdbc.queryForList(CaseAccess.WITH_VISIBLE_CASES + """
                select d.document_id::text id, d.title name, c.case_id::text "caseUuid", c.case_no "caseId", d.document_type type,
                       coalesce(d.classification, 'Unclassified') classification
                from docs.documents d
                join visible_cases v on v.case_id = d.case_id
                join casework.cases c on c.case_id = d.case_id
                where d.document_id = :documentId and d.status = 'active'
                """, params);
        if (rows.isEmpty()) throw notFound;
        Map<String, Object> document = new LinkedHashMap<>(rows.getFirst());
        document.put("pages", jdbc.queryForList("""
                select tc.page_from page, tc.text_content text from docs.documents d
                join docs.text_chunks tc on tc.document_version_id = d.current_version_id
                where d.document_id = :documentId order by tc.chunk_no
                """, params));
        jdbc.update("""
                insert into docs.document_access_events(document_id, document_version_id, user_id, action, purpose)
                select document_id, current_version_id, :userId, 'view', 'Opened in ACMS' from docs.documents where document_id = :documentId
                """, params);
        return document;
    }
}
