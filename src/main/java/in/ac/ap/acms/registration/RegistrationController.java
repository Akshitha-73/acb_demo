package in.ac.ap.acms.registration;

import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.access.Needs;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

@RestController
@RequestMapping("/api")
public class RegistrationController {
    public record DraftRequest(Map<String, Object> data, Integer version, UUID originCaseId, UUID caseId) {
    }

    public record SubmitRequest(Integer version, Boolean acknowledged) {
    }

    public record EditRequest(Map<String, Object> data, String version, Boolean acknowledged) {
    }

    public record SectionRequest(String label, Boolean active) {
    }

    private final RegistrationService service;
    private final CurrentUser currentUser;
    private final CaseAccess access;
    private final AuditLog audit;
    private final JdbcTemplate jdbc;

    public RegistrationController(RegistrationService service, CurrentUser currentUser, CaseAccess access, AuditLog audit, JdbcTemplate jdbc) {
        this.service = service;
        this.currentUser = currentUser;
        this.access = access;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    @ExceptionHandler
    ResponseEntity<Map<String, Object>> invalid(InvalidForm e) {
        return ResponseEntity.status(e.status).body(e.body);
    }

    @GetMapping("/registration/options")
    @Needs("case:update")
    public Map<String, Object> options() {
        return service.options(currentUser.requireId());
    }

    @PostMapping("/registration/check")
    @Needs("case:update")
    public Map<String, Object> check(@RequestBody DraftRequest request) {
        return service.check(currentUser.requireId(), data(request.data()), request.originCaseId(), request.caseId());
    }

    @GetMapping("/registration/complaints")
    @Needs(Needs.REGISTRAR)
    public List<Map<String, Object>> complaints(@RequestParam(defaultValue = "") String q) {
        if (q.length() > 200) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a shorter search");
        return service.findComplaints(currentUser.requireId(), q);
    }

    @GetMapping("/registration/drafts")
    @Needs(Needs.REGISTRAR)
    public List<Map<String, Object>> drafts() {
        return service.drafts(currentUser.requireId());
    }

    @GetMapping("/registration/drafts/{id}")
    @Needs(Needs.REGISTRAR)
    @Transactional
    public Map<String, Object> draft(@PathVariable UUID id) {
        return service.openDraft(currentUser.requireId(), id);
    }

    @PostMapping("/registration/drafts")
    @Needs(Needs.REGISTRAR)
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createDraft(@RequestBody DraftRequest request) {
        return service.createDraft(currentUser.requireId(), data(request.data()), request.originCaseId());
    }

    @PutMapping("/registration/drafts/{id}")
    @Needs(Needs.REGISTRAR)
    public Map<String, Object> saveDraft(@PathVariable UUID id, @RequestBody DraftRequest request) {
        return service.saveDraft(currentUser.requireId(), id, request.version() == null ? 0 : request.version(), data(request.data()));
    }

    @DeleteMapping("/registration/drafts/{id}")
    @Needs(Needs.REGISTRAR)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void discardDraft(@PathVariable UUID id) {
        service.discardDraft(currentUser.requireId(), id);
    }

    @PostMapping("/registration/drafts/{id}/submit")
    @Needs(Needs.REGISTRAR)
    public Map<String, Object> submit(@PathVariable UUID id, @RequestBody SubmitRequest request) {
        return service.submit(currentUser.requireId(), id, request.version() == null ? 0 : request.version(), Boolean.TRUE.equals(request.acknowledged()));
    }

    @PutMapping("/cases/{caseId}/registration")
    @Needs("case:update")
    public Map<String, Object> update(@PathVariable UUID caseId, @RequestBody EditRequest request) {
        UUID userId = currentUser.requireId();
        service.update(userId, caseId, request.version(), data(request.data()), Boolean.TRUE.equals(request.acknowledged()));
        return Map.of("canOpen", access.canReadCase(userId, caseId));
    }

    // ---------- The list of legal sections, kept by administrators ----------

    @GetMapping("/legal-sections")
    @Needs("configuration:read")
    public List<Map<String, Object>> sections() {
        return jdbc.queryForList("select lookup_id::text id, label, is_active active from ref.lookup_values where lookup_type = 'legal_section' and locale = 'en' order by sort_order, label");
    }

    @PostMapping("/legal-sections")
    @Needs("configuration:create")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public List<Map<String, Object>> addSection(@RequestBody SectionRequest request) {
        UUID userId = currentUser.requireId();
        String label = label(request.label());
        UUID id = jdbc.queryForObject("""
                insert into ref.lookup_values(lookup_type, code, label, sort_order)
                select 'legal_section', 'SEC_' || upper(left(replace(gen_random_uuid()::text, '-', ''), 12)), ?, coalesce(max(sort_order), 0) + 10
                from ref.lookup_values where lookup_type = 'legal_section' returning lookup_id""", UUID.class, label);
        audit.record(userId, "create", "legal_section", id, null, null, Map.of("label", label, "active", true), "Legal section added");
        return sections();
    }

    @PatchMapping("/legal-sections/{id}")
    @Needs("configuration:update")
    @Transactional
    public List<Map<String, Object>> changeSection(@PathVariable UUID id, @RequestBody SectionRequest request) {
        UUID userId = currentUser.requireId();
        String read = "select label, is_active active from ref.lookup_values where lookup_id = ? and lookup_type = 'legal_section'";
        List<Map<String, Object>> before = jdbc.queryForList(read + " for update", id);
        if (before.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Legal section not found");
        jdbc.update("update ref.lookup_values set label = coalesce(?, label), is_active = coalesce(?, is_active) where lookup_id = ?",
                request.label() == null ? null : label(request.label()), request.active(), id);
        audit.record(userId, "update", "legal_section", id, null, before.getFirst(), jdbc.queryForMap(read, id), "Legal section changed");
        return sections();
    }

    private static String label(String given) {
        String label = given == null ? "" : given.replace("\u0000", "").strip();
        if (label.isEmpty() || label.length() > 200) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a legal section of up to 200 characters");
        return label;
    }

    private static Map<String, Object> data(Map<String, Object> data) {
        if (data == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The form is empty");
        return data;
    }
}
