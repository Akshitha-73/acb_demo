package in.ac.ap.acms.stats;

import in.ac.ap.acms.Problem;
import org.springframework.http.HttpStatus;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One figure: what to count, how to group it, the filters and the period. Everything comes from a fixed list or is checked here,
 * so neither the AI nor a browser can put anything of its own into a query.
 */
public record Figure(Measure measure, Group group, String caseType, UUID unitId, String district, String stage, UUID officerId, String period) {
    /** Every measure counts cases, once each. So the list behind a number always has that many cases. */
    public enum Measure {REGISTERED, PENDING, DISPOSED, OVERDUE, STAGE_DAYS, ESCALATED, REASSIGNED, JUDGED, QUIET}

    public enum Group {NONE, MONTH, YEAR, CASE_TYPE, UNIT, DISTRICT, DEPARTMENT, STAGE, OFFICER}

    static final String ALL = "all";
    private static final Pattern CODE = Pattern.compile("[A-Z_]{2,40}"), PERIOD = Pattern.compile("all|this_month|last_month|last_(?:3|6|12)_months|this_year|last_year|y20\\d\\d|m20\\d\\d-(?:0[1-9]|1[0-2])");

    public Figure {
        Objects.requireNonNull(measure);
        if (group == null) group = Group.NONE;
        if (period == null) period = ALL;
        if (!PERIOD.matcher(period).matches() || wrong(caseType) || wrong(district) || wrong(stage)) throw unknown();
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
                    text(data, "caseType"), id(data, "unitId"), text(data, "district"), text(data, "stage"), id(data, "officerId"), text(data, "period"));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw unknown();
        }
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
        return new Figure(measure, group, caseType, unitId, district, stage, officerId, period);
    }

    public Figure by(Group group) {
        return new Figure(measure, group, caseType, unitId, district, stage, officerId, period);
    }

    public Figure in(String period) {
        return new Figure(measure, group, caseType, unitId, district, stage, officerId, period);
    }

    public Figure at(String stage) {
        return new Figure(measure, group, caseType, unitId, district, stage, officerId, period);
    }

    /** The first day and the last day, or nulls for all time. "Last 3 months" ends today and starts on the same day three months ago. */
    static LocalDate[] days(String period, LocalDate today) {
        LocalDate month = today.withDayOfMonth(1), year = today.withDayOfYear(1);
        return switch (period) {
            case ALL -> new LocalDate[]{null, null};
            case "this_month" -> new LocalDate[]{month, today};
            case "last_month" -> new LocalDate[]{month.minusMonths(1), month.minusDays(1)};
            case "this_year" -> new LocalDate[]{year, today};
            case "last_year" -> new LocalDate[]{year.minusYears(1), year.minusDays(1)};
            default -> {
                if (period.startsWith("last_")) yield new LocalDate[]{today.minusMonths(Integer.parseInt(period.split("_")[1])).plusDays(1), today};
                if (period.startsWith("y")) yield new LocalDate[]{LocalDate.of(Integer.parseInt(period.substring(1)), 1, 1), LocalDate.of(Integer.parseInt(period.substring(1)), 12, 31)};
                YearMonth m = YearMonth.parse(period.substring(1));
                yield new LocalDate[]{m.atDay(1), m.atEndOfMonth()};
            }
        };
    }

    static boolean isName(Class<? extends Enum<?>> type, String name) {
        return Arrays.stream(type.getEnumConstants()).anyMatch(x -> x.name().equals(name));
    }
}
