package in.ac.ap.acms.stats;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.access.Needs;
import in.ac.ap.acms.stats.Figure.Group;
import in.ac.ap.acms.stats.Figure.Measure;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** The dashboard and AI analytics. Administrators have no access: they see no case figures. */
@RestController
@RequestMapping("/api")
public class StatsController {
    private static final int MAX_QUESTION = 300;
    private final StatsService stats;
    private final QuestionReader reader;
    private final CurrentUser currentUser;
    private final AuditLog audit;

    StatsController(StatsService stats, QuestionReader reader, CurrentUser currentUser, AuditLog audit) {
        this.stats = stats;
        this.reader = reader;
        this.currentUser = currentUser;
        this.audit = audit;
    }

    @GetMapping("/figures/options")
    @Needs("analytics:read")
    public Map<String, Object> options() {
        return stats.options(currentUser.requireId());
    }

    @PostMapping("/figures/overview")
    @Needs("analytics:read")
    public Map<String, Object> overview(@RequestBody Map<String, Object> filters) {
        Map<String, Object> page = new LinkedHashMap<>(filters);
        page.put("measure", "pending");
        page.putIfAbsent("period", "this_year");
        return stats.overview(currentUser.requireId(), Figure.of(page));
    }

    /** A figure chosen by hand. */
    @PostMapping("/figures")
    @Needs("analytics:read")
    public StatsService.Result count(@RequestBody Map<String, Object> figure) {
        return stats.count(currentUser.requireId(), Figure.of(figure));
    }

    /** A figure chosen by hand, with what stands out in it. */
    @PostMapping("/figures/shown")
    @Needs("analytics:read")
    public Map<String, Object> shown(@RequestBody Map<String, Object> figure) {
        return shown(currentUser.requireId(), Figure.of(figure));
    }

    private Map<String, Object> shown(UUID userId, Figure figure) {
        StatsService.Result result = stats.count(userId, figure);
        return Map.of("result", result, "insight", stats.insight(userId, result));
    }

    /** figure, and key for one row of it. */
    @PostMapping("/figures/cases")
    @Needs("analytics:read")
    public List<Map<String, Object>> cases(@RequestBody Map<String, Object> body) {
        return stats.cases(currentUser.requireId(), figure(body, "figure"), body.get("key") == null ? null : body.get("key").toString());
    }

    /** question, and before: the figure on screen. The answer says how the question was understood. The question goes to the audit log, where administrators cannot see it. */
    @PostMapping("/ai/analytics")
    @Needs("analytics:read")
    public Map<String, Object> ask(@RequestBody Map<String, Object> body) {
        UUID userId = currentUser.requireId();
        String question = Objects.toString(body.get("question"), "").replace("\u0000", "").strip();
        if (question.isEmpty() || question.length() > MAX_QUESTION) throw new Problem(HttpStatus.BAD_REQUEST, "figure_question", "Type a question of up to 300 characters");
        QuestionReader.Reading reading = reader.read(userId, question, body.get("before") == null ? null : figure(body, "before"), Objects.toString(body.get("amount"), null));
        Figure figure = reading.figure();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("outcome", reading.outcome());
        result.put("name", reading.name());
        result.put("choices", reading.choices());
        result.put("list", reading.list());
        result.put("corrected", reading.corrected());
        boolean ok = reading.outcome().equals("ok");
        if (!ok) {
            // No number is shown. The page offers these to click instead.
            result.put("figure", reading.outcome().equals("confirm") ? figure : null);
            result.put("close", QuestionReader.close(figure));
        }
        if (ok && reading.rising()) {
            // "Which case type is rising?": the fixed rule decides, and the chart shows that type month by month.
            StatsService.Rise rise = stats.rise(userId, figure, figure.group() == Group.DISTRICT ? Group.DISTRICT : Group.CASE_TYPE, stats.limits());
            boolean type = figure.group() != Group.DISTRICT;
            figure = new Figure(Measure.REGISTERED, Group.MONTH, type && rise.key() != null ? rise.key() : figure.caseType(), figure.unitId(), !type && rise.key() != null ? rise.key() : figure.district(), figure.stage(), figure.officerId(), "last_12_months");
            result.put("rise", rise.key() != null ? "found" : rise.enough() ? "none" : "short");
            result.put("riseValues", rise.values());
        }
        if (ok) result.putAll(shown(userId, figure));
        Map<String, Object> asked = new LinkedHashMap<>(Map.of("question", question, "outcome", reading.outcome()));
        if (figure != null) asked.put("figure", figure);
        audit.record(userId, "analytics", "ai_interaction", null, null, null, asked, "Question about figures");
        return result;
    }

