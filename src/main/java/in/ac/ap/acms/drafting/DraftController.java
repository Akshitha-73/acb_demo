package in.ac.ap.acms.drafting;

import in.ac.ap.acms.access.CaseVersion;
import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.access.Needs;
import in.ac.ap.acms.drafting.DraftReview.FileToSend;
import in.ac.ap.acms.drafting.DraftService.Work;
import in.ac.ap.acms.search.AnswerWriter;
import in.ac.ap.acms.search.SectionWriter;
import in.ac.ap.acms.search.SectionWriter.Result;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Documents written in the app. Every method checks the access to the case and to the draft again. */
@RestController
@RequestMapping("/api")
public class DraftController {
    private final DraftService drafts;
    private final DraftReview review;
    private final DraftSigning signing;
    private final CaseSummary summary;
    private final CurrentUser currentUser;
    private final ObjectMapper json;

    DraftController(DraftService drafts, DraftReview review, DraftSigning signing, CaseSummary summary, CurrentUser currentUser, ObjectMapper json) {
        this.drafts = drafts;
        this.review = review;
        this.signing = signing;
        this.summary = summary;
        this.currentUser = currentUser;
        this.json = json;
    }

    @GetMapping("/cases/{caseId}/draft-options")
    @Needs("document:read")
    public Map<String, Object> options(@PathVariable UUID caseId, @RequestParam(defaultValue = "") String type) {
        return drafts.options(currentUser.requireId(), caseId, type);
    }

