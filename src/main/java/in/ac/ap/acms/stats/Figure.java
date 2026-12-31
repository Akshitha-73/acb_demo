package in.ac.ap.acms.stats;

import in.ac.ap.acms.Problem;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One figure: what to count, how to group it, the filters and the period. Everything comes from a fixed list or is checked here,
 * so neither the AI nor a browser can put anything of its own into a query.
 */
public record Figure(Measure measure, Group group, String caseType, UUID unitId, String district, String stage, UUID officerId, String period, Calc calc, String field, String on, List<Condition> where) {
    /** Every measure counts cases, once each. So the list behind a number always has that many cases. */
    public enum Measure {REGISTERED, PENDING, DISPOSED, OVERDUE, STAGE_DAYS, ESCALATED, REASSIGNED, JUDGED, QUIET}

    public enum Group {
        NONE, MONTH, YEAR, CASE_TYPE, UNIT, DISTRICT, DEPARTMENT, STAGE, OFFICER,
        PRIORITY("priority"), STATUS("status"), OUTCOME("outcome"), SOURCE("source"), SECTION("sections"), CONFIDENTIALITY("confidentiality"), EVIDENCE_TYPE("evidenceType"), EVIDENCE_STATUS("evidenceStatus"),
        DOCUMENT_TYPE("documentType"), TASK_STATUS("taskStatus"), ACCUSED_DEPARTMENT("accusedDepartment"), DESIGNATION("designation"), ENQUIRY_OFFICER("enquiryOfficer"), SUPERVISOR("supervisor"), EVIDENCE_HOLDER("evidenceHolder"), COURT_RESULT("courtResult"), MUNICIPALITY("municipality");

        /** The field that is compared, or null for the columns of the case itself. A case can have several values, and is then in several groups. */
        final CaseField field;

        Group() {
            field = null;
        }

        Group(String code) {
            field = CaseField.of(code).orElseThrow();
        }
    }

    /** What is calculated from an amount or a number of each case. COUNT: only the cases are counted. */
    public enum Calc {COUNT, TOTAL, AVERAGE, HIGHEST, LOWEST}

    /** MISSING: nothing is recorded. NOT: this value is not among the recorded ones. */
    public enum Op {HAS, MISSING, MORE, AT_LEAST, LESS, AT_MOST, IS, NOT}

    /** One filter on a field of the shared list. The value is always a parameter, and never part of a query. */
    public record Condition(String field, Op op, String value) {
        public Condition {
            CaseField f = CaseField.of(field).orElseThrow(Figure::unknown);
            if (op == null || f.isPrivate()) throw unknown();
            switch (op) {
                case HAS, MISSING -> value = null;
                case MORE, AT_LEAST, LESS, AT_MOST -> {
                    if (!f.kind().isNumber() || value == null || !value.matches("\\d{1,13}(?:\\.\\d{1,2})?")) throw unknown();
                    value = new BigDecimal(value).stripTrailingZeros().toPlainString();
                }
                case IS, NOT -> {
                    if (f.kind().isNumber() && op == Op.IS && value != null && value.matches("\\d{1,13}(?:\\.\\d{1,2})?")) value = new BigDecimal(value).stripTrailingZeros().toPlainString();
                    else if (f.kind() != CaseField.Kind.CHOICE && f.kind() != CaseField.Kind.TEXT || value == null || value.isBlank() || value.length() > 100) throw unknown();
                }
            }
        }

        CaseField of() {
            return CaseField.of(field).orElseThrow();
        }

        boolean compares() {
            return op == Op.MORE || op == Op.AT_LEAST || op == Op.LESS || op == Op.AT_MOST || op == Op.IS && of().kind().isNumber();
        }
    }

    static final String ALL = "all";
    private static final Pattern CODE = Pattern.compile("[A-Z_]{2,40}"), PERIOD = Pattern.compile("all|this_month|last_month|last_(?:3|6|12)_months|this_year|last_year|this_week|last_week|this_quarter|last_quarter|w20\\d\\d-\\d\\d-\\d\\d|q20\\d\\d-[1-4]|y20\\d\\d|m20\\d\\d-(?:0[1-9]|1[0-2])");

