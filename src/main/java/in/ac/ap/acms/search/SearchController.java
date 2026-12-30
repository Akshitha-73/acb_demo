package in.ac.ap.acms.search;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.access.Needs;
import in.ac.ap.acms.search.AnswerWriter.Answer;
import in.ac.ap.acms.search.AnswerWriter.Arranged;
import in.ac.ap.acms.search.PassageSearch.Filters;
import in.ac.ap.acms.search.PassageSearch.Results;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/ai/search")
public class SearchController {
    static final String NOTHING_FOUND = "No matching information found in documents you can access.";
    static final String KEYWORDS_ONLY = "The AI service is not available. These are keyword matches only.";
    private static final int MAX_QUESTION = 500, MAX_DOCUMENTS = 2000;

    public record SearchRequest(String question, String caseType, String stage, UUID unitId, LocalDate from, LocalDate to, UUID documentId, UUID caseId, String documentType, Boolean documentsOnly) {
    }

    public record WrongAnswer(String question, UUID documentId, UUID caseId, String note) {
    }

    public record Documents(List<UUID> ids) {
    }

    private final PassageSearch search;
    private final SearchAudit audit;
    private final AnswerWriter writer;
    private final DocumentIndexer indexer;
    private final CaseAccess access;
    private final RecordAnswers records;
    private final ObjectMapper json;
    private final CurrentUser currentUser;

    public SearchController(PassageSearch search, SearchAudit audit, AnswerWriter writer, DocumentIndexer indexer, CaseAccess access, RecordAnswers records, ObjectMapper json, CurrentUser currentUser) {
        this.search = search;
        this.audit = audit;
        this.writer = writer;
        this.indexer = indexer;
        this.access = access;
        this.records = records;
        this.json = json;
        this.currentUser = currentUser;
    }

    @GetMapping("/filters")
    @Needs("document:read")
    public Map<String, Object> filters() {
        return search.filterChoices(currentUser.requireId());
    }

    @PostMapping
    @Needs("document:read")
    public Map<String, Object> search(@RequestBody SearchRequest request) {
        UUID userId = currentUser.requireId();
        String question = questionFrom(request);
        Filters filters = filtersFrom(request);
        Results results = search.search(userId, question, filters);
        boolean found = !results.passages().isEmpty();
        audit.record(userId, question, filters, results.passages(), !results.aiAvailable() ? "ai_unavailable" : found ? "found" : "not_found");

        return passages(results);
    }

    /**
     * Sends one JSON object per line: first "passages", then each "sentence" as soon as it has been checked
     * against the passages, then "done" with the whole answer. A question about one whole document also sends "progress".
     * A question about the recorded details of one case gets only one object, "record", with values from the database. The AI and the documents are not used.
     */
    @PostMapping(value = "/answer", produces = "application/x-ndjson")
    @Needs("document:read")
    public ResponseEntity<StreamingResponseBody> answer(@RequestBody SearchRequest request, HttpServletResponse servletResponse) {
        UUID userId = currentUser.requireId();
        String question = questionFrom(request);
        Filters filters = filtersFrom(request);
        // A filter on documents or a chosen document means that the user wants to read documents.
        RecordAnswers.Answer record = Boolean.TRUE.equals(request.documentsOnly()) || filters.documentId() != null || filters.documentType() != null ? null : records.of(userId, question, filters.caseId()).orElse(null);
        if (record != null) {
            audit.record(userId, question, filters, record.caseId(), record.outcome());
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("type", "record");
            line.put("record", record);
            return ResponseEntity.ok().header("Cache-Control", "no-store").contentType(MediaType.parseMediaType("application/x-ndjson")).body(out -> send(out, servletResponse, line));
        }
        WholeDocument document = filters.documentId() == null ? null : search.wholeDocument(userId, filters.documentId());
        boolean whole = document != null && !document.passages().isEmpty() && WholeDocument.isAsked(question, document.passages().getFirst().title());
        Arranged arranged = whole ? new Arranged(new Results(document.passages(), true, Set.of()), 0) : writer.arrange(search.search(userId, question, filters));
        Results results = arranged.results();
        StreamingResponseBody body = out -> {
            String outcome = "stopped";
            try {
                Map<String, Object> first = passages(results);
                first.put("type", "passages");
                send(out, servletResponse, first);
                Answer answer = results.passages().isEmpty() ? new Answer(results.aiAvailable() ? "not_found" : "ai_unavailable", NOTHING_FOUND)
                        : !results.aiAvailable() ? new Answer("ai_unavailable", KEYWORDS_ONLY)
                        : whole ? writer.summarise(question, document, text -> send(out, servletResponse, Map.of("type", "sentence", "text", text)),
                                (part, parts) -> send(out, servletResponse, Map.of("type", "progress", "part", part, "parts", parts)))
                        : writer.write(question, arranged, text -> send(out, servletResponse, Map.of("type", "sentence", "text", text)));
                outcome = answer.outcome();
                Map<String, Object> done = new LinkedHashMap<>();
                done.put("type", "done");
                done.put("outcome", outcome);
                done.put("message", answer.message());
                done.put("answer", answer.text());
                done.put("citations", answer.citations());
                SourceLines.Shown shown = SourceLines.of(answer.text(), results.passages());
                done.put("sources", shown.sources());
                done.put("differences", shown.differences());
                done.put("correctedCitations", answer.corrected());
                done.put("removedSentences", answer.removed());
                send(out, servletResponse, done);
            } catch (AnswerWriter.ClientGoneException e) {
                // The user closed the page or asked something else.
            } finally {
                audit.record(userId, question, filters, results.passages(), outcome);
            }
        };
        return ResponseEntity.ok().header("Cache-Control", "no-store").contentType(MediaType.parseMediaType("application/x-ndjson")).body(body);
    }

