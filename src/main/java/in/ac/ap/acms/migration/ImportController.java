package in.ac.ap.acms.migration;

import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.access.Needs;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;

/** Old cases from a file (RFP Module 8). For administrators only. */
@RestController
@RequestMapping("/api/migration")
class ImportController {
    private final ImportService imports;
    private final CurrentUser currentUser;

    ImportController(ImportService imports, CurrentUser currentUser) {
        this.imports = imports;
        this.currentUser = currentUser;
    }

    @GetMapping
    @Needs("migration:read")
    public Map<String, Object> page() {
        return imports.page(currentUser.requireId());
    }

    @GetMapping("/sample")
    @Needs("migration:read")
    public ResponseEntity<byte[]> sample() {
        return ResponseEntity.ok().header("Content-Type", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet").header("Content-Disposition", "attachment; filename=\"acms-old-cases-sample.xlsx\"").body(imports.sample());
    }

    @PostMapping
    @Needs("migration:create")
    public Map<String, Object> upload(@RequestParam(required = false) MultipartFile file) throws IOException {
        return imports.upload(currentUser.requireId(), file == null ? null : file.getOriginalFilename(), file == null ? null : file.getBytes());
    }

    @GetMapping("/{id}")
    @Needs("migration:read")
    public Map<String, Object> open(@PathVariable UUID id) {
        return imports.open(currentUser.requireId(), id);
    }

    @PutMapping("/{id}/columns")
    @Needs("migration:create")
    public Map<String, Object> match(@PathVariable UUID id, @RequestBody Map<String, Object> columns) {
        return imports.match(currentUser.requireId(), id, columns);
    }

    @PostMapping("/{id}/import")
    @Needs("migration:create")
    public Map<String, Object> run(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        return imports.run(currentUser.requireId(), id, body.get("ready"));
    }

    @PostMapping("/{id}/undo")
    @Needs("migration:create")
    public Map<String, Object> undo(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        return imports.undo(currentUser.requireId(), id, body);
    }

    @DeleteMapping("/{id}")
    @Needs("migration:create")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void discard(@PathVariable UUID id) {
        imports.discard(currentUser.requireId(), id);
    }
}
