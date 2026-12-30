package in.ac.ap.acms.agents;

import in.ac.ap.acms.registration.FieldReader;

import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

/** When an agent runs by itself, in Indian time, on the hour. day: 1 (Monday) to 7 for weekly, 1 to 28 for monthly. */
public record Timing(String every, Integer day, Integer hour) {
    static final String MANUAL = "manual";
    static final List<String> CHOICES = List.of(MANUAL, "daily", "weekly", "monthly");
    static final int USUAL_HOUR = 8;

    /** The first time after a moment. Null if it runs only by hand. */
    Instant next(Instant after) {
        if (every.equals(MANUAL)) return null;
        ZonedDateTime from = after.atZone(FieldReader.INDIA), at = from.with(LocalTime.of(hour, 0));
        return switch (every) {
            case "daily" -> later(at, from, Period.ofDays(1));
            case "weekly" -> later(at.with(TemporalAdjusters.nextOrSame(DayOfWeek.of(day))), from, Period.ofWeeks(1));
            default -> later(at.withDayOfMonth(day), from, Period.ofMonths(1));
        };
    }

    private static Instant later(ZonedDateTime at, ZonedDateTime from, Period step) {
        return (at.isAfter(from) ? at : at.plus(step)).toInstant();
    }

    Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("every", every);
        map.put("day", day);
        map.put("hour", hour);
        map.values().removeIf(Objects::isNull);
        return map;
    }

    static Timing saved(Map<String, Object> m) {
        return new Timing((String) m.get("every"), m.get("day") instanceof Number d ? d.intValue() : null, m.get("hour") instanceof Number h ? h.intValue() : null);
    }
}
