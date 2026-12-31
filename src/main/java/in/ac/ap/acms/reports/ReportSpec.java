package in.ac.ap.acms.reports;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.stats.Figure;
import in.ac.ap.acms.stats.Figure.Group;
import in.ac.ap.acms.stats.Figure.Measure;
import org.springframework.http.HttpStatus;

import java.time.LocalDate;
import java.util.*;

/** What a report shows. It holds no numbers: they are counted when somebody opens the report, with the access of that person. */
record ReportSpec(Kind kind, String period, String caseType, UUID unitId, String district, String stage, UUID officerId, Measure cases, List<Column> columns) {
    enum Kind {SUMMARY, PENDING, OVERDUE, OFFICERS, STAGES, CONVICTIONS, MUNICIPALITIES, LIST}

    /** The columns of a list of cases. The case number is always there. Complainants and witnesses are not on offer. */
    enum Column {
        CATEGORY("category", "Case type"), UNIT("unit", "Range or unit"), DISTRICT("district", "District"), MUNICIPALITY("municipality", "Municipality"), DEPARTMENT("department", "Department"), OFFICER("officer", "Investigating Officer"), STAGE("stage", "Stage"),
        STATUS("status", "Status"), PRIORITY("priority", "Priority"), REGISTERED("registered", "Registered on"), STAGE_SINCE("stageSince", "In this stage since"), DUE("due", "Due date"), DAYS_LATE("daysLate", "Days late"), CLOSED("closed", "Closed on"), COURT_RESULT("courtResult", "Court result");

        final String key, title;

        Column(String key, String title) {
            this.key = key;
            this.title = title;
        }
    }

    private static final List<Column> USUAL = List.of(Column.CATEGORY, Column.UNIT, Column.OFFICER, Column.STAGE, Column.REGISTERED, Column.DUE, Column.DAYS_LATE);
    /** A list can be of cases in one of these states. */
    private static final Set<Measure> LISTS = EnumSet.of(Measure.REGISTERED, Measure.PENDING, Measure.DISPOSED, Measure.OVERDUE);

    static ReportSpec of(Map<String, Object> data) {
        try {
            Kind kind = Kind.valueOf(text(data, "kind").toUpperCase(Locale.ROOT));
            List<Column> columns = new ArrayList<>();
            if (data.get("columns") instanceof List<?> names) for (Object name : names) columns.add(Column.valueOf(String.valueOf(name).toUpperCase(Locale.ROOT)));
            Measure cases = switch (kind) {
                case PENDING -> Measure.PENDING;
                case OVERDUE -> Measure.OVERDUE;
                case LIST -> text(data, "cases") == null ? Measure.REGISTERED : Measure.valueOf(text(data, "cases").toUpperCase(Locale.ROOT));
                default -> null;
            };
            if (cases != null && !LISTS.contains(cases)) throw unknown();
            String officer = text(data, "officerId"), unit = text(data, "unitId");
            ReportSpec spec = new ReportSpec(kind, text(data, "period") == null ? "this_month" : text(data, "period"), text(data, "caseType"), unit == null ? null : UUID.fromString(unit), text(data, "district"), text(data, "stage"), officer == null ? null : UUID.fromString(officer),
                    cases, cases == null ? List.of() : columns.isEmpty() ? USUAL : columns.stream().distinct().sorted().toList());
            spec.figure(Measure.REGISTERED, Group.NONE); // refuses a period or a filter that does not exist
            return spec;
        } catch (IllegalArgumentException | NullPointerException e) {
            throw unknown();
        }
    }

    private static Problem unknown() {
        return new Problem(HttpStatus.BAD_REQUEST, "unknown_report", "This report cannot be made. Choose from the lists.");
    }

    private static String text(Map<String, Object> data, String key) {
        String value = Objects.toString(data.get(key), "");
        return value.isBlank() ? null : value;
    }

    /** What is pending or overdue is so today, whatever the period is. */
    static boolean isNow(Measure measure) {
        return measure == Measure.PENDING || measure == Measure.OVERDUE;
    }

    Figure figure(Measure measure, Group group) {
        return new Figure(measure, group, caseType, unitId, district, stage, officerId, isNow(measure) ? "all" : period);
    }

    /** The judgements of the period with this result. */
    Figure judged(String result, Group group) {
        return new Figure(Measure.JUDGED, group, caseType, unitId, district, stage, officerId, period, null, null, null, List.of(new Figure.Condition("courtResult", Figure.Op.IS, result)));
    }

    /** The same report for a finished week, month or quarter, such as w2026-12-21. */
    ReportSpec in(String period) {
        return new ReportSpec(kind, period, caseType, unitId, district, stage, officerId, cases, columns);
    }

    Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("kind", kind.name().toLowerCase(Locale.ROOT));
        map.put("period", period);
        map.put("caseType", caseType);
        map.put("unitId", Objects.toString(unitId, null));
        map.put("district", district);
        map.put("stage", stage);
        map.put("officerId", Objects.toString(officerId, null));
        map.put("cases", cases == null ? null : cases.name().toLowerCase(Locale.ROOT));
        map.put("columns", columns.stream().map(c -> c.name().toLowerCase(Locale.ROOT)).toList());
        map.values().removeIf(Objects::isNull);
        return map;
    }

    LocalDate[] days(LocalDate today) {
        return Figure.days(period, today);
    }
}
