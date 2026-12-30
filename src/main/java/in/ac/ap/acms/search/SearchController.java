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

    public record SearchRequest(String question, String caseType, String stage, UUID unitId, LocalDate from, LocalDate to, UUID documentId, UUID caseId, String documentType, Boolean documentsOnly,
                                Boolean chat, UUID chatId, UUID replaces) {
        SearchRequest(String question, SearchRequest r, UUID caseId, UUID documentId) {
            this(question, r.caseType, r.stage, r.unitId, r.from, r.to, documentId, caseId, r.documentType, r.documentsOnly, r.chat, r.chatId, r.replaces);
        }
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
    private final Chats chats;

    public SearchController(PassageSearch search, SearchAudit audit, AnswerWriter writer, DocumentIndexer indexer, CaseAccess access, RecordAnswers records, ObjectMapper json, CurrentUser currentUser, Chats chats) {
        this.search = search;
        this.audit = audit;
        this.writer = writer;
        this.indexer = indexer;
        this.access = access;
        this.records = records;
        this.json = json;
        this.currentUser = currentUser;
        this.chats = chats;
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
     * With "chat", the first line is "chat": where the question is kept, how it was understood and which case the chat talks about. The rest is the same.
     */
    @PostMapping(value = "/answer", produces = "application/x-ndjson")
    @Needs("document:read")
    public ResponseEntity<StreamingResponseBody> answer(@RequestBody SearchRequest request, HttpServletResponse servletResponse) {
        UUID userId = currentUser.requireId();
        String typed = questionFrom(request);
        Talk talk = Boolean.TRUE.equals(request.chat()) ? talk(userId, typed, request) : null;
        if (talk != null && talk.choices() != null) {
            audit.record(userId, typed, filtersFrom(request), (UUID) null, "which_case");
            return lines(out -> talk.last(out, servletResponse, whichCase(talk.choices()), "which_case", List.of(), Map.of()));
        }
        String question = talk == null ? typed : talk.reading().asked();
        Filters filters = filtersFrom(talk == null ? request : talk.request());
        // A filter on documents or a chosen document means that the user wants to read documents.
        RecordAnswers.Answer record = Boolean.TRUE.equals(request.documentsOnly()) || filters.documentId() != null || filters.documentType() != null ? null : records.of(userId, question, filters.caseId()).orElse(null);
        if (record != null) {
            audit.record(userId, typed, filters, record.caseId(), record.outcome());
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("type", "record");
            line.put("record", record);
            if (talk == null) return lines(out -> send(out, servletResponse, line));
            if (record.caseId() == null) return lines(out -> talk.last(out, servletResponse, whichCase(talk.known()), "which_case", List.of(), Map.of()));
            // The number of a linked case is in the answer too.
            List<UUID> cases = chats.visible(userId, FollowUp.numbers(json.writeValueAsString(record.lines()))).values().stream().map(FollowUp.Case::id).toList();
            talk.topic = new FollowUp.Case(record.caseId(), record.caseNo());
            String version = chats.version(record.caseId());
            return lines(out -> talk.last(out, servletResponse, line, record.outcome(), cases, Map.of(record.caseId(), version)));
        }
        WholeDocument document = filters.documentId() == null ? null : search.wholeDocument(userId, filters.documentId());
        boolean whole = document != null && !document.passages().isEmpty() && WholeDocument.isAsked(question, document.passages().getFirst().title());
        Arranged arranged = whole ? new Arranged(new Results(document.passages(), true, Set.of()), 0) : writer.arrange(search.search(userId, question, filters));
        Results results = arranged.results();
        Map<UUID, String> versions = new LinkedHashMap<>();
        if (talk != null) results.passages().forEach(p -> versions.computeIfAbsent(p.caseUuid(), chats::version));
        StreamingResponseBody body = out -> {
            Sender sender = talk == null ? line -> send(out, servletResponse, line) : line -> talk.send(out, servletResponse, line);
            java.util.Set<UUID> restsOn = new java.util.LinkedHashSet<>();
            String outcome = "stopped";
            try {
                Map<String, Object> first = passages(results);
                first.put("type", "passages");
                sender.send(first);
                Answer answer = results.passages().isEmpty() ? new Answer(results.aiAvailable() ? "not_found" : "ai_unavailable", NOTHING_FOUND)
                        : !results.aiAvailable() ? new Answer("ai_unavailable", KEYWORDS_ONLY)
                        : whole ? writer.summarise(question, document, text -> sender.send(Map.of("type", "sentence", "text", text)),
                                (part, parts) -> sender.send(Map.of("type", "progress", "part", part, "parts", parts)))
                        : writer.write(question, arranged, text -> sender.send(Map.of("type", "sentence", "text", text)));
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
                answer.citations().forEach(n -> restsOn.add(results.passages().get(n - 1).caseUuid()));
                if (talk != null) {
                    // One case answered it, so the chat goes on with that case, and says so. Not after "Compare A and B": then "it" could be either.
                    if (talk.topic == null && restsOn.size() == 1 && outcome.equals("answered") && FollowUp.numbers(typed).size() < 2) results.passages().stream().filter(p -> restsOn.contains(p.caseUuid())).findFirst().ifPresent(p -> talk.topic = new FollowUp.Case(p.caseUuid(), p.caseNo()));
                    done.put("caseId", talk.topic == null ? null : talk.topic.id());
                    done.put("caseNo", talk.topic == null ? null : talk.topic.no());
                }
                if (talk == null) send(out, servletResponse, done);
                else {
                    if (!restsOn.isEmpty()) versions.keySet().retainAll(restsOn);
                    talk.last(out, servletResponse, done, outcome, results.passages().stream().map(PassageSearch.Result::caseUuid).toList(), versions);
                }
            } catch (AnswerWriter.ClientGoneException e) {
                // The user closed the page or asked something else.
            } finally {
                audit.record(userId, typed, filters, results.passages(), outcome);
                if (talk != null && !talk.finished) {
                    talk.finish(outcome, results.passages().stream().map(PassageSearch.Result::caseUuid).toList(), versions);
                }
            }
        };
        return ResponseEntity.ok().header("Cache-Control", "no-store").contentType(MediaType.parseMediaType("application/x-ndjson")).body(body);
    }

    private interface Sender {
        void send(Map<String, Object> line);
    }

    private static ResponseEntity<StreamingResponseBody> lines(StreamingResponseBody body) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").contentType(MediaType.parseMediaType("application/x-ndjson")).body(out -> {
            try {
                body.writeTo(out);
            } catch (AnswerWriter.ClientGoneException e) {
                // The user closed the page.
            }
        });
    }

    /** One short question back, with the cases of this chat first. */
    private static Map<String, Object> whichCase(List<FollowUp.Case> choices) {
        return Map.of("type", "record", "record", Map.of("outcome", "which_case", "lines", List.of(), "choices", choices));
    }

    private Talk talk(UUID userId, String typed, SearchRequest request) {
        FollowUp.Earlier earlier = chats.earlier(userId, request.chatId());
        // A chosen document stays chosen, unless the question names another case.
        UUID documentCase = request.documentId() == null ? null : search.caseOf(userId, request.documentId()).orElseThrow(() -> new Problem(HttpStatus.NOT_FOUND, "document_not_found", "Document not found"));
        FollowUp.Case topic = chats.visible(userId, documentCase == null ? request.caseId() : documentCase).orElse(null);
        Map<String, FollowUp.Case> visible = chats.visible(userId, FollowUp.numbers(typed));
        FollowUp.Reading reading = FollowUp.read(typed, topic, visible, earlier, request.replaces() != null);
        boolean keepDocument = documentCase != null && (reading.topic() == null ? FollowUp.numbers(typed).isEmpty() : reading.topic().id().equals(documentCase));
        SearchRequest asked = new SearchRequest(reading.asked(), request, reading.within() == null || keepDocument ? null : reading.within().id(), keepDocument ? request.documentId() : null);
        Map<String, Object> scope = new LinkedHashMap<>();
        if (keepDocument) scope.put("documentId", request.documentId());
        if (reading.within() != null || keepDocument) scope.put("caseNo", reading.topic().no());
        for (var x : new Object[][]{{"caseType", request.caseType()}, {"stage", request.stage()}, {"unitId", request.unitId()}, {"from", request.from()}, {"to", request.to()}, {"documentType", request.documentType()}, {"documentsOnly", request.documentsOnly()}})
            if (x[1] != null && !x[1].toString().isBlank()) scope.put((String) x[0], x[1].toString());
        List<FollowUp.Case> named = new java.util.ArrayList<>(visible.values());
        if (reading.topic() != null) named.add(reading.topic());
        // "What about DEMO-013?" repeats a question about the case before, and its words can say something about that case.
        if (topic != null && reading.rewritten()) named.add(topic);
        Chats.Started started = chats.start(userId, request.chatId(), request.replaces(), typed, reading.asked(), reading.topic(), scope, named);
        return new Talk(reading, asked, started, earlier.known(), scope);
    }

    /** One question of a chat: what is sent to the browser is also kept, without the text that came back only for the search itself. */
    private final class Talk {
        private final FollowUp.Reading reading;
        private final SearchRequest request;
        private final Chats.Started started;
        private final List<FollowUp.Case> known;
        private final Map<String, Object> scope;
        private final List<Map<String, Object>> kept = new java.util.ArrayList<>();
        private final StringBuilder sentences = new StringBuilder();
        private boolean begun, finished;
        private Map<String, Object> progress;
        private FollowUp.Case topic;

        Talk(FollowUp.Reading reading, SearchRequest request, Chats.Started started, List<FollowUp.Case> known, Map<String, Object> scope) {
            this.reading = reading;
            this.request = request;
            this.started = started;
            this.known = known;
            this.scope = scope;
            this.topic = reading.topic();
        }

        FollowUp.Reading reading() {
            return reading;
        }

        SearchRequest request() {
            return request;
        }

        List<FollowUp.Case> known() {
            return known;
        }

        List<FollowUp.Case> choices() {
            return reading.choices();
        }

        /** The answer is kept before its last line is sent, because the next question may follow at once. */
        void last(OutputStream out, HttpServletResponse response, Map<String, Object> line, String outcome, List<UUID> all, Map<UUID, String> restsOn) {
            keep(line);
            finish(outcome, all, restsOn);
            transmit(out, response, line);
        }

        void send(OutputStream out, HttpServletResponse response, Map<String, Object> line) {
            keep(line);
            transmit(out, response, line);
        }

        private void keep(Map<String, Object> line) {
            switch ((String) line.get("type")) {
                case "sentence" -> sentences.append(line.get("text"));
                case "progress" -> progress = line;
                default -> kept.add(line.get("type").equals("passages") ? withoutScores(line) : line);
            }
        }

        private void transmit(OutputStream out, HttpServletResponse response, Map<String, Object> line) {
            if (!begun) {
                begun = true;
                Map<String, Object> first = new LinkedHashMap<>(Map.of("type", "chat", "chatId", started.chatId(), "turnId", started.turnId(), "title", started.title(), "askedAt", started.askedAt(), "switched", reading.switched(), "scope", scope));
                first.put("understood", reading.rewritten() ? reading.asked() : null);
                first.put("caseId", topic == null ? null : topic.id());
                first.put("caseNo", topic == null ? null : topic.no());
                SearchController.this.send(out, response, first);
            }
            SearchController.this.send(out, response, line);
        }

        @SuppressWarnings("unchecked")
        private Map<String, Object> withoutScores(Map<String, Object> passages) {
            Map<String, Object> copy = json.readValue(json.writeValueAsString(passages), Map.class);
            // Similar documents can belong to other cases.
            for (Map<String, Object> r : (List<Map<String, Object>>) copy.get("results")) r.keySet().removeAll(Set.of("similarDocuments", "similarCount", "similarity"));
            return copy;
        }

        void finish(String outcome, List<UUID> all, Map<UUID, String> restsOn) {
            finished = true;
            // A finished answer has the whole text. A summary of a long document, or an answer that was stopped, has only its sentences.
            boolean done = kept.stream().anyMatch(x -> x.get("type").equals("done"));
            if (progress != null) kept.add(done ? kept.size() - 1 : kept.size(), progress);
            if (!done && !sentences.isEmpty()) kept.add(Map.of("type", "sentence", "text", sentences.toString()));
            chats.finish(started, outcome, kept, all, restsOn, topic);
        }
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