    @PostMapping("/cases/{caseId}/drafts")
    @Needs("document:read")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@PathVariable UUID caseId, @RequestBody Map<String, Object> body) {
        return Map.of("id", drafts.create(currentUser.requireId(), caseId, body).toString());
    }

    @GetMapping("/drafts")
    @Needs("document:read")
    public Map<String, Object> overview() {
        return drafts.overview(currentUser.requireId());
    }

    @GetMapping("/drafts/{id}")
    @Needs("document:read")
    public Map<String, Object> open(@PathVariable UUID id) {
        UUID userId = currentUser.requireId();
        Map<String, Object> page = new LinkedHashMap<>(drafts.page(userId, id));
        page.put("signatory", signing.view(userId, drafts.open(userId, id)));
        return page;
    }

    @PutMapping("/drafts/{id}")
    @Needs("document:read")
    public Map<String, Object> save(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        return Map.of("revision", drafts.save(currentUser.requireId(), id, body));
    }

    @GetMapping("/drafts/{id}/versions")
    @Needs("document:read")
    public List<Map<String, Object>> versions(@PathVariable UUID id) {
        return drafts.versions(currentUser.requireId(), id);
    }

    @PostMapping("/drafts/{id}/versions")
    @Needs("document:read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void saveVersion(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        drafts.saveVersion(currentUser.requireId(), id, body);
    }

    @GetMapping("/drafts/{id}/versions/{no}")
    @Needs("document:read")
    public Map<String, Object> version(@PathVariable UUID id, @PathVariable int no) {
        return drafts.version(currentUser.requireId(), id, no);
    }

    @PostMapping("/drafts/{id}/versions/{no}/restore")
    @Needs("document:read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void restore(@PathVariable UUID id, @PathVariable int no, @RequestBody Map<String, Object> body) {
        drafts.restore(currentUser.requireId(), id, no, body);
    }

    @GetMapping("/drafts/{id}/check")
    @Needs("document:read")
    public List<DraftCheck.Finding> check(@PathVariable UUID id) {
        return drafts.check(currentUser.requireId(), id);
    }

    @PostMapping("/drafts/{id}/case-seen")
    @Needs("document:read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void caseSeen(@PathVariable UUID id) {
        drafts.caseSeen(currentUser.requireId(), id);
    }

    @PostMapping("/drafts/{id}/send")
    @Needs("document:read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void send(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        review.send(currentUser.requireId(), id, body);
    }

    @PostMapping("/drafts/{id}/comments")
    @Needs("document:read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void comment(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        review.comment(currentUser.requireId(), id, body);
    }

    @PostMapping("/drafts/{id}/comments/{commentId}/resolve")
    @Needs("document:read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resolve(@PathVariable UUID id, @PathVariable UUID commentId) {
        review.resolve(currentUser.requireId(), id, commentId);
    }

    @PostMapping("/drafts/{id}/decision")
    @Needs("document:read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void decide(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        review.decide(currentUser.requireId(), id, body);
    }

    /** body: user, the ID of the person whose name and rank will be printed. */
    @PutMapping("/drafts/{id}/signatory")
    @Needs("document:read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void signatory(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        signing.choose(currentUser.requireId(), id, body.get("user"));
    }

    @PostMapping("/drafts/{id}/signatory/confirm")
    @Needs("document:read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirmSignatory(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        signing.confirm(currentUser.requireId(), id, body);
    }

    @GetMapping("/drafts/{id}/file")
    @Needs("document:read")
    public ResponseEntity<byte[]> file(@PathVariable UUID id, @RequestParam(defaultValue = "") String format) {
        FileToSend file = review.file(currentUser.requireId(), id, format);
        return ResponseEntity.ok().header("Cache-Control", "no-store").header("X-Content-Type-Options", "nosniff").header("Content-Disposition", ContentDisposition.attachment().filename(file.name(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(file.mime())).body(file.content());
    }

    /** The Word file that the writer has changed. fields: revision. The answer is the result of the final check. */
    @PostMapping("/drafts/{id}/file")
    @Needs("document:read")
    public List<DraftCheck.Finding> upload(@PathVariable UUID id, @RequestParam(defaultValue = "-1") int revision, @RequestParam(required = false) org.springframework.web.multipart.MultipartFile file) throws IOException {
        return drafts.upload(currentUser.requireId(), id, revision, TemplateController.content(file));
    }

    /** One JSON object per line: each "sentence" as soon as it has been checked, then "done". Nothing is put into the document here. Closing the connection stops the AI. */
    @PostMapping(value = "/drafts/{id}/sections/{key}/write", produces = "application/x-ndjson")
    @Needs("document:read")
    public ResponseEntity<StreamingResponseBody> write(@PathVariable UUID id, @PathVariable String key, HttpServletResponse response) {
        return stream(drafts.writeSection(currentUser.requireId(), id, key), response);
    }

    @PostMapping(value = "/drafts/{id}/suggest", produces = "application/x-ndjson")
    @Needs("document:read")
    public ResponseEntity<StreamingResponseBody> suggest(@PathVariable UUID id, @RequestBody Map<String, Object> body, HttpServletResponse response) {
        return stream(drafts.suggest(currentUser.requireId(), id, body.get("blank") instanceof String blank ? blank : null), response);
    }

    @PostMapping(value = "/drafts/{id}/change", produces = "application/x-ndjson")
    @Needs("document:read")
    public ResponseEntity<StreamingResponseBody> change(@PathVariable UUID id, @RequestBody Map<String, Object> body, HttpServletResponse response) {
        return stream(drafts.change(currentUser.requireId(), id, body), response);
    }

    @GetMapping("/cases/{caseId}/summary")
    @Needs("document:read")
    CaseVersion.State summaryState(@PathVariable UUID caseId) {
        return summary.state(currentUser.requireId(), caseId);
    }

    /** What the documents of a case say, one line for each document and each checked sentence, then "done". The menu page, the case page and the AI search all use it. */
    @PostMapping(value = "/cases/{caseId}/summary", produces = "application/x-ndjson")
    @Needs("document:read")
    public ResponseEntity<StreamingResponseBody> summarise(@PathVariable UUID caseId, HttpServletResponse response) {
        UUID userId = currentUser.requireId();
        CaseRecord.Details details = summary.open(userId, caseId);
        StreamingResponseBody body = out -> {
            Result result = null;
            int[] sent = new int[1];
            try {
                line(out, response, Map.of("type", "started"));
                result = summary.write(userId, details, new CaseSummary.Lines() {
                    @Override
                    public void document(String title, int no, int of) {
                        line(out, response, Map.of("type", "document", "title", title, "no", no, "of", of));
                    }

                    @Override
                    public void sentence(SectionWriter.Sentence s, boolean quoted) {
                        line(out, response, Map.of("type", "sentence", "text", s.text(), "sources", s.sources(), "quoted", quoted));
                        sent[0]++;
                    }
                });
                line(out, response, Map.of("type", "done", "outcome", result.outcome(), "removed", result.removed()));
            } catch (AnswerWriter.ClientGoneException e) {
                // The user left the page.
            } finally {
                summary.record(userId, caseId, result == null ? "stopped" : result.outcome(), sent[0], result == null ? 0 : result.removed());
            }
        };
        return ResponseEntity.ok().header("Cache-Control", "no-store").contentType(MediaType.parseMediaType("application/x-ndjson")).body(body);
    }

    private ResponseEntity<StreamingResponseBody> stream(Work work, HttpServletResponse response) {
        StreamingResponseBody body = out -> {
            Result result = null;
            int[] sent = new int[1];
            try {
                line(out, response, Map.of("type", "started"));
                result = work.run().apply(s -> {
                    Map<String, Object> line = new LinkedHashMap<>(Map.of("type", "sentence", "id", drafts.keepSentence(work.draft().id(), s), "text", s.text(), "sources", s.sources()));
                    line(out, response, line);
                    sent[0]++;
                });
                line(out, response, Map.of("type", "done", "outcome", result.outcome(), "removed", result.removed()));
            } catch (AnswerWriter.ClientGoneException e) {
                // The user pressed Stop or left the page.
            } finally {
                drafts.recordAi(work, result == null ? "stopped" : result.outcome(), sent[0], result == null ? 0 : result.removed());
            }
        };
        return ResponseEntity.ok().header("Cache-Control", "no-store").contentType(MediaType.parseMediaType("application/x-ndjson")).body(body);
    }

    /** Flushes the response itself: Spring ignores flush() on the stream. */
    private void line(OutputStream out, HttpServletResponse response, Map<String, Object> line) {
        try {
            out.write((json.writeValueAsString(line) + "\n").getBytes(StandardCharsets.UTF_8));
            response.flushBuffer();
        } catch (IOException e) {
            throw new AnswerWriter.ClientGoneException(e);
        }
    }
}
