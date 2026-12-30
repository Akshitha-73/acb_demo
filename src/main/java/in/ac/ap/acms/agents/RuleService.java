package in.ac.ap.acms.agents;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.agents.Rule.Action;
import in.ac.ap.acms.agents.Rule.Do;
import in.ac.ap.acms.agents.Rule.When;
import in.ac.ap.acms.registration.FieldReader;
import in.ac.ap.acms.registration.InvalidForm;
import in.ac.ap.acms.workflow.NotificationService;
import in.ac.ap.acms.workflow.NotificationService.Code;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.sql.Types;
import java.time.Clock;
import java.util.*;

/** The setup of workflow rules, and the decision of the DG. The administrator never gets a case or a number of cases from here. */
@Service
public class RuleService {
    private final NamedParameterJdbcTemplate jdbc;
    private final AuditLog audit;
    private final ObjectMapper json;
    private final Clock clock;
    private final AgentService agents;
    private final RuleReader reader;
    private final CaseAccess access;
    private final NotificationService notifications;

    RuleService(NamedParameterJdbcTemplate jdbc, AuditLog audit, ObjectMapper json, Clock clock, AgentService agents, RuleReader reader, CaseAccess access, NotificationService notifications) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
        this.agents = agents;
        this.reader = reader;
        this.access = access;
        this.notifications = notifications;
    }

    record Saved(UUID id, String name, String description, Rule rule, int version, String status, boolean on, boolean paused) {
    }

    private List<Saved> rules(String where, Map<String, Object> values) {
        return jdbc.query("select * from ai.case_rules " + where + " order by status <> 'waiting', created_at desc", values, (r, i) -> new Saved(r.getObject("rule_id", UUID.class), r.getString("name"), r.getString("description"), Rule.saved(agents.parse(r.getString("rule"))),
                r.getInt("version"), r.getString("status"), r.getBoolean("is_on"), r.getTimestamp("paused_at") != null));
    }

    Saved rule(UUID id) {
        return rules("where rule_id = :id", Map.of("id", id)).stream().findFirst().orElseThrow(() -> new Problem(HttpStatus.NOT_FOUND, "rule_not_found", "Rule not found"));
    }

    private Map<String, Object> shown(Saved s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.id().toString());
        m.put("name", s.name());
        m.put("description", s.description());
        m.put("rule", s.rule().toMap());
        m.put("version", s.version());
        m.put("status", s.status());
        m.put("on", s.on());
        m.put("paused", s.paused());
        Map<String, Object> names = new LinkedHashMap<>(agents.names(s.rule().unitId(), s.rule().officerId(), s.rule().district(), s.rule().caseType()));
        for (Action a : s.rule().then()) if (a.agentId() != null) names.put(a.agentId().toString(), agents.shared(a.agentId()).name());
        m.put("names", names);
        m.put("decisions", jdbc.queryForList("select version, approved, reason, u.display_name \"by\", to_char(decided_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') \"time\" from ai.rule_decisions d join iam.users u on u.user_id = d.decided_by where rule_id = :id order by decided_at desc limit 5", Map.of("id", s.id())));
        return m;
    }

    // ---------- Administrator ----------

    Map<String, Object> setup() {
        return Map.of("rules", rules("", Map.of()).stream().map(s -> {
            Map<String, Object> m = shown(s);
            // Only when it ran and whether it worked. Not for which case, and not how many cases there were.
            m.put("runs", jdbc.queryForList("select to_char(run_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') \"time\", status from ai.rule_runs where rule_id = :id order by run_at desc limit 5", Map.of("id", s.id())));
            return m;
        }).toList(), "options", lists());
    }

    private Map<String, List<Map<String, Object>>> lists() {
        Map<String, List<Map<String, Object>>> lists = new LinkedHashMap<>(agents.lists());
        lists.put("agents", agents.agentNames());
        return lists;
    }

    RuleReader.Reading read(UUID actor, Object text) {
        String description = Objects.toString(text, "").replace("\u0000", "").strip();
        if (description.isEmpty() || description.length() > AgentService.MAX_DESCRIPTION) throw new Problem(HttpStatus.BAD_REQUEST, "rule_description", "Describe the rule in up to 500 characters");
        RuleReader.Reading reading = reader.read(description, lists());
        Map<String, Object> after = new LinkedHashMap<>(Map.of("description", description, "outcome", reading.outcome()));
        if (reading.rule() != null) after.put("rule", reading.rule());
        audit.record(actor, "rule_described", "workflow_rule", null, null, null, after, "Description turned into a form");
        return reading;
    }

    /** A new rule and every change wait for the DG. Until then the rule is off, also if the version before was approved. */
    @Transactional
    public UUID save(UUID actor, UUID id, Map<String, Object> body) {
        FieldReader form = new FieldReader(clock);
        String name = form.text("name", body.get("name"), true, 100), description = form.text("description", body.get("description"), false, AgentService.MAX_DESCRIPTION);
        Rule rule = rule(form, AgentService.map(body.get("rule")));
        Map<String, String> errors = form.errors;
        if (!Boolean.TRUE.equals(body.get("confirmed"))) errors.put("confirmed", "agent_confirm");
        if (!errors.isEmpty()) throw InvalidForm.wrong(errors);
        Saved before = id == null ? null : rule(id);
        UUID saved = id == null ? UUID.randomUUID() : id;
        MapSqlParameterSource values = new MapSqlParameterSource("id", saved).addValue("name", name).addValue("description", description, Types.VARCHAR).addValue("rule", json.writeValueAsString(rule.toMap())).addValue("actor", actor);
        if (before == null) jdbc.update("insert into ai.case_rules(rule_id, name, description, rule, created_by) values (:id, :name, :description, cast(:rule as jsonb), :actor)", values);
        else jdbc.update("update ai.case_rules set name = :name, description = coalesce(:description, description), rule = cast(:rule as jsonb), version = version + 1, status = 'waiting', is_on = false, active_from = null, paused_at = null, updated_at = now() where rule_id = :id", values);
        int version = before == null ? 1 : before.version() + 1;
        audit.record(actor, before == null ? "create" : "update", "workflow_rule", saved, null, before == null ? null : Map.of("name", before.name(), "rule", before.rule().toMap(), "status", before.status()), Map.of("name", name, "rule", rule.toMap(), "status", "waiting"), "Waiting for the DG");
        access.directors().stream().filter(p -> access.hasRank(p.userId(), "DG")).forEach(p -> notifications.tellAboutRule(p.userId(), saved, Code.RULE_WAITING, String.valueOf(version)));
        return saved;
    }

    /** Off at any time. On again only if the DG approved this version, and by the DG only if the rule had stopped itself. It starts with new events. */
    @Transactional
    public void setOn(UUID actor, UUID id, boolean on, boolean director) {
        Saved s = rule(id);
        if (on && !s.status().equals("approved")) throw new Problem(HttpStatus.CONFLICT, "rule_not_approved", "The DG has not approved this rule");
        if (on && s.paused() && !director) throw new Problem(HttpStatus.CONFLICT, "rule_paused", "This rule stopped itself because it fitted too many cases. Only the DG can switch it on again.");
        if (s.on() == on) return;
        jdbc.update("update ai.case_rules set is_on = :on, active_from = case when :on then now() else active_from end, paused_at = case when :on then null else paused_at end, updated_at = now() where rule_id = :id", Map.of("on", on, "id", id));
        audit.record(actor, on ? "rule_on" : "rule_off", "workflow_rule", id, null, null, Map.of("name", s.name(), "version", s.version()), on ? "Works for new events from now on" : "Switched off");
    }

    // ---------- DG ----------

    List<Map<String, Object>> forDirector() {
        return rules("", Map.of()).stream().map(this::shown).toList();
    }

    /** version: the one the DG has seen, so that a change in the meantime is never approved unseen. */
    @Transactional
    public void decide(UUID actor, UUID id, Map<String, Object> body) {
        FieldReader form = new FieldReader(clock);
        boolean approve = Boolean.TRUE.equals(body.get("approve"));
        String reason = form.text("reason", body.get("reason"), !approve, 1000);
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        Saved s = rule(id);
        int changed = jdbc.update("update ai.case_rules set status = :status, is_on = :on, active_from = case when :on then now() end, paused_at = null, updated_at = now() where rule_id = :id and status = 'waiting' and version = :version",
                Map.of("status", approve ? "approved" : "returned", "on", approve, "id", id, "version", body.get("version") instanceof Number n ? n.intValue() : -1));
        if (changed == 0) throw new Problem(HttpStatus.CONFLICT, "rule_changed", "This rule was changed or decided in the meantime. Open it again.");
        jdbc.update("insert into ai.rule_decisions(rule_id, version, rule, approved, reason, decided_by) values (:id, :version, cast(:rule as jsonb), :approved, :reason, :actor)",
                new MapSqlParameterSource("id", id).addValue("version", s.version()).addValue("rule", json.writeValueAsString(s.rule().toMap())).addValue("approved", approve).addValue("reason", reason, Types.VARCHAR).addValue("actor", actor));
        audit.record(actor, approve ? "approve_rule" : "return_rule", "workflow_rule", id, null, Map.of("name", s.name(), "status", "waiting"), Map.of("name", s.name(), "status", approve ? "approved" : "returned", "version", s.version()), approve ? "Works for new events from now on" : reason);
    }

    // ---------- The form: only what is on the lists ----------

    private Rule rule(FieldReader form, Map<String, Object> m) {
        Map<String, String> errors = form.errors;
        When when = Rule.of(When.class, m.get("when")).orElse(null);
        if (when == null) errors.put("when", "required");
        Integer days = when == When.OVERDUE ? AgentService.whole(form, "days", m.get("days"), 1, 365) : null;
        if (when == When.OVERDUE && days == null) errors.putIfAbsent("days", "required");
        Map<String, List<Map<String, Object>>> lists = lists();
        String type = AgentService.listed(form, m, "caseType", lists.get("caseTypes")), stage = AgentService.listed(form, m, "stage", lists.get("stages")), district = AgentService.listed(form, m, "district", lists.get("districts"));
        String unit = AgentService.listed(form, m, "unitId", lists.get("units")), officer = AgentService.listed(form, m, "officerId", lists.get("officers"));
        List<Action> then = new ArrayList<>();
        List<?> actions = m.get("then") instanceof List<?> list ? list : List.of();
        if (actions.isEmpty()) errors.put("then", "rule_no_action");
        if (actions.size() > Rule.MOST_ACTIONS) errors.put("then", "rule_three_actions");
        for (int i = 0; i < Math.min(actions.size(), Rule.MOST_ACTIONS); i++) {
            Map<String, Object> a = AgentService.map(actions.get(i));
            String at = "then:" + i + ":";
            Do does = Rule.of(Do.class, a.get("do")).orElse(null);
            if (does == null) {
                errors.put(at + "do", "required");
                continue;
            }
            Action action = switch (does) {
                case NOTIFY_OFFICER, NOTIFY_SUPERVISOR -> new Action(does, null, null, null, null);
                case ADD_TASK -> {
                    if (when == When.CLOSURE_REQUESTED) errors.put(at + "do", "rule_task_closure");
                    Integer due = AgentService.whole(form, at + "dueDays", a.get("dueDays"), 1, 365);
                    if (due == null) errors.putIfAbsent(at + "dueDays", "required");
                    yield new Action(does, form.text(at + "title", a.get("title"), true, 200), due, null, null);
                }
                case RUN_AGENT -> {
                    Map<String, Object> agent = new HashMap<>();
                    agent.put(at + "agentId", a.get("agentId"));
                    String chosen = AgentService.listed(form, agent, at + "agentId", lists.get("agents")), who = Objects.toString(a.get("who"), "");
                    if (chosen == null) errors.putIfAbsent(at + "agentId", "required");
                    if (!Set.of("officer", "supervisor").contains(who)) errors.put(at + "who", "required");
                    yield new Action(does, null, null, chosen == null || errors.containsKey(at + "agentId") ? null : UUID.fromString(chosen), who);
                }
            };
            if (then.contains(action)) errors.put(at + "do", "rule_twice");
            then.add(action);
        }
        if (!errors.isEmpty()) return null;
        return new Rule(when, days, type, stage, unit == null ? null : UUID.fromString(unit), district, officer == null ? null : UUID.fromString(officer), List.copyOf(then));
    }
}