    /**
     * Somebody says that an answer was wrong. It goes to the audit log, under the case of the first source, so that only people who can open
     * that case can read it. The answer itself is not stored, as for every search.
     */
    @PostMapping("/report")
    @Needs("document:read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void report(@RequestBody WrongAnswer wrong) {
        UUID userId = currentUser.requireId();
        String question = clean(wrong.question()), note = clean(wrong.note());
        if (question.isEmpty() || question.length() > MAX_QUESTION) throw new Problem(HttpStatus.BAD_REQUEST, "report_question", "The question is missing or too long");
        if (note.isEmpty() || note.length() > MAX_QUESTION) throw new Problem(HttpStatus.BAD_REQUEST, "report_note", "Say what is wrong, in at most 500 characters");
        UUID caseId = wrong.documentId() == null ? wrong.caseId() : search.caseOf(userId, wrong.documentId())
                .orElseThrow(() -> new Problem(HttpStatus.NOT_FOUND, "document_not_found", "Document not found"));
        if (wrong.documentId() == null && caseId != null) access.requireReader(userId, caseId);
        audit.reportWrong(userId, question, wrong.documentId(), caseId, note);
    }

    /** Whether the AI search can find these documents yet. Documents that the user cannot open are left out. */
    @PostMapping("/states")
    @Needs("document:read")
    public List<DocumentIndexer.State> states(@RequestBody Documents documents) {
        List<UUID> ids = documents.ids() == null ? List.of() : documents.ids();
        if (ids.size() > MAX_DOCUMENTS || ids.stream().anyMatch(java.util.Objects::isNull)) throw new Problem(HttpStatus.BAD_REQUEST, "too_many_documents", "Too many documents at once");
        return indexer.states(search.readable(currentUser.requireId(), ids));
    }

    private static String clean(String text) {
        return text == null ? "" : text.replace("\u0000", "").trim();
    }

    /** Flushes the response itself: Spring ignores flush() on the stream, which would hold everything back until the end. */
    private void send(OutputStream out, HttpServletResponse servletResponse, Map<String, Object> line) {
        byte[] bytes = (json.writeValueAsString(line) + "\n").getBytes(StandardCharsets.UTF_8);
        try {
            out.write(bytes);
            servletResponse.flushBuffer();
        } catch (IOException e) {
            throw new AnswerWriter.ClientGoneException(e);
        }
    }

    private static Map<String, Object> passages(Results results) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("aiAvailable", results.aiAvailable());
        response.put("message", results.passages().isEmpty() ? NOTHING_FOUND : results.aiAvailable() ? null : KEYWORDS_ONLY);
        response.put("results", results.passages());
        return response;
    }

    private static String questionFrom(SearchRequest request) {
        String question = request.question() == null ? "" : request.question().replace("\u0000", "").trim();
        if (question.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Type a question first");
        if (question.length() > MAX_QUESTION) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Keep the question under " + MAX_QUESTION + " characters");
        return question;
    }

    private static Filters filtersFrom(SearchRequest request) {
        return new Filters(blankToNull(request.caseType()), blankToNull(request.stage()), request.unitId(), request.from(), request.to(), request.documentId(), request.caseId(), blankToNull(request.documentType()));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
