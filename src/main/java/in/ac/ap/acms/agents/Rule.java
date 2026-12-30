package in.ac.ap.acms.agents;

import in.ac.ap.acms.stats.Figure;
import in.ac.ap.acms.stats.Figure.Group;
import in.ac.ap.acms.stats.Figure.Measure;

import java.util.*;

/**
 * A workflow rule: when something happens, if the case fits, then up to three actions from the fixed list.
 * No action can assign an officer, change a stage, approve or close. days: only for an overdue case or one that is due soon, and at least 1.
 * An own rule acts only for its owner: NOTIFY_ME, ADD_TASK on a case assigned to them, or RUN_AGENT for "me". DUE_IN is only for own rules.
 */
public record Rule(When when, Integer days, String caseType, String stage, UUID unitId, String district, UUID officerId, List<Action> then) {
    static final int MOST_ACTIONS = 3;

    public enum When {CASE_REGISTERED, STAGE_CHANGED, OVERDUE, EVIDENCE_ADDED, DOCUMENT_APPROVED, CLOSURE_REQUESTED, DUE_IN;

        boolean hasDays() {
            return this == OVERDUE || this == DUE_IN;
        }
    }

    public enum Do {NOTIFY_OFFICER, NOTIFY_SUPERVISOR, ADD_TASK, RUN_AGENT, NOTIFY_ME}

    /** For whom an own rule runs an agent. */
    static final String ME = "me";

    /** title and dueDays: for a task. agentId and who (officer or supervisor, or me in an own rule): for an agent. */
    public record Action(Do does, String title, Integer dueDays, UUID agentId, String who) {
        Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("do", code(does));
            map.put("title", title);
            map.put("dueDays", dueDays);
            map.put("agentId", agentId == null ? null : agentId.toString());
            map.put("who", who);
            map.values().removeIf(Objects::isNull);
            return map;
        }
    }

    static String code(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    static <E extends Enum<E>> Optional<E> of(Class<E> type, Object code) {
        return Arrays.stream(type.getEnumConstants()).filter(e -> code(e).equals(code)).findFirst();
    }

    Figure filters() {
        return new Figure(Measure.PENDING, Group.NONE, caseType, unitId, district, stage, officerId, null);
    }

    Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("when", code(when));
        map.put("days", days);
        map.put("caseType", caseType);
        map.put("stage", stage);
        map.put("unitId", unitId == null ? null : unitId.toString());
        map.put("district", district);
        map.put("officerId", officerId == null ? null : officerId.toString());
        map.values().removeIf(Objects::isNull);
        map.put("then", then.stream().map(Action::toMap).toList());
        return map;
    }

    /** For a rule that was checked when it was saved. */
    static Rule saved(Map<String, Object> m) {
        List<Action> then = ((List<?>) m.get("then")).stream().map(x -> (Map<?, ?>) x).map(a -> new Action(of(Do.class, a.get("do")).orElseThrow(), (String) a.get("title"), number(a.get("dueDays")), id(a.get("agentId")), (String) a.get("who"))).toList();
        return new Rule(of(When.class, m.get("when")).orElseThrow(), number(m.get("days")), (String) m.get("caseType"), (String) m.get("stage"), id(m.get("unitId")), (String) m.get("district"), id(m.get("officerId")), then);
    }

    private static Integer number(Object value) {
        return value instanceof Number n ? n.intValue() : null;
    }

    private static UUID id(Object value) {
        return value == null ? null : UUID.fromString(value.toString());
    }
}
