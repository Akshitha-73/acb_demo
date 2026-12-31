package in.ac.ap.acms.reports;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.registration.FieldReader;
import in.ac.ap.acms.registration.InvalidForm;
import in.ac.ap.acms.workflow.NotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

/** The reports that a person saved. Only the owner can see, change or run one. A schedule makes a finished week, month or quarter ready and tells the owner with the bell. Nothing is sent by email. */
@Service
public class SavedReports {
    private static final Logger log = LoggerFactory.getLogger(SavedReports.class);
    static final int MOST = 20;
    private static final int HOUR = 8, READY_SHOWN = 20;
    private static final List<String> EVERY = List.of("manual", "weekly", "monthly", "quarterly");

    private final NamedParameterJdbcTemplate jdbc;
    private final AuditLog audit;
    private final CaseAccess access;
    private final NotificationService notifications;
    private final ObjectMapper json;
    private final Clock clock;

    SavedReports(NamedParameterJdbcTemplate jdbc, AuditLog audit, CaseAccess access, NotificationService notifications, ObjectMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.access = access;
        this.notifications = notifications;
        this.json = json;
        this.clock = clock;
    }

    private static Problem notFound() {
        return new Problem(HttpStatus.NOT_FOUND, "report_not_found", "This report was not found.");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parse(String text) {
        return json.readValue(text, Map.class);
    }

    Map<String, Object> list(UUID userId) {
        return Map.of("most", MOST,
                "saved", jdbc.query("select report_id::text id, name, spec::text spec, every, to_char(next_run_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') next from reporting.saved_reports where owner_id = :user and deleted_at is null order by lower(name), created_at", Map.of("user", userId), (r, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>(Map.of("id", r.getString("id"), "name", r.getString("name"), "spec", parse(r.getString("spec")), "every", r.getString("every")));
                    m.put("next", r.getString("next"));
                    return m;
                }),
                "ready", jdbc.query("select r.run_id::text id, r.name, r.spec ->> 'period' period, to_char(r.created_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') \"time\" from reporting.saved_report_runs r where r.owner_id = :user order by r.created_at desc limit " + READY_SHOWN, Map.of("user", userId),
                        (r, i) -> Map.of("id", r.getString("id"), "name", r.getString("name"), "period", r.getString("period"), "time", r.getString("time"))));
    }

    /** id: null for a new one. */
    @Transactional
    public String save(UUID userId, UUID id, Map<String, Object> body) {
        FieldReader form = new FieldReader(clock);
        String name = form.text("name", body.get("name"), true, 100);
        String every = Objects.toString(body.get("every"), "manual");
        if (!EVERY.contains(every)) form.errors.put("every", "unknown_choice");
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        ReportSpec spec = ReportSpec.of(map(body.get("spec")));
        jdbc.queryForList("select user_id from iam.users where user_id = :user for update", Map.of("user", userId));
        if (id == null && jdbc.queryForObject("select count(*) from reporting.saved_reports where owner_id = :user and deleted_at is null", Map.of("user", userId), Integer.class) >= MOST)
            throw new Problem(HttpStatus.CONFLICT, "report_most", "You already have the most saved reports allowed. Delete one first.");
        MapSqlParameterSource values = new MapSqlParameterSource("user", userId).addValue("name", name).addValue("spec", json.writeValueAsString(spec.toMap())).addValue("every", every).addValue("now", Timestamp.from(clock.instant()));
        ZonedDateTime next = next(every, clock.instant());
        values.addValue("next", next == null ? null : Timestamp.from(next.toInstant()), Types.TIMESTAMP);
        UUID saved = id == null ? UUID.randomUUID() : id;
        values.addValue("id", saved);
        if (id == null) jdbc.update("insert into reporting.saved_reports(report_id, owner_id, name, spec, every, next_run_at) values (:id, :user, :name, cast(:spec as jsonb), :every, :next)", values);
        else if (jdbc.update("update reporting.saved_reports set name = :name, spec = cast(:spec as jsonb), next_run_at = case when every = :every then next_run_at else :next end, every = :every, updated_at = :now where report_id = :id and owner_id = :user and deleted_at is null", values) == 0) throw notFound();
        audit.record(userId, id == null ? "create" : "update", "report", saved, null, null, Map.of("name", name, "every", every, "report", spec.toMap()), "Report saved");
        return saved.toString();
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object value) {
        return value instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    @Transactional
    public void delete(UUID userId, UUID id) {
        if (jdbc.update("update reporting.saved_reports set deleted_at = now(), next_run_at = null where report_id = :id and owner_id = :user and deleted_at is null", Map.of("id", id, "user", userId)) == 0) throw notFound();
        audit.record(userId, "delete", "report", id, null, null, null, "Report deleted");
    }

    /** A report that the schedule made ready: its name, and what it shows. */
    Map<String, Object> ready(UUID userId, UUID runId) {
        return jdbc.query("select name, spec::text spec from reporting.saved_report_runs where run_id = :id and owner_id = :user", Map.of("id", runId, "user", userId), (r, i) -> Map.<String, Object>of("name", r.getString("name"), "spec", parse(r.getString("spec")))).stream().findFirst().orElseThrow(SavedReports::notFound);
    }

    // ---------- The schedule ----------

    /** 08:00 Indian time on the next Monday, first day of a month, or first day of a quarter. */
    static ZonedDateTime next(String every, Instant after) {
        ZonedDateTime from = after.atZone(FieldReader.INDIA), at = from.with(LocalTime.of(HOUR, 0));
        return switch (every) {
            case "weekly" -> {
                ZonedDateTime day = at.with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));
                yield day.isAfter(from) ? day : day.plusWeeks(1);
            }
            case "monthly" -> at.withDayOfMonth(1).plusMonths(1).minusMonths(at.withDayOfMonth(1).isAfter(from) ? 1 : 0);
            case "quarterly" -> {
                ZonedDateTime day = at.withDayOfMonth(1).withMonth((at.getMonthValue() - 1) / 3 * 3 + 1);
                yield day.isAfter(from) ? day : day.plusMonths(3);
            }
            default -> null;
        };
    }

