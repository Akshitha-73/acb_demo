package in.ac.ap.acms.registration;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.*;

/** The rules for single fields, shared by every form. Each wrong field gets a problem code. The wording is in labels.js. */
public class FieldReader {
    public static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final LocalDate EARLIEST = LocalDate.of(1950, 1, 1);
    private static final BigDecimal MOST = new BigDecimal("9999999999999.99");

    public static final int LONG_TEXT = 4000;

    public final Map<String, String> errors = new LinkedHashMap<>();
    final LocalDateTime now;

    public FieldReader(Clock clock) {
        now = LocalDateTime.now(clock.withZone(INDIA));
    }

    public final String text(String at, Object value, boolean required, int max) {
        String text = value == null || value instanceof Map || value instanceof Collection ? "" : value.toString().replace("\u0000", "").strip();
        if (text.isEmpty()) {
            if (required) errors.put(at, "required");
            return null;
        }
        if (text.length() > max) errors.put(at, "too_long");
        return text;
    }

    public final String priority(String at, Object value, boolean required) {
        String wanted = text(at, value, required, 20);
        String priority = wanted == null ? "normal" : wanted;
        if (!Set.of("low", "normal", "high", "urgent").contains(priority)) errors.put(at, "unknown_choice");
        return priority;
    }

    public final UUID id(String at, Object value, boolean required) {
        String text = text(at, value, required, 100);
        if (text == null) return null;
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            errors.put(at, "unknown_choice");
            return null;
        }
    }

    public final BigDecimal money(String at, Object value, boolean required) {
        String text = text(at, value, required, 100);
        if (text == null) return null;
        if (!text.matches("-?\\d{1,40}(\\.\\d{1,40})?")) {
            errors.put(at, "not_a_number");
            return null;
        }
        BigDecimal amount = new BigDecimal(text);
        if (amount.signum() < 0) errors.put(at, "negative");
        else if (amount.compareTo(MOST) > 0) errors.put(at, "too_large");
        else if (amount.stripTrailingZeros().scale() > 2) errors.put(at, "too_many_decimals");
        else return amount.setScale(2, RoundingMode.UNNECESSARY);
        return null;
    }

    public final LocalDate date(String at, Object value, boolean required, boolean past) {
        String text = text(at, value, required, 100);
        if (text == null) return null;
        try {
            LocalDate date = LocalDate.parse(text);
            return inRange(at, date, past && date.isAfter(now.toLocalDate())) ? date : null;
        } catch (DateTimeParseException e) {
            errors.put(at, "bad_date");
            return null;
        }
    }

    public final LocalDateTime dateTime(String at, Object value, boolean required, boolean past) {
        String text = text(at, value, required, 100);
        if (text == null) return null;
        try {
            LocalDateTime time = LocalDateTime.parse(text);
            return inRange(at, time.toLocalDate(), past && time.isAfter(now)) ? time : null;
        } catch (DateTimeParseException e) {
            errors.put(at, "bad_date");
            return null;
        }
    }

    private boolean inRange(String at, LocalDate date, boolean future) {
        String problem = future ? "future_date" : date.isBefore(EARLIEST) || date.isAfter(now.toLocalDate().plusYears(50)) ? "date_out_of_range" : null;
        if (problem != null) errors.put(at, problem);
        return problem == null;
    }
}
