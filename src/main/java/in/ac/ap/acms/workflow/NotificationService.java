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
 * The wording is made when it is read: news of an agent names only the agent, a case the user can no longer open is left out, and a Discreet Enquiry says only that there is an update.
 */
@Service
public class NotificationService {
    /** The codes with wording under 'notice.' in labels.js. */
    public enum Code { ASSIGNED, TASK_NEW, DUE_SOON, OVERDUE, ESCALATED, DATE_CHANGED, INSTRUCTIONS, CLOSURE_REQUESTED, CLOSURE_APPROVED, CLOSURE_RETURNED, CASE_REOPENED, REGISTER_CASE, DOCUMENT_SENT, DOCUMENT_SIGN, DOCUMENT_RETURNED, DOCUMENT_APPROVED, AGENT_READY, AGENT_FAILED, RULE, RULE_WAITING, RULE_PAUSED, REPORT_READY }

    /** What a user may switch off in General settings. Everything else asks somebody to act, so it always arrives. */
    public static final Map<String, Set<Code>> CHOICES = Map.of("reminders", Set.of(Code.DUE_SOON), "updates", Set.of(Code.DATE_CHANGED, Code.CLOSURE_APPROVED, Code.CASE_REOPENED, Code.DOCUMENT_APPROVED));

    private static final String READABLE = CaseAccess.WITH_VISIBLE_CASES + ", mine as (select n.* from iam.notifications n where n.user_id = :userId and n.source_key is not null and (n.case_id in (select case_id from visible_cases) or n.case_id is null and coalesce(n.agent_run_id, n.rule_id, n.report_run_id) is not null)) ";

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

    /** A scheduled run is ready, or it did not work. It never says how many cases were found. */
    public void tellAgentRun(UUID to, UUID runId, boolean worked) {
        jdbc.update("""
                insert into iam.notifications(user_id, agent_run_id, template_code, title, body, source_key) values (:to, :run, :code, 'An agent has run', 'An agent has run', 'agent:' || :run) on conflict (user_id, source_key) do nothing
                """, Map.of("to", to, "run", runId, "code", (worked ? Code.AGENT_READY : Code.AGENT_FAILED).name()));
    }

    /** A scheduled report is ready. It never says what is in it. */
    public void tellReport(UUID to, UUID runId) {
        jdbc.update("""
                insert into iam.notifications(user_id, report_run_id, template_code, title, body, source_key) values (:to, :run, 'REPORT_READY', 'A report is ready', 'A report is ready', 'report:' || :run) on conflict (user_id, source_key) do nothing
                """, Map.of("to", to, "run", runId));
    }

    /** From a workflow rule. The same rule tells a person once for each event. dueOn: only for a due date. Returns whether it was sent: not if they cannot open the case. */
    public boolean tellFromRule(UUID to, UUID caseId, UUID ruleId, String event, LocalDate dueOn) {
        if (!access.canReadCase(to, caseId)) return false;
        return jdbc.update("""
                insert into iam.notifications(user_id, case_id, rule_id, template_code, title, body, source_key, due_on) values (:to, :case, :rule, 'RULE', 'You have a case update', 'You have a case update', 'rule:' || :rule || ':' || :event, :due)
                on conflict (user_id, source_key) do nothing""", new MapSqlParameterSource("to", to).addValue("case", caseId).addValue("rule", ruleId).addValue("event", event).addValue("due", dueOn, Types.DATE)) == 1;
    }

    /** For the DG, or the owner of an own rule: a rule is waiting for a decision, or it stopped itself. */
    public void tellAboutRule(UUID to, UUID ruleId, Code code, String key) {
        jdbc.update("insert into iam.notifications(user_id, rule_id, template_code, title, body, source_key) values (:to, :rule, :code, 'A workflow rule', 'A workflow rule', :code || ':' || :rule || ':' || :key) on conflict (user_id, source_key) do nothing",
                Map.of("to", to, "rule", ruleId, "code", code.name(), "key", key));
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
                       c.case_no, coalesce(t.code = 'DISCREET_ENQUIRY', false) discreet, k.title task, m.agent_run_id::text run_id, m.report_run_id::text report_run_id, p.name report, a.name agent, w.name rule, w.rule ->> 'when' rule_when
                from mine m left join casework.cases c using (case_id) left join ref.case_types t using (case_type_id) left join ai.agent_runs a on a.run_id = m.agent_run_id left join ai.case_rules w on w.rule_id = m.rule_id left join reporting.saved_report_runs p on p.run_id = m.report_run_id left join workflow.tasks k on k.task_id = m.task_id order by m.created_at desc, m.notification_id limit 50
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
            row.put("runId", r.getString("run_id"));
            row.put("agent", r.getString("agent"));
            row.put("reportId", r.getString("report_run_id"));
            row.put("report", r.getString("report"));
            row.put("rule", discreet ? null : r.getString("rule"));
            row.put("ruleWhen", discreet ? null : r.getString("rule_when"));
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
