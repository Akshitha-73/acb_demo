package in.ac.ap.acms.search;

import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.search.PassageSearch.Filters;
import in.ac.ap.acms.search.PassageSearch.Results;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/ai/search")
public class SearchController {
    static final String NOTHING_FOUND = "No matching information found in documents you can access.";
    static final String KEYWORDS_ONLY = "The AI service is not available. These are keyword matches only.";
    private static final int MAX_QUESTION = 500;

    public record SearchRequest(String question, String caseType, String stage, UUID unitId, LocalDate from, LocalDate to) {
    }

    private final PassageSearch search;
    private final SearchAudit audit;
    private final CurrentUser currentUser;

    public SearchController(PassageSearch search, SearchAudit audit, CurrentUser currentUser) {
        this.search = search;
        this.audit = audit;
        this.currentUser = currentUser;
    }

    @GetMapping("/filters")
    public Map<String, Object> filters() {
        return search.filterChoices(currentUser.requireId());
    }

    @PostMapping
    public Map<String, Object> search(@RequestBody SearchRequest request) {
        UUID userId = currentUser.requireId();
        String question = request.question() == null ? "" : request.question().replace("\u0000", "").trim();
        if (question.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Type a question first");
        if (question.length() > MAX_QUESTION) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Keep the question under " + MAX_QUESTION + " characters");
        Filters filters = new Filters(blankToNull(request.caseType()), blankToNull(request.stage()), request.unitId(), request.from(), request.to());

        Results results = search.search(userId, question, filters);
        boolean found = !results.passages().isEmpty();
        audit.record(userId, question, filters, results.passages(), !results.aiAvailable() ? "ai_unavailable" : found ? "found" : "not_found");

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("aiAvailable", results.aiAvailable());
        response.put("message", !found ? NOTHING_FOUND : results.aiAvailable() ? null : KEYWORDS_ONLY);
        response.put("results", results.passages());
        return response;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