    /** The week, month or quarter that finished last. */
    static String finished(String every, LocalDate today) {
        LocalDate month = today.withDayOfMonth(1).minusMonths(1), quarter = today.minusMonths(3);
        return switch (every) {
            case "weekly" -> "w" + today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(1);
            case "monthly" -> "m" + YearMonth.from(month);
            default -> "q" + quarter.getYear() + "-" + ((quarter.getMonthValue() - 1) / 3 + 1);
        };
    }

    /** Every report whose time has come. If several were missed because the app was off, there is one and not several. */
    public void runDue() {
        List<Map<String, Object>> due = jdbc.queryForList("select report_id, owner_id, name, spec::text spec, every, next_run_at from reporting.saved_reports where deleted_at is null and next_run_at <= :now order by next_run_at", Map.of("now", Timestamp.from(clock.instant())));
        for (Map<String, Object> d : due) {
            UUID owner = (UUID) d.get("owner_id"), run = UUID.randomUUID();
            String every = (String) d.get("every");
            try {
                // Whoever moves the time on makes the report ready, so it cannot happen twice.
                if (jdbc.update("update reporting.saved_reports set next_run_at = :next where report_id = :id and next_run_at = :due", Map.of("next", Timestamp.from(next(every, clock.instant()).toInstant()), "id", d.get("report_id"), "due", d.get("next_run_at"))) == 0) continue;
                // A disabled user, or one who lost this right, gets nothing. The time still moves on, so nothing is made up later.
                if (access.account(owner).filter(a -> a.permissions().contains("report:read")).isEmpty()) continue;
                Map<String, Object> spec = ReportSpec.of(parse((String) d.get("spec"))).in(finished(every, LocalDate.now(clock.withZone(FieldReader.INDIA)))).toMap();
                jdbc.update("insert into reporting.saved_report_runs(run_id, report_id, owner_id, name, spec) values (:run, :id, :owner, :name, cast(:spec as jsonb))", Map.of("run", run, "id", d.get("report_id"), "owner", owner, "name", d.get("name"), "spec", json.writeValueAsString(spec)));
                notifications.tellReport(owner, run);
            } catch (RuntimeException e) {
                log.error("The scheduled report {} failed", d.get("report_id"), e);
            }
        }
    }
}
