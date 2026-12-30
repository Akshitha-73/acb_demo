package in.ac.ap.acms.workflow;

import in.ac.ap.acms.access.CaseAccess;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Types;
import java.time.LocalDate;
import java.util.*;

/**
 * The bell. A row says only which case and which kind of news, never what the case is about.
 * The wording is made when it is read: a case the user can no longer open is left out, and a Discreet Enquiry says only that there is an update.
 */
@Service
public class NotificationService {
    /** The codes with wording under 'notice.' in labels.js. */
    public enum Code { ASSIGNED, TASK_NEW, DUE_SOON, OVERDUE, ESCALATED, DATE_CHANGED, INSTRUCTIONS, CLOSURE_REQUESTED, CLOSURE_APPROVED, CLOSURE_RETURNED, CASE_REOPENED, REGISTER_CASE, DOCUMENT_SENT, DOCUMENT_SIGN, DOCUMENT_RETURNED, DOCUMENT_APPROVED }

    /** What a user may switch off in General settings. Everything else asks somebody to act, so it always arrives. */
    public static final Map<String, Set<Code>> CHOICES = Map.of("reminders", Set.of(Code.DUE_SOON), "updates", Set.of(Code.DATE_CHANGED, Code.CLOSURE_APPROVED, Code.CASE_REOPENED, Code.DOCUMENT_APPROVED));

    private static final String READABLE = CaseAccess.WITH_VISIBLE_CASES + ", mine as (select n.* from iam.notifications n join visible_cases using (case_id) where n.user_id = :userId and n.source_key is not null) ";

    private final NamedParameterJdbcTemplate jdbc;
    private final CaseAccess access;

    NotificationService(NamedParameterJdbcTemplate jdbc, CaseAccess access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    /** News that happens once, such as a new task. Nobody is told about their own action. */
    public void tell(UUID actor, UUID to, UUID caseId, UUID taskId, Code code) {
        if (!to.equals(actor)) once(to, caseId, taskId, code, null, null, code + ":" + UUID.randomUUID());
    }

    /** With the same key, the user is told only once. Returns whether this was the first time. */
    boolean once(UUID to, UUID caseId, UUID taskId, Code code, String deadline, LocalDate dueOn, String key) {
        if (isMuted(to, code) || !access.canReadCase(to, caseId)) return false;
        return jdbc.update("""
                insert into iam.notifications(user_id, case_id, task_id, template_code, title, body, source_key, deadline, due_on)
                values (:to, :case, :task, :code, 'You have a case update', 'You have a case update', :key, :deadline, :due) on conflict (user_id, source_key) do nothing
                """, new MapSqlParameterSource("to", to).addValue("case", caseId).addValue("task", taskId, Types.OTHER).addValue("code", code.name()).addValue("key", key)
                .addValue("deadline", deadline, Types.VARCHAR).addValue("due", dueOn, Types.DATE)) == 1;
    }

    private boolean isMuted(UUID userId, Code code) {
        return CHOICES.entrySet().stream().filter(c -> c.getValue().contains(code)).anyMatch(c -> Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from iam.user_settings where user_id = :user and :choice = any(muted))", Map.of("user", userId, "choice", c.getKey()), Boolean.class)));
    }

    Map<String, Object> list(UUID userId) {
        Map<String, Object> user = Map.of("userId", userId), result = new LinkedHashMap<>();
        result.put("unread", jdbc.queryForObject(READABLE + "select count(*) from mine where read_at is null", user, Integer.class));
        result.put("items", jdbc.query(READABLE + """
                select m.notification_id::text id, m.case_id::text case_id, m.template_code, m.deadline, m.due_on::text due_on, m.read_at is not null is_read, to_char(m.created_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "time",
                       c.case_no, t.code = 'DISCREET_ENQUIRY' discreet, k.title task
                from mine m join casework.cases c using (case_id) join ref.case_types t using (case_type_id) left join workflow.tasks k on k.task_id = m.task_id order by m.created_at desc, m.notification_id limit 50
                """, user, (r, i) -> {
            boolean discreet = r.getBoolean("discreet");
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", r.getString("id"));
            row.put("caseId", r.getString("case_id"));
            row.put("read", r.getBoolean("is_read"));
            row.put("time", r.getString("time"));
            row.put("code", discreet ? "CASE_UPDATE" : r.getString("template_code"));
            row.put("caseNo", discreet ? null : r.getString("case_no"));
            row.put("deadline", discreet ? null : r.getString("deadline"));
            row.put("dueOn", discreet ? null : r.getString("due_on"));
            row.put("task", discreet ? null : r.getString("task"));
            return row;
        }));
        return result;
    }

    /** Without an ID, all of them. Another user's notification is left as it is, without saying so. */
    void markRead(UUID userId, UUID notificationId) {
        jdbc.update("update iam.notifications set read_at = now() where user_id = :user and read_at is null and source_key is not null and (cast(:id as uuid) is null or notification_id = cast(:id as uuid))",
                new MapSqlParameterSource("user", userId).addValue("id", notificationId, Types.OTHER));
    }
}
