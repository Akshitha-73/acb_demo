package in.ac.ap.acms.access;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Records who changed what. With both old and new values, only the fields that differ are stored. */
@Component
public class AuditLog {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public AuditLog(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void record(UUID actor, String action, String type, UUID resourceId, UUID caseId, Map<String, Object> before, Map<String, Object> after, String reason) {
        if (before != null && after != null) {
            Map<String, Object> old = flat(before), changed = flat(after);
            old.entrySet().removeIf(e -> changed.containsKey(e.getKey()) && Objects.equals(text(e.getValue()), text(changed.get(e.getKey()))));
            Map<String, Object> original = flat(before);
            changed.entrySet().removeIf(e -> original.containsKey(e.getKey()) && Objects.equals(text(e.getValue()), text(original.get(e.getKey()))));
            before = old;
            after = changed;
        }
        jdbc.update("""
                        insert into audit.events(actor_user_id, action, resource_type, resource_id, case_id, before_data, after_data, reason, result)
                        values (?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, 'success')""",
                actor, action, type, resourceId, caseId, before == null ? null : json.writeValueAsString(before), after == null ? null : json.writeValueAsString(after), reason);
    }

    private String text(Object value) {
        return json.writeValueAsString(value);
    }

    /** One level only: details.income instead of the whole details block. */
    private static Map<String, Object> flat(Map<String, Object> values) {
        Map<String, Object> result = new LinkedHashMap<>();
        values.forEach((key, value) -> {
            if (value instanceof Map<?, ?> inner) inner.forEach((k, v) -> result.put(key + "." + k, v));
            else result.put(key, value);
        });
        return result;
    }
}