    public Figure {
        Objects.requireNonNull(measure);
        if (group == null) group = Group.NONE;
        if (period == null) period = ALL;
        if (!PERIOD.matcher(period).matches() || wrong(caseType) || wrong(district) || wrong(stage)) throw unknown();
        if (period.startsWith("w20")) try {
            LocalDate.parse(period.substring(1));
        } catch (DateTimeException e) {
            throw unknown();
        }
        where = where == null ? List.of() : List.copyOf(where);
        if (where.size() > 5) throw unknown();
        if (calc != null && calc != Calc.COUNT && field == null) throw unknown();
        if (calc == null) calc = Calc.COUNT;
        if (calc == Calc.COUNT) field = null;
        // An amount belongs to the case, not to one of its stages.
        else if (measure == Measure.STAGE_DAYS || CaseField.of(field).filter(x -> x.kind().isNumber()).isEmpty()) throw unknown();
        // Adding percentages or days late says nothing.
        if (calc == Calc.TOTAL && !CaseField.AMOUNTS.contains(field) && !field.endsWith("Count")) calc = Calc.AVERAGE;
        if (on != null && (measure == Measure.STAGE_DAYS || CaseField.of(on).filter(x -> x.kind() == CaseField.Kind.DATE).isEmpty())) throw unknown();
        // A field of one form means that kind of case. The others do not have it, which is not the same as "not recorded".
        for (String type : needed(group, field, on, where)) {
            if (caseType == null) caseType = type;
            else if (!caseType.equals(type)) throw otherType();
        }
        if (caseType != null) for (Condition c : where) if (c.of().types().size() > 1 && !c.of().types().contains(caseType)) throw otherType();
    }

    private static Problem otherType() {
        return new Problem(HttpStatus.BAD_REQUEST, "field_other_type", "This detail is not on the form of that case type.");
    }

    /** Highest and lowest are about single cases: the one with that amount, or all of them if several have the same. */
    boolean isExtreme() {
        return calc == Calc.HIGHEST || calc == Calc.LOWEST;
    }

    /** Without the amounts and the other fields. */
    public Figure(Measure measure, Group group, String caseType, UUID unitId, String district, String stage, UUID officerId, String period) {
        this(measure, group, caseType, unitId, district, stage, officerId, period, null, null, null, null);
    }

    private static List<String> needed(Group group, String field, String on, List<Condition> where) {
        List<CaseField> used = new ArrayList<>();
        if (group.field != null) used.add(group.field);
        for (String code : Arrays.asList(field, on)) CaseField.of(code).ifPresent(used::add);
        where.forEach(c -> used.add(c.of()));
        return used.stream().map(CaseField::types).filter(t -> t.size() == 1).map(List::getFirst).distinct().toList();
    }

    /** The case types of a field that is on two forms, or an empty list. */
    List<String> twoTypes() {
        List<CaseField> used = new ArrayList<>();
        CaseField.of(on).ifPresent(used::add);
        where.forEach(c -> used.add(c.of()));
        return used.stream().map(CaseField::types).filter(t -> t.size() > 1).findFirst().orElse(List.of());
    }

    private static boolean wrong(String code) {
        return code != null && !CODE.matcher(code).matches();
    }

    private static Problem unknown() {
        return new Problem(HttpStatus.BAD_REQUEST, "unknown_figure", "This figure cannot be calculated. Choose from the lists.");
    }

    public static Figure of(Map<String, Object> data) {
        if (data == null) throw unknown();
        try {
            return new Figure(Measure.valueOf(text(data, "measure").toUpperCase(Locale.ROOT)), data.get("group") == null ? Group.NONE : Group.valueOf(text(data, "group").toUpperCase(Locale.ROOT)),
                    text(data, "caseType"), id(data, "unitId"), text(data, "district"), text(data, "stage"), id(data, "officerId"), text(data, "period"),
                    text(data, "calc") == null ? null : Calc.valueOf(text(data, "calc").toUpperCase(Locale.ROOT)), text(data, "field"), text(data, "on"), conditions(data.get("where")));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw unknown();
        }
    }

