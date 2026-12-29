package in.ac.ap.acms.search;

import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.access.Needs;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Starts indexing and reports progress. Only for users who may change configuration, which means Administrators. */
@RestController
@RequestMapping("/api/admin/search-index")
public class IndexController {
    private final DocumentIndexer indexer;
    private final CurrentUser currentUser;
    private final JdbcTemplate jdbc;

    public IndexController(DocumentIndexer indexer, CurrentUser currentUser, JdbcTemplate jdbc) {
        this.indexer = indexer;
        this.currentUser = currentUser;
        this.jdbc = jdbc;
    }

    @GetMapping
    @Needs("configuration:read")
    public Map<String, Object> status() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("progress", indexer.progress());
        result.putAll(jdbc.queryForMap("""
                select (select count(*) from docs.documents where status = 'active') documents,
                       (select count(*) from docs.search_index_state where status = 'indexed') "indexedDocuments",
                       (select count(*) from docs.search_index_state where status = 'failed') "failedDocuments",
                       (select count(*) from docs.search_passages) passages,
                       (select max(indexed_at) from docs.search_index_state) "lastIndexedAt" """));
        return result;
    }

    @PostMapping
    @Needs("configuration:update")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> start() {
        UUID userId = currentUser.requireId();
        if (!indexer.start()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Indexing is already running");
        jdbc.update("insert into audit.events(actor_user_id, action, resource_type, reason, result) values (?, 'search_index', 'search_index', 'Indexing started', 'success')", userId);
        return status();
    }
}
