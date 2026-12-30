package in.ac.ap.acms.stats;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.registration.FieldReader;
import in.ac.ap.acms.registration.InvalidForm;
import in.ac.ap.acms.stats.Figure.Group;
import in.ac.ap.acms.stats.Figure.Measure;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;
import java.util.stream.Collectors;

/**
 * All figures of the dashboard and of AI analytics. The database counts, and only the cases this user can open, so no total can reveal another case.
 * A number and the list behind it come from the same query.
 */
@Service
public class StatsService {
    private static final int LISTED = 500, SHOWN = 8, HISTORY_MONTHS = 9;

    /**
     * One row for each visible case. The district is the one recorded at registration. If none is recorded, it is the place in the name of the unit.
     * Overdue: the due date of the present stage, or a date that the hourly check watches, has passed.
     */
    private static final String FACTS_OF_VISIBLE = """
            , dated as (
                select c.case_id, c.case_no, t.code case_type, c.primary_unit_id unit_id, c.department_id, s.code stage, o.user_id officer_id, c.status,
                       coalesce(r.district, (select l.code from ref.lookup_values l where l.lookup_type = 'district' and u.unit_name like l.label || ' %' limit 1)) district,
                       (coalesce(c.registered_at, c.opened_at) at time zone 'Asia/Kolkata')::date registered,
                       lower(c.status) not in ('closed', 'disposed', 'judgement') pending,
                       case when lower(c.status) in ('closed', 'disposed', 'judgement') then (c.closed_at at time zone 'Asia/Kolkata')::date end closed,
                       (g.started_at at time zone 'Asia/Kolkata')::date stage_since,
                       least((g.due_at at time zone 'Asia/Kolkata')::date, (select min(e.due_on) from workflow.escalations e where e.case_id = c.case_id and e.status = 'open' and e.reason_code = 'overdue' and e.source_key is not null)) due,
                       (greatest(c.updated_at, (select max(e.occurred_at) from workflow.events e where e.case_id = c.case_id), (select max(n.written_at) from workflow.progress_notes n where n.case_id = c.case_id)) at time zone 'Asia/Kolkata')::date touched
                from casework.cases c join visible_cases using (case_id)
                join ref.case_types t on t.case_type_id = c.case_type_id
                left join ref.lifecycle_stages s on s.stage_id = c.current_stage_id
                left join org.units u on u.unit_id = c.primary_unit_id
                left join casework.case_registrations r on r.case_id = c.case_id
                left join workflow.case_stages g on g.case_id = c.case_id and g.status = 'in_progress'
                left join casework.case_assignments o on o.case_id = c.case_id and o.assignment_role = 'investigating_officer' and o.status = 'active' and o.effective_to is null
            ), facts as (
                select *, pending and due < :today overdue from dated
            )
            """;

    public static final String FACTS = CaseAccess.WITH_VISIBLE_CASES + FACTS_OF_VISIBLE;

    /** Without anybody's access. Only for the workflow rules, which act on a case and show it to nobody. Never use it for something a person sees. */
    public static final String FACTS_OF_ALL = "with recursive visible_cases as (select case_id from casework.cases)" + FACTS_OF_VISIBLE;

    private final NamedParameterJdbcTemplate jdbc;
    private final AuditLog audit;
    private final Clock clock;

