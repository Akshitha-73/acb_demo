package in.ac.ap.acms.agents;

import in.ac.ap.acms.stats.Figure;
import in.ac.ap.acms.stats.Figure.Group;
import in.ac.ap.acms.stats.Figure.Measure;

import java.util.*;

/**
 * What an agent looks for: one check from the fixed list, and filters. There is no way to say anything else, and nothing here can change a case.
 * days: at least so many days, for the checks that have a number of days. period: only for the checks that count things that happened on a day.
 */
public record Job(Check check, String caseType, String stage, UUID unitId, String district, UUID officerId, Integer days, String documentType, String period) {
    /** The first five have their own query. The others are the measures of AI analytics. */
    public enum Check {
        OVERDUE, NO_EVIDENCE, QUIET, OPEN_TASKS, MISSING_DOCUMENT, PENDING, REGISTERED, DISPOSED, STAGE_DAYS, ESCALATED, REASSIGNED, JUDGED;

        public boolean hasDays() {
            return ordinal() <= PENDING.ordinal();
        }

        /** Null for the checks with their own query. */
        Measure measure() {
            return hasDays() ? null : Measure.valueOf(name());
        }

        public String code() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Optional<Check> of(Object code) {
            return Arrays.stream(values()).filter(c -> c.code().equals(code)).findFirst();
        }
    }

    /** "any" means that the case has no document at all. */
    static final List<String> DOCUMENTS = List.of("any", "statement", "office_note", "enquiry_report", "correspondence", "complaint_copy", "inspection_memo");

    /** The filters. Only a measure also has a period. */
    Figure figure() {
        return new Figure(check.measure() == null ? Measure.PENDING : check.measure(), Group.NONE, caseType, unitId, district, stage, officerId, check.hasDays() ? null : period);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("check", check == null ? null : check.code());
        map.put("documentType", documentType);
        map.put("days", days);
        map.put("caseType", caseType);
        map.put("stage", stage);
        map.put("unitId", unitId == null ? null : unitId.toString());
        map.put("district", district);
        map.put("officerId", officerId == null ? null : officerId.toString());
        map.put("period", period);
        map.values().removeIf(Objects::isNull);
        return map;
    }

    /** For a job that was checked when it was saved. */
    static Job saved(Map<String, Object> m) {
        return new Job(Check.of(m.get("check")).orElseThrow(), (String) m.get("caseType"), (String) m.get("stage"), id(m.get("unitId")), (String) m.get("district"), id(m.get("officerId")),
                m.get("days") instanceof Number n ? n.intValue() : null, (String) m.get("documentType"), (String) m.get("period"));
    }

    private static UUID id(Object value) {
        return value == null ? null : UUID.fromString(value.toString());
    }
}
