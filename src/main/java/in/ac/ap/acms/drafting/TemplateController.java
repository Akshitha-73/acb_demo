package in.ac.ap.acms.drafting;

import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.access.Needs;
import in.ac.ap.acms.Problem;
import in.ac.ap.acms.drafting.TemplateService.Shelf;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Word templates: /templates for a person's own ones, /default-templates for those of everybody, which only an administrator changes. */
@RestController
@RequestMapping("/api")
public class TemplateController {
    private final TemplateService templates;
    private final CurrentUser currentUser;

    TemplateController(TemplateService templates, CurrentUser currentUser) {
        this.templates = templates;
        this.currentUser = currentUser;
    }

    private Shelf own() {
        return Shelf.own(currentUser.requireId());
    }

    private Shelf defaults() {
        return Shelf.defaults(currentUser.requireId());
    }

    /** At most a little more than allowed is read, so a huge file does not fill the memory. */
    static byte[] content(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) throw new Problem(HttpStatus.BAD_REQUEST, "template_choose_file", "Choose a Word file first");
        if (file.getSize() > WordTemplate.MOST_BYTES) throw new Problem(HttpStatus.CONTENT_TOO_LARGE, "template_too_large", "The Word file is larger than 5 MB");
        return file.getBytes();
    }

    static ResponseEntity<byte[]> send(DraftReview.FileToSend file) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").header("X-Content-Type-Options", "nosniff").header("Content-Disposition", ContentDisposition.attachment().filename(file.name(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(file.mime())).body(file.content());
    }

    @GetMapping("/templates")
    @Needs("document:read")
    public Map<String, Object> list(@RequestParam(required = false) String type) {
        return templates.list(currentUser.requireId(), type);
    }

    @GetMapping("/templates/fields")
    @Needs("document:read")
    public List<Map<String, String>> fields(@RequestParam(defaultValue = "") String type) {
        return templates.fields(type);
    }

    @PostMapping("/templates")
    @Needs("document:read")
    public Map<String, Object> add(@RequestParam Map<String, String> fields, @RequestParam(required = false) MultipartFile file) throws IOException {
        return templates.add(own(), fields.get("type"), fields.get("name"), file == null ? null : file.getOriginalFilename(), content(file));
    }

    @GetMapping("/templates/{id}")
    @Needs("document:read")
    public Map<String, Object> open(@PathVariable UUID id) {
        return templates.open(own(), id);
    }

    @GetMapping("/templates/{id}/file")
    @Needs("document:read")
    public ResponseEntity<byte[]> file(@PathVariable UUID id, @RequestParam(required = false) Integer version) {
        return send(templates.file(own(), id, version));
    }

    @PostMapping("/templates/{id}/versions")
    @Needs("document:read")
    public Map<String, Object> version(@PathVariable UUID id, @RequestParam(required = false) MultipartFile file) throws IOException {
        return templates.addVersion(own(), id, file == null ? null : file.getOriginalFilename(), content(file));
    }

    /** body: places, a list of {at, field}. */
    @PutMapping("/templates/{id}/places")
    @Needs("document:read")
    public Map<String, Object> confirm(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        return templates.confirm(own(), id, body.get("places"));
    }

    @DeleteMapping("/templates/{id}")
    @Needs("document:read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        templates.delete(own(), id);
    }

    // ---------- Administrators ----------

    @GetMapping("/default-templates")
    @Needs("configuration:update")
    public List<Map<String, Object>> listDefaults() {
        return templates.rows(null, null);
    }

    @GetMapping("/default-templates/fields")
    @Needs("configuration:update")
    public List<Map<String, String>> fieldsOfDefaults(@RequestParam(defaultValue = "") String type) {
        return templates.fields(type);
    }

    @PostMapping("/default-templates")
    @Needs("configuration:update")
    public Map<String, Object> addDefault(@RequestParam Map<String, String> fields, @RequestParam(required = false) MultipartFile file) throws IOException {
        return templates.add(defaults(), fields.get("type"), fields.get("name"), file == null ? null : file.getOriginalFilename(), content(file));
    }

    @GetMapping("/default-templates/{id}")
    @Needs("configuration:update")
    public Map<String, Object> openDefault(@PathVariable UUID id) {
        return templates.open(defaults(), id);
    }

    @GetMapping("/default-templates/{id}/file")
    @Needs("configuration:update")
    public ResponseEntity<byte[]> defaultFile(@PathVariable UUID id, @RequestParam(required = false) Integer version) {
        return send(templates.file(defaults(), id, version));
    }

    @PostMapping("/default-templates/{id}/versions")
    @Needs("configuration:update")
    public Map<String, Object> defaultVersion(@PathVariable UUID id, @RequestParam(required = false) MultipartFile file) throws IOException {
        return templates.addVersion(defaults(), id, file == null ? null : file.getOriginalFilename(), content(file));
    }

    @PutMapping("/default-templates/{id}/places")
    @Needs("configuration:update")
    public Map<String, Object> confirmDefault(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        return templates.confirm(defaults(), id, body.get("places"));
    }

    @DeleteMapping("/default-templates/{id}")
    @Needs("configuration:update")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteDefault(@PathVariable UUID id) {
        templates.delete(defaults(), id);
    }
}