    StatsService(NamedParameterJdbcTemplate jdbc, AuditLog audit, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    public LocalDate today() {
        return LocalDate.now(clock.withZone(FieldReader.INDIA));
    }

    // ---------- One figure ----------

    /** The cases of a measure, each with the day that puts it in a period. */
    private static String counted(Measure measure) {
        String all = "select f.*, f.registered on_day, null::int days from facts f";
        String more = "select f.*, (%s at time zone 'Asia/Kolkata')::date on_day, null::int days from facts f join ";
        return switch (measure) {
            case REGISTERED -> all;
            case PENDING -> all + " where f.pending";
            case OVERDUE -> all + " where f.overdue";
            case QUIET -> all + " where f.pending and f.touched < cast(:today as date) - (select value from workflow.pattern_limits where code = 'quiet_days')";
            case DISPOSED -> "select f.*, f.closed on_day, null::int days from facts f where f.closed is not null";
            case ESCALATED -> more.formatted("e.triggered_at") + "workflow.escalations e using (case_id)";
            case REASSIGNED -> more.formatted("a.effective_to") + "casework.case_assignments a using (case_id) where a.status = 'reassigned'";
            case JUDGED -> more.formatted("v.started_at") + "workflow.case_stages v using (case_id) join ref.lifecycle_stages j on j.stage_id = v.stage_id where j.code = 'JUDGEMENT' and v.started_at is not null";
            // Every stage a case has been in, with the days it took, or has taken until today. The stage is the one that was measured, not the present one.
            case STAGE_DAYS -> """
                    select f.case_id, f.case_no, f.case_type, f.unit_id, f.department_id, j.code stage, f.officer_id, f.district,
                           (v.started_at at time zone 'Asia/Kolkata')::date on_day, greatest(0, (coalesce(v.completed_at at time zone 'Asia/Kolkata', :today))::date - (v.started_at at time zone 'Asia/Kolkata')::date) days
                    from facts f join workflow.case_stages v using (case_id) join ref.lifecycle_stages j on j.stage_id = v.stage_id where v.started_at is not null and (f.pending or v.completed_at is not null)""";
        };
    }

    /** For a subquery with the columns of facts and on_day. */
    public static final String FILTERS = """
            where (cast(:caseType as text) is null or case_type = :caseType) and (cast(:district as text) is null or district = :district) and (cast(:stage as text) is null or stage = :stage)
              and (cast(:officerId as uuid) is null or officer_id = cast(:officerId as uuid))
              and (cast(:unitId as uuid) is null or unit_id in (with recursive chosen as (select cast(:unitId as uuid) unit_id union select u.unit_id from chosen join org.units u on u.parent_unit_id = chosen.unit_id) select unit_id from chosen))
              and (cast(:from as date) is null or on_day >= :from) and (cast(:to as date) is null or on_day <= :to)
            """;

    private static String key(Group group) {
        return switch (group) {
            case NONE -> "'all'";
            case MONTH -> "to_char(on_day, 'YYYY-MM')";
            case YEAR -> "to_char(on_day, 'YYYY')";
            case CASE_TYPE -> "case_type";
            case UNIT -> "unit_id::text";
            case DISTRICT -> "district";
            case DEPARTMENT -> "department_id::text";
            case STAGE -> "stage";
            case OFFICER -> "officer_id::text";
        };
    }

    private static String name(Group group) {
        return switch (group) {
            case NONE, MONTH, YEAR -> "k";
            case CASE_TYPE -> "(select name from ref.case_types where code = k)";
            case UNIT -> "(select unit_name from org.units where unit_id::text = k)";
            case DISTRICT -> "(select label from ref.lookup_values where lookup_type = 'district' and code = k)";
            case DEPARTMENT -> "(select name from org.departments where department_id::text = k)";
            case STAGE -> "(select name from ref.lifecycle_stages where code = k)";
            case OFFICER -> "(select display_name from iam.users where user_id::text = k)";
        };
    }

    public MapSqlParameterSource values(UUID userId, Figure f) {
        LocalDate today = today();
        LocalDate[] days = Figure.days(f.period(), today);
        return new MapSqlParameterSource("userId", userId).addValue("today", today).addValue("caseType", f.caseType(), Types.VARCHAR).addValue("district", f.district(), Types.VARCHAR).addValue("stage", f.stage(), Types.VARCHAR)
                .addValue("unitId", Objects.toString(f.unitId(), null), Types.VARCHAR).addValue("officerId", Objects.toString(f.officerId(), null), Types.VARCHAR).addValue("from", days[0], Types.DATE).addValue("to", days[1], Types.DATE);
    }

    /** key is null for cases where the value is not recorded. days is only for the average days in a stage. */
    public record Row(String key, String name, int cases, BigDecimal days) {
    }

    public record Result(Figure figure, int cases, BigDecimal days, List<Row> rows, LocalDate from, LocalDate to, LocalDate today) {
    }

    public Result count(UUID userId, Figure f) {
        MapSqlParameterSource values = values(userId, f);
        String chosen = FACTS + ", chosen as (select * from (" + counted(f.measure()) + ") counted " + FILTERS + ")";
        String order = switch (f.group()) {
            case MONTH, YEAR -> "k";
            case STAGE -> "(select sequence_no from ref.lifecycle_stages where code = k)";
            default -> f.measure() == Measure.STAGE_DAYS ? "days desc, k" : "cases desc, 2, k";
        };
        List<Row> rows = f.group() == Group.NONE ? List.of() : jdbc.query(chosen + "select k, " + name(f.group()) + " name, cases, days from (select " + key(f.group()) + " k, count(distinct case_id)::int cases, round(avg(days), 1) days from chosen group by 1) g order by k is null, " + order,
                values, (r, i) -> new Row(r.getString("k"), r.getString("name"), r.getInt("cases"), r.getBigDecimal("days")));
        LocalDate[] days = Figure.days(f.period(), today());
        if (f.group() == Group.MONTH) rows = everyMonth(rows, days);
        List<Row> shown = rows;
        return jdbc.queryForObject(chosen + "select count(distinct case_id)::int cases, round(avg(days), 1) days from chosen", values, (r, i) -> new Result(f, r.getInt("cases"), r.getBigDecimal("days"), shown, days[0], days[1], today()));
    }

    /** A month without cases is a zero in the chart, not a gap. */
    private List<Row> everyMonth(List<Row> rows, LocalDate[] days) {
        List<Row> dated = rows.stream().filter(r -> r.key() != null).toList();
        if (dated.isEmpty() && days[0] == null) return rows;
        Map<String, Row> found = dated.stream().collect(Collectors.toMap(Row::key, r -> r));
        YearMonth month = days[0] != null ? YearMonth.from(days[0]) : YearMonth.parse(dated.getFirst().key()), last = YearMonth.from(days[1] != null ? days[1] : today());
        List<Row> result = new ArrayList<>();
        for (; !month.isAfter(last); month = month.plusMonths(1)) result.add(found.getOrDefault(month.toString(), new Row(month.toString(), month.toString(), 0, null)));
        rows.stream().filter(r -> r.key() == null).forEach(result::add);
        return result;
    }

    /** The cases behind a number. key: one row of the figure, "none" for cases without that value, or null for all of them. */
    public List<Map<String, Object>> cases(UUID userId, Figure f, String key) {
        return jdbc.queryForList(FACTS + ", chosen as (select distinct case_id from (" + counted(f.measure()) + ") counted " + FILTERS + " and (cast(:key as text) is null or coalesce(" + key(f.group()) + ", 'none') = :key))" + """
                select f.case_id::text "caseId", f.case_no id, t.name category, coalesce(u.unit_name, 'Unassigned') unit, coalesce(o.display_name, 'Unassigned') officer, o.is_active is false and f.pending "officerInactive", s.name stage,
                       case when f.pending then 'Active' else 'Disposed' end status, case when f.overdue then :today - f.due end "daysLate"
                from chosen join facts f using (case_id) join ref.case_types t on t.code = f.case_type left join ref.lifecycle_stages s on s.code = f.stage left join org.units u on u.unit_id = f.unit_id left join iam.users o on o.user_id = f.officer_id
                order by "daysLate" desc nulls last, f.registered desc, f.case_no limit\s""" + LISTED, values(userId, f).addValue("key", key, Types.VARCHAR));
    }

    /** Every case behind a number, not only the first of the list. */
    public List<UUID> caseIds(UUID userId, Figure f) {
        return jdbc.queryForList(FACTS + "select case_id from (select distinct case_id, case_no from (" + counted(f.measure()) + ") counted " + FILTERS + ") found order by case_no", values(userId, f), UUID.class);
    }

    /** The lists to choose from: only what belongs to cases the user can open. */
    public Map<String, Object> options(UUID userId) {
        Map<String, Object> values = Map.of("userId", userId, "today", today());
        return Map.of("caseTypes", jdbc.queryForList(FACTS + "select code, name from ref.case_types where exists (select 1 from visible_cases) and is_active order by name", values),
                "stages", jdbc.queryForList(FACTS + "select code, name from ref.lifecycle_stages where exists (select 1 from visible_cases) order by sequence_no", values),
                "districts", jdbc.queryForList(FACTS + "select code, label name from ref.lookup_values where lookup_type = 'district' and code in (select district from facts) order by label", values),
                "units", jdbc.queryForList(FACTS + "select unit_id::text code, unit_name name from org.units where unit_id in (select unit_id from facts) order by unit_name", values),
                "officers", jdbc.queryForList(FACTS + "select user_id::text code, display_name name from iam.users where user_id in (select officer_id from facts) order by display_name", values),
                "today", today().toString());
    }

    // ---------- The dashboard ----------

    /** f: the filters and the period of the page. Its measure and group are not used. */
    public Map<String, Object> overview(UUID userId, Figure f) {
        Figure all = f.in(Figure.ALL).by(Group.NONE), page = f.by(Group.NONE);
        String before = switch (f.period()) {
            case "this_year" -> "last_year";
            case "last_year" -> "y" + (today().getYear() - 2);
            default -> null;
        };
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("today", today().toString());
        result.put("total", count(userId, new Figure(Measure.REGISTERED, Group.NONE, null, null, null, null, null, Figure.ALL)).cases());
        for (Measure m : List.of(Measure.PENDING, Measure.OVERDUE)) result.put(m.name().toLowerCase(Locale.ROOT), count(userId, all.counting(m)).cases());
        for (Measure m : List.of(Measure.REGISTERED, Measure.DISPOSED, Measure.JUDGED)) {
            result.put(m.name().toLowerCase(Locale.ROOT), count(userId, page.counting(m)).cases());
            if (before != null) result.put(m.name().toLowerCase(Locale.ROOT) + "Before", count(userId, page.counting(m).in(before)).cases());
        }
        result.put("atGovernment", count(userId, all.counting(Measure.PENDING).at("GOVERNMENT_ACTION")).cases());
        result.put("registeredByMonth", count(userId, page.counting(Measure.REGISTERED).by(Group.MONTH)).rows());
        result.put("disposedByMonth", count(userId, page.counting(Measure.DISPOSED).by(Group.MONTH)).rows());
        result.put("districts", count(userId, page.counting(Measure.REGISTERED).by(Group.DISTRICT)).rows());
        result.put("caseTypes", count(userId, all.counting(Measure.PENDING).by(Group.CASE_TYPE)).rows());
        result.put("stages", waiting(userId, all));
        result.put("late", cases(userId, all.counting(Measure.OVERDUE), null).stream().limit(SHOWN).toList());
        result.put("patterns", patterns(userId, all));
        return result;
    }

    /** The pending cases of every stage: how many are overdue, how long they have waited, and the limit of the stage. */
    private List<Map<String, Object>> waiting(UUID userId, Figure f) {
        return jdbc.queryForList(FACTS + ", chosen as (select * from (" + counted(Measure.PENDING) + ") counted " + FILTERS + ")" + """
                select s.code, s.name, count(c.case_id)::int cases, count(c.case_id) filter (where c.overdue)::int overdue, round(avg(:today - c.stage_since))::int days,
                       (select (extract(epoch from max(d.default_sla)) / 86400)::int from workflow.definition_steps d where d.stage_id = s.stage_id) "limit"
                from ref.lifecycle_stages s left join chosen c on c.stage = s.code where s.is_active group by s.stage_id, s.code, s.name, s.sequence_no order by s.sequence_no
                """, values(userId, f));
    }

    // ---------- Worth checking ----------

    /** Without own_agents, which is in the same table: see AgentService. */
    public Map<String, Integer> limits() {
        Map<String, Integer> result = new LinkedHashMap<>();
        jdbc.query("select code, value from workflow.pattern_limits where code <> 'own_agents' order by array_position(array['rise_percent', 'rise_cases', 'slow_cases', 'load_times', 'load_cases', 'quiet_days'], code)", r -> {
            result.put(r.getString(1), r.getInt(2));
        });
        return result;
    }

    /** Fixed calculations, never the AI. Each has the numbers it used, and the figure that lists its cases. They are reasons to look, not findings about anyone. */
    public List<Map<String, Object>> patterns(UUID userId, Figure f) {
        Map<String, Integer> limit = limits();
        Figure all = f.in(Figure.ALL).by(Group.NONE);
        List<Map<String, Object>> result = new ArrayList<>();
        int pending = count(userId, all.counting(Measure.PENDING)).cases();
        List<Map<String, Object>> late = cases(userId, all.counting(Measure.OVERDUE), null);
        if (!late.isEmpty()) result.add(pattern("overdue", all.counting(Measure.OVERDUE), Map.of("n", count(userId, all.counting(Measure.OVERDUE)).cases(), "days", late.getFirst().get("daysLate"))));

        waiting(userId, all).stream().filter(s -> s.get("limit") != null && s.get("days") != null && (int) s.get("cases") >= limit.get("slow_cases") && (int) s.get("days") > (int) s.get("limit"))
                .sorted(Comparator.comparingDouble(s -> -(int) s.get("days") / (double) (int) s.get("limit"))).limit(2)
                .forEach(s -> result.add(pattern("slow", all.counting(Measure.PENDING).at((String) s.get("code")), Map.of("name", s.get("name"), "days", s.get("days"), "limit", s.get("limit"), "n", s.get("cases")))));

        Rise rise = rise(userId, all, Group.CASE_TYPE, limit);
        if (rise.enough() && rise.key() != null) result.add(pattern("rise", new Figure(Measure.REGISTERED, Group.MONTH, rise.key(), all.unitId(), all.district(), all.stage(), all.officerId(), "last_3_months"), rise.values()));
        Rise place = rise(userId, all, Group.DISTRICT, limit);
        if (place.enough() && place.key() != null && all.district() == null) result.add(pattern("rise", new Figure(Measure.REGISTERED, Group.MONTH, all.caseType(), all.unitId(), place.key(), all.stage(), all.officerId(), "last_3_months"), place.values()));

        List<Row> officers = count(userId, all.counting(Measure.PENDING).by(Group.OFFICER)).rows().stream().filter(r -> r.key() != null).toList();
        double average = officers.stream().mapToInt(Row::cases).average().orElse(0);
        if (officers.size() >= 3) officers.stream().filter(r -> r.cases() >= limit.get("load_cases") && r.cases() > average * limit.get("load_times")).limit(1)
                .forEach(r -> result.add(pattern("load", new Figure(Measure.PENDING, Group.NONE, all.caseType(), all.unitId(), all.district(), all.stage(), UUID.fromString(r.key()), Figure.ALL),
                        Map.of("name", r.name(), "n", r.cases(), "average", Math.round(average * 10) / 10.0))));

        int quiet = count(userId, all.counting(Measure.QUIET)).cases();
        if (quiet > 0) result.add(pattern("quiet", all.counting(Measure.QUIET), Map.of("n", quiet, "days", limit.get("quiet_days"))));
        if (!rise.enough() && pending > 0) result.add(pattern("short", null, Map.of("n", HISTORY_MONTHS)));
        return result;
    }

    private static Map<String, Object> pattern(String code, Figure behind, Map<String, Object> values) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("code", code);
        result.put("values", values);
        result.put("figure", behind);
        return result;
    }

