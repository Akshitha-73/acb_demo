package in.ac.ap.acms.reports;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.access.Needs;
import in.ac.ap.acms.drafting.PdfMaker;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Reports for officers. Administrators have no access: they see no case figures. */
@RestController
@RequestMapping("/api/reports")
public class ReportController {
    private final ReportService reports;
    private final SavedReports saved;
    private final PdfMaker pdf;
    private final CurrentUser currentUser;
    private final AuditLog audit;
    private final JdbcTemplate jdbc;

    ReportController(ReportService reports, SavedReports saved, PdfMaker pdf, CurrentUser currentUser, AuditLog audit, JdbcTemplate jdbc) {
        this.reports = reports;
        this.saved = saved;
        this.pdf = pdf;
        this.currentUser = currentUser;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    /** The person's own saved reports, and the scheduled ones that are ready. */
    @GetMapping
    @Needs("report:read")
    public Map<String, Object> list() {
        return saved.list(currentUser.requireId());
    }

    @PostMapping("/run")
    @Needs("report:read")
    public Map<String, Object> run(@RequestBody Map<String, Object> body) {
        ReportService.Report r = reports.make(currentUser.requireId(), ReportSpec.of(body), ReportService.SHOWN);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("spec", r.spec().toMap());
        result.put("from", r.from());
        result.put("to", r.to());
        result.put("today", r.today());
        result.put("sections", r.sections());
        result.put("cases", r.cases());
        result.put("count", r.count());
        return result;
    }

    /** format: xlsx or pdf. name: the heading, or empty for the usual one. */
    @PostMapping("/file/{format}")
    @Needs("report:read")
    public ResponseEntity<byte[]> file(@PathVariable String format, @RequestBody Map<String, Object> body) {
        if (!List.of("xlsx", "pdf").contains(format)) throw new Problem(HttpStatus.NOT_FOUND, "report_not_found", "This report was not found.");
        UUID userId = currentUser.requireId();
        ReportSpec spec = ReportSpec.of(SavedReports.map(body.get("spec")));
        String name = Objects.toString(body.get("name"), "").replaceAll("\\p{Cntrl}", " ").strip();
        if (name.isEmpty() || name.length() > 100) name = ReportService.title(spec.kind());
        boolean excel = format.equals("xlsx");
        ReportService.Report r = reports.make(userId, spec, excel ? ReportService.IN_FILE : ReportService.SHOWN);
        List<String> top = ReportFile.top(r, reports.filters(userId, spec), jdbc.queryForObject("select display_name from iam.users where user_id = ?", String.class, userId));
        byte[] file = excel ? ReportFile.excel(r, name, top) : pdf.pdf(ReportFile.word(r, name, top));
        audit.record(userId, "download_report", "report", null, null, null, Map.of("name", name, "format", format, "report", spec.toMap()), "Report downloaded");
        return ResponseEntity.ok().header("Content-Type", excel ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" : "application/pdf").header("X-Content-Type-Options", "nosniff").header("Cache-Control", "no-store")
                .header("Content-Disposition", "attachment; filename=\"acms-report-" + spec.kind().name().toLowerCase(Locale.ROOT) + "-" + r.today() + "." + format + "\"").body(file);
    }

    @GetMapping("/ready/{runId}")
    @Needs("report:read")
    public Map<String, Object> ready(@PathVariable UUID runId) {
        return saved.ready(currentUser.requireId(), runId);
    }

    @PostMapping("/saved")
    @Needs("report:create")
    public Map<String, Object> create(@RequestBody Map<String, Object> body) {
        return Map.of("id", saved.save(currentUser.requireId(), null, body));
    }

    @PutMapping("/saved/{id}")
    @Needs("report:create")
    public Map<String, Object> change(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        return Map.of("id", saved.save(currentUser.requireId(), id, body));
    }

    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/saved/{id}")
    @Needs("report:create")
    public void delete(@PathVariable UUID id) {
        saved.delete(currentUser.requireId(), id);
    }
}