    @PostMapping("/figures/download")
    @Needs("analytics:read")
    public ResponseEntity<String> download(@RequestBody Map<String, Object> body) {
        UUID userId = currentUser.requireId();
        Figure figure = Figure.of(body);
        StatsService.Result result = stats.count(userId, figure);
        boolean days = figure.measure() == Measure.STAGE_DAYS, calculated = figure.calc() != Figure.Calc.COUNT;
        String amount = calculated ? "," + figure.calc().name().toLowerCase() + "_" + figure.field() : "";
        StringBuilder csv = new StringBuilder("\uFEFF");
        if (figure.group() == Figure.Group.NONE) {
            csv.append("case,case_type,unit,officer,stage,status,amount\r\n");
            for (Map<String, Object> r : stats.cases(userId, figure, null)) {
                for (String column : List.of("id", "category", "unit", "officer", "stage", "status")) csv.append(cell(Objects.toString(r.get(column), ""))).append(',');
                csv.append(Objects.toString(r.get("amount"), "")).append("\r\n");
            }
        } else {
            csv.append(figure.group().name().toLowerCase()).append(",cases").append(days ? ",average_days" : "").append(amount).append("\r\n");
            for (StatsService.Row r : result.rows()) csv.append(cell(r.key() == null ? "Not recorded" : r.name())).append(',').append(r.cases()).append(days ? "," + r.days() : "").append(calculated ? "," + Objects.toString(r.value(), "") : "").append("\r\n");
        }
        csv.append("Total,").append(result.cases()).append(days ? "," + result.days() : "").append(calculated ? "," + Objects.toString(result.value(), "") : "").append("\r\n");
        if (result.missing() != null) csv.append("Not recorded,").append(result.missing().n()).append("\r\n");
        audit.record(userId, "download_figures", "ai_interaction", null, null, null, Map.of("figure", figure), "Figures downloaded as CSV");
        return ResponseEntity.ok().header("Content-Type", "text/csv; charset=UTF-8").header("Content-Disposition", "attachment; filename=\"acms-" + figure.measure().name().toLowerCase() + "-" + stats.today() + ".csv\"").body(csv.toString());
    }

    /** In quotes, and a name that a spreadsheet would run as a formula gets an apostrophe. */
    private static String cell(String text) {
        String value = Objects.toString(text, "");
        if (value.matches("(?s)[=+\\-@\\t\\r].*")) value = "'" + value;
        return '"' + value.replace("\"", "\"\"") + '"';
    }

    @GetMapping("/pattern-limits")
    @Needs("configuration:read")
    public Map<String, Integer> limits() {
        return stats.limits();
    }

    @PutMapping("/pattern-limits/{code}")
    @Needs("configuration:update")
    public Map<String, Integer> changeLimit(@PathVariable String code, @RequestBody Map<String, Object> body) {
        return stats.changeLimit(currentUser.requireId(), code, body);
    }

    @SuppressWarnings("unchecked")
    private static Figure figure(Map<String, Object> body, String key) {
        return Figure.of(body.get(key) instanceof Map<?, ?> map ? (Map<String, Object>) map : null);
    }
}