    /** enough: there are cases old enough to compare with. key: what rises the most, or null. */
    record Rise(boolean enough, String key, Map<String, Object> values) {
    }

    /** New cases of the last 3 months, compared with the usual number for 3 months in the 9 months before. */
    Rise rise(UUID userId, Figure f, Group group, Map<String, Integer> limit) {
        LocalDate today = today(), recent = today.minusMonths(3), start = today.minusMonths(12);
        MapSqlParameterSource values = values(userId, f.in(Figure.ALL)).addValue("recent", recent).addValue("start", start);
        String chosen = FACTS + ", chosen as (select * from (" + counted(Measure.REGISTERED) + ") counted " + FILTERS + ")";
        LocalDate first = jdbc.queryForObject(chosen + "select min(registered) from chosen", values, LocalDate.class);
        if (first == null || first.isAfter(today.minusMonths(HISTORY_MONTHS))) return new Rise(false, null, Map.of());
        String key = key(group);
        return jdbc.query(chosen + "select k, " + name(group) + " name, now_cases, before_cases from (select " + key + " k, count(*) filter (where registered > :recent)::int now_cases, count(*) filter (where registered > :start and registered <= :recent)::int before_cases from chosen group by 1) g"
                        + " where k is not null and before_cases > 0 and now_cases >= :least and now_cases * 300 >= before_cases * (100 + :percent) order by now_cases * 1.0 / before_cases desc limit 1",
                values.addValue("least", limit.get("rise_cases")).addValue("percent", limit.get("rise_percent")), (r, i) -> new Rise(true, r.getString("k"), Map.of("name", r.getString("name"), "n", r.getInt("now_cases"),
                        "usual", Math.round(r.getInt("before_cases") * 10 / 3.0) / 10.0, "percent", Math.round(r.getInt("now_cases") * 300.0 / r.getInt("before_cases") - 100)))).stream().findFirst().orElse(new Rise(true, null, Map.of()));
    }

    @Transactional
    public Map<String, Integer> changeLimit(UUID userId, String code, Map<String, Object> data) {
        Integer old = limits().get(code);
        if (old == null) throw new Problem(HttpStatus.NOT_FOUND, "limit_not_found", "Time limit not found");
        String text = Objects.toString(data.get("value"), "").strip();
        if (!text.matches("\\d{1,4}") || Integer.parseInt(text) < 1 || Integer.parseInt(text) > 1000) throw InvalidForm.wrong(Map.of("value", "whole_number"));
        jdbc.update("update workflow.pattern_limits set value = :value where code = :code", Map.of("value", Integer.valueOf(text), "code", code));
        audit.record(userId, "update", "time_limit", null, null, Map.of(code, old), Map.of(code, Integer.valueOf(text)), "Limit for things worth checking changed: " + code);
        return limits();
    }
}
