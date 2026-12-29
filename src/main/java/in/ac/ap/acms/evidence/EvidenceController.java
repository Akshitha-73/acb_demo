package in.ac.ap.acms.evidence;

import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.access.Needs;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

/** Evidence items and their files. EvidenceService checks the access for every request. */
@RestController
@RequestMapping("/api")
public class EvidenceController {
    private final EvidenceService evidence;
    private final CurrentUser currentUser;

    EvidenceController(EvidenceService evidence, CurrentUser currentUser) {
        this.evidence = evidence;
        this.currentUser = currentUser;
    }

    @PostMapping("/cases/{caseId}/evidence")
    @Needs("evidence:create")
    public Map<String, Object> add(@PathVariable UUID caseId, @RequestParam Map<String, String> fields, @RequestParam(required = false) MultipartFile file) throws IOException {
        return evidence.add(currentUser.requireId(), caseId, fields, file);
    }

    @GetMapping("/evidence/{id}")
    @Needs("evidence:read")
    public Map<String, Object> open(@PathVariable UUID id) {
        return evidence.open(currentUser.requireId(), id);
    }

    @GetMapping("/evidence/{id}/file")
    @Needs("evidence:read")
    public ResponseEntity<Resource> download(@PathVariable UUID id) {
        return send(evidence.download(currentUser.requireId(), id, false), false);
    }

    @GetMapping("/evidence/{id}/preview")
    @Needs("evidence:read")
    public ResponseEntity<Resource> preview(@PathVariable UUID id) {
        return send(evidence.download(currentUser.requireId(), id, true), true);
    }

    @PostMapping("/evidence/{id}/verify")
    @Needs("evidence:read")
    public Map<String, Object> verify(@PathVariable UUID id) throws IOException {
        return evidence.verify(currentUser.requireId(), id);
    }

    @PostMapping("/evidence/{id}/transfers")
    @Needs("evidence:update")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void send(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        evidence.send(currentUser.requireId(), id, body);
    }

    @PostMapping("/evidence/{id}/transfers/{transferId}/confirm")
    @Needs("evidence:update")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirm(@PathVariable UUID id, @PathVariable UUID transferId, @RequestBody Map<String, Object> body) {
        evidence.confirm(currentUser.requireId(), id, transferId, body);
    }

    @PostMapping("/evidence/{id}/transfers/{transferId}/cancel")
    @Needs("evidence:update")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable UUID id, @PathVariable UUID transferId, @RequestBody Map<String, Object> body) {
        evidence.cancel(currentUser.requireId(), id, transferId, body);
    }

    @PostMapping("/evidence/{id}/withdraw")
    @Needs("evidence:update")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void withdraw(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        evidence.withdraw(currentUser.requireId(), id, body);
    }

    /** A file never runs in the browser. It is always a download, except a plain image, and even that opens without scripts. */
    private static ResponseEntity<Resource> send(EvidenceService.Download file, boolean preview) {
        ContentDisposition how = (preview ? ContentDisposition.inline() : ContentDisposition.attachment()).filename(file.name(), StandardCharsets.UTF_8).build();
        return ResponseEntity.ok().contentType(preview ? MediaType.parseMediaType(file.mime()) : MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, how.toString()).header("Content-Security-Policy", "default-src 'none'; sandbox").header("Cross-Origin-Resource-Policy", "same-origin")
                .body(new FileSystemResource(file.path()));
    }
}