    private static List<Condition> conditions(Object list) {
        if (list == null) return null;
        if (!(list instanceof List<?> items) || items.size() > 5) throw unknown();
        List<Condition> result = new ArrayList<>();
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> m)) throw unknown();
            result.add(new Condition(Objects.toString(m.get("field"), ""), Op.valueOf(Objects.toString(m.get("op"), "").toUpperCase(Locale.ROOT)), m.get("value") == null ? null : m.get("value").toString()));
        }
        return result;
    }

    private static String text(Map<String, Object> data, String key) {
        String value = Objects.toString(data.get(key), "");
        return value.isBlank() ? null : value;
    }

    private static UUID id(Map<String, Object> data, String key) {
        String value = text(data, key);
        return value == null ? null : UUID.fromString(value);
    }

    public Figure counting(Measure measure) {
        return new Figure(measure, group, caseType, unitId, district, stage, officerId, period, calc, field, on, where);
    }

    public Figure by(Group group) {
        return new Figure(measure, group, caseType, unitId, district, stage, officerId, period, calc, field, on, where);
    }

    public Figure in(String period) {
        return new Figure(measure, group, caseType, unitId, district, stage, officerId, period, calc, field, on, where);
    }

    public Figure at(String stage) {
        return new Figure(measure, group, caseType, unitId, district, stage, officerId, period, calc, field, on, where);
    }

    /** The same cases with other conditions, and only counted. */
    Figure counted(List<Condition> where) {
        return new Figure(measure, group, caseType, unitId, district, stage, officerId, period, null, null, on, where);
    }

    /** The first day and the last day, or nulls for all time. "Last 3 months" ends today and starts on the same day three months ago. */
    public static LocalDate[] days(String period, LocalDate today) {
        LocalDate month = today.withDayOfMonth(1), year = today.withDayOfYear(1), monday = today.with(DayOfWeek.MONDAY), quarter = month.withMonth(month.getMonth().firstMonthOfQuarter().getValue());
        return switch (period) {
            case ALL -> new LocalDate[]{null, null};
            case "this_month" -> new LocalDate[]{month, today};
            case "last_month" -> new LocalDate[]{month.minusMonths(1), month.minusDays(1)};
            case "this_week" -> new LocalDate[]{monday, today};
            case "last_week" -> new LocalDate[]{monday.minusWeeks(1), monday.minusDays(1)};
            case "this_quarter" -> new LocalDate[]{quarter, today};
            case "last_quarter" -> new LocalDate[]{quarter.minusMonths(3), quarter.minusDays(1)};
            case "this_year" -> new LocalDate[]{year, today};
            case "last_year" -> new LocalDate[]{year.minusYears(1), year.minusDays(1)};
            default -> {
                if (period.startsWith("last_")) yield new LocalDate[]{today.minusMonths(Integer.parseInt(period.split("_")[1])).plusDays(1), today};
                if (period.startsWith("y")) yield new LocalDate[]{LocalDate.of(Integer.parseInt(period.substring(1)), 1, 1), LocalDate.of(Integer.parseInt(period.substring(1)), 12, 31)};
                // One week, from the Monday in or before that day.
                if (period.startsWith("w")) yield new LocalDate[]{LocalDate.parse(period.substring(1)).with(DayOfWeek.MONDAY), LocalDate.parse(period.substring(1)).with(DayOfWeek.SUNDAY)};
                if (period.startsWith("q")) {
                    LocalDate first = LocalDate.of(Integer.parseInt(period.substring(1, 5)), Integer.parseInt(period.substring(6)) * 3 - 2, 1);
                    yield new LocalDate[]{first, first.plusMonths(3).minusDays(1)};
                }
                YearMonth m = YearMonth.parse(period.substring(1));
                yield new LocalDate[]{m.atDay(1), m.atEndOfMonth()};
            }
        };
    }

    static boolean isName(Class<? extends Enum<?>> type, String name) {
        return Arrays.stream(type.getEnumConstants()).anyMatch(x -> x.name().equals(name));
    }
}
