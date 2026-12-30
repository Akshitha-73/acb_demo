package in.ac.ap.acms.agents;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.access.Needs;
import in.ac.ap.acms.agents.Rule.Action;
import in.ac.ap.acms.agents.Rule.When;
import in.ac.ap.acms.agents.RuleService.Saved;
import in.ac.ap.acms.registration.InvalidForm;
import in.ac.ap.acms.stats.StatsService;
import in.ac.ap.acms.workflow.AssignmentService;
import in.ac.ap.acms.workflow.DeadlineService;
import in.ac.ap.acms.workflow.NotificationService;
import in.ac.ap.acms.workflow.NotificationService.Code;
import in.ac.ap.acms.workflow.TaskService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Runs the approved rules, and the own rules of officers. An own rule sees only what its owner can open at that moment, and acts only for its owner. It looks at the records that the app keeps anyway, so an action of a user never waits for a rule and never fails because of one.
 * <p>
 * Once for each event: the row in ai.rule_runs is made before anything is done, and only one can exist for a rule and an event.
 * No endless chains: what a rule does (news, a task, an agent that reads) is none of the events. A case that is late only because of a task does not count as overdue here.
 */
@Service
public class RuleEngine {
    private static final Logger log = LoggerFactory.getLogger(RuleEngine.class);
    /** DEMO ASSUMPTION: a rule that fits more cases than this in one hour stops itself, and the DG is told, or the owner of an own rule. */
    static final int MOST_IN_AN_HOUR = 20;
    private static final int LISTED = 100;

    private final NamedParameterJdbcTemplate jdbc;
    private final RuleService rules;
    private final StatsService stats;
    private final AgentRunner agents;
    private final AssignmentService assignment;
    private final DeadlineService deadlines;
    private final TaskService tasks;
    private final NotificationService notifications;
    private final CaseAccess access;
    private final AuditLog audit;
    private final ObjectMapper json;
    private final Clock clock;

    RuleEngine(NamedParameterJdbcTemplate jdbc, RuleService rules, StatsService stats, AgentRunner agents, AssignmentService assignment, DeadlineService deadlines, TaskService tasks, NotificationService notifications, CaseAccess access, AuditLog audit, ObjectMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.rules = rules;
        this.stats = stats;
        this.agents = agents;
        this.assignment = assignment;
        this.deadlines = deadlines;
        this.tasks = tasks;
        this.notifications = notifications;
        this.access = access;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
    }

    // ---------- The events ----------

    record Event(UUID caseId, String caseNo, String key, Timestamp at, UUID actor) {
    }

    /**
     * The running due dates of a case: of its present stage, and the one given to its confirmed officer until closure is asked for. Two different dates are two events.
     * It happens on the day that is so many days before, or when the date was set, if that was later. Once the date has passed it is not "due soon" any more.
     */
    private static final String DUE_SOON = """
            select c.case_id, 'due:' || cast(:late as int) || ':' || c.case_id || ':' || d.due, greatest((d.due - cast(:late as int))::timestamp at time zone 'Asia/Kolkata',
                (select max(v.occurred_at) from workflow.events v where v.case_id = c.case_id and v.event_type in ('case_registered', 'stage_changed', 'stage_moved_back', 'officer_confirmed', 'officer_reassigned', 'date_extended'))), null::uuid, null
            from casework.cases c cross join lateral (
                select (g.due_at at time zone 'Asia/Kolkata')::date due from workflow.case_stages g where g.case_id = c.case_id and g.status = 'in_progress'
                union select a.due_on from casework.case_assignments a where a.case_id = c.case_id and a.status = 'active' and a.effective_to is null and not a.is_suggestion
                    and not exists (select 1 from workflow.closure_requests q where q.case_id = c.case_id and q.status = 'pending')) d
            where d.due between :today and :today + cast(:late as int) and lower(c.status) not in ('closed', 'disposed', 'judgement')""";

    /** case_id, key, at, actor and to_stage. */
    private static String events(When when) {
        return switch (when) {
            case CASE_REGISTERED -> "select case_id, event_id::text key, occurred_at at, actor_id actor, null::text to_stage from workflow.events where event_type = 'case_registered'";
            case STAGE_CHANGED -> "select case_id, event_id::text, occurred_at, actor_id, to_status from workflow.events where event_type in ('stage_changed', 'stage_moved_back') and to_status in (select code from ref.lifecycle_stages)";
            case CLOSURE_REQUESTED -> "select case_id, event_id::text, occurred_at, actor_id, null from workflow.events where event_type = 'closure_requested'";
            case EVIDENCE_ADDED -> "select case_id, evidence_id::text, created_at, created_by, null from docs.evidence_items where custody_status <> 'withdrawn' and set_aside_at is null";
            case DOCUMENT_APPROVED -> "select case_id, draft_id::text, decided_at, decided_by, null from docs.drafts where status = 'approved' and set_aside_at is null";
            case DUE_IN -> DUE_SOON;
            // The day on which the case is late by so many days. A new due date is a new event.
            case OVERDUE -> """
                    select c.case_id, c.case_id || ':' || d.due, (d.due + cast(:late as int))::timestamp at time zone 'Asia/Kolkata', null::uuid, null from casework.cases c cross join lateral (select least(
                        (select (g.due_at at time zone 'Asia/Kolkata')::date from workflow.case_stages g where g.case_id = c.case_id and g.status = 'in_progress' limit 1),
                        (select min(e.due_on) from workflow.escalations e where e.case_id = c.case_id and e.status = 'open' and e.reason_code = 'overdue' and e.source_key is not null and e.task_id is null)) due) d
                    where d.due + cast(:late as int) <= :today and lower(c.status) not in ('closed', 'disposed', 'judgement')""";
        };
    }

    /** facts: with the access of a person, or FACTS_OF_ALL for running. */
    private List<Event> find(String facts, UUID userId, Rule rule, Timestamp since, UUID notYetBy, int most) {
        MapSqlParameterSource values = stats.values(userId, rule.filters()).addValue("since", since).addValue("late", rule.days(), Types.INTEGER).addValue("rule", notYetBy, Types.OTHER).addValue("most", most);
        // For a change of stage, the filter is about the new stage, even if the case has moved on since.
        return jdbc.query(facts + ", events(case_id, key, at, actor, to_stage) as (" + events(rule.when()) + """
                ) select case_id, case_no, key, at, actor from (
                    select f.case_id, f.case_no, f.case_type, f.unit_id, f.district, coalesce(e.to_stage, f.stage) stage, f.officer_id, f.registered on_day, e.key, e.at, e.actor from facts f join events e using (case_id)) counted
                """ + StatsService.FILTERS + " and at > :since and not exists (select 1 from ai.rule_runs r where r.rule_id = :rule and r.event_key = counted.key) order by at limit :most", values,
                (r, i) -> new Event(r.getObject("case_id", UUID.class), r.getString("case_no"), r.getString("key"), r.getTimestamp("at"), r.getObject("actor", UUID.class)));
    }

    /** For the DG: which cases the rule would have fitted in the last 30 days. For overdue cases this comes from the dates as they are now. */
    Map<String, Object> preview(UUID userId, UUID ruleId) {
        Rule rule = rules.rule(ruleId).rule();
        List<Event> found = find(StatsService.FACTS, userId, rule, Timestamp.from(clock.instant().minus(Duration.ofDays(30))), null, 1000);
        audit.record(userId, "preview_rule", "workflow_rule", ruleId, null, null, null, "Matches of the last 30 days");
        return Map.of("count", found.size(), "cases", found.stream().sorted(Comparator.comparing(Event::at).reversed()).limit(LISTED).map(e -> Map.of("caseId", e.caseId().toString(), "caseNo", e.caseNo(), "on", e.at().toInstant().atZone(in.ac.ap.acms.registration.FieldReader.INDIA).toLocalDate().toString())).toList());
    }

    // ---------- Running ----------

    /** Every rule that is on, for every new event. Safe to run twice at once. */
    public void runAll() {
        jdbc.update("update ai.rule_runs set status = 'failed' where status = 'running' and run_at < now() - interval '10 minutes'", Map.of());
        for (Map<String, Object> on : jdbc.queryForList("select rule_id, active_from, greatest(active_from, looked_at - interval '10 minutes') looked from ai.case_rules where is_on order by created_at", Map.of())) {
            UUID id = (UUID) on.get("rule_id");
            try {
                Saved rule = rules.any(id);
                if (rule.owner() == null) run(rule, (Timestamp) on.get("active_from"), (Timestamp) on.get("active_from"));
                else if (access.account(rule.owner()).filter(a -> a.permissions().contains(Needs.OWN_AGENT)).isEmpty()) stop(rule);
                else {
                    Instant looked = clock.instant();
                    run(rule, (Timestamp) on.get("active_from"), (Timestamp) on.get("looked"));
                    // A case that is given to the owner later does not bring its old events along. 10 minutes are left for an action that was still being saved.
                    jdbc.update("update ai.case_rules set looked_at = :looked where rule_id = :id and version = :version and is_on", Map.of("looked", Timestamp.from(looked), "id", id, "version", rule.version()));
                }
            } catch (RuntimeException e) {
                log.error("Workflow rule {} could not be run", id, e);
            }
        }
        finishWaiting();
    }

    /** The owner was disabled or has another rank now. They switch their rules on again themselves, and then for new events only. */
    private void stop(Saved rule) {
        if (jdbc.update("update ai.case_rules set is_on = false, updated_at = now() where rule_id = :id and is_on", Map.of("id", rule.id())) == 1)
            audit.record(null, "rule_off", "own_rule", rule.id(), null, null, null, "Its owner may not have own rules now");
    }

    /** since: when the rule was switched on. from: the first moment of the events to look at. */
    private void run(Saved rule, Timestamp since, Timestamp from) {
        List<Event> found = find(rule.owner() == null ? StatsService.FACTS_OF_ALL : StatsService.FACTS, rule.owner(), rule.rule(), from, rule.id(), MOST_IN_AN_HOUR + 1);
        if (found.isEmpty()) return;
        int before = Objects.requireNonNull(jdbc.queryForObject("select count(*)::int from ai.rule_runs where rule_id = :id and run_at > greatest(now() - interval '1 hour', :since)", Map.of("id", rule.id(), "since", since), Integer.class));
        if (before + found.size() > MOST_IN_AN_HOUR) {
            pause(rule);
            return;
        }
        for (Event event : found) {
            // Switched off or changed while this was running: stop at once.
            Saved now = rules.any(rule.id());
            if (!now.on() || now.version() != rule.version()) return;
            handle(rule, event);
        }
    }

    /** Nothing more is done, also not for a part of the cases. */
    private void pause(Saved rule) {
        if (jdbc.update("update ai.case_rules set is_on = false, paused_at = now(), updated_at = now() where rule_id = :id and is_on", Map.of("id", rule.id())) == 0) return;
        if (rule.owner() != null) {
            audit.record(null, "rule_paused", "own_rule", rule.id(), null, null, null, "Fitted more cases in one hour than allowed");
            notifications.tellAboutRule(rule.owner(), rule.id(), Code.RULE_PAUSED, clock.instant().toString());
            return;
        }
        audit.record(null, "rule_paused", "workflow_rule", rule.id(), null, null, Map.of("name", rule.name(), "limit", MOST_IN_AN_HOUR), "Fitted more cases in one hour than allowed");
        access.directors().stream().filter(p -> access.hasRank(p.userId(), "DG")).forEach(p -> notifications.tellAboutRule(p.userId(), rule.id(), Code.RULE_PAUSED, clock.instant().toString()));
    }

    private void handle(Saved rule, Event event) {
        UUID run = UUID.randomUUID();
        int mine = jdbc.update("insert into ai.rule_runs(rule_run_id, rule_id, version, event_key, case_id, event_at) values (:run, :rule, :version, :key, :case, :at) on conflict (rule_id, event_key) do nothing",
                Map.of("run", run, "rule", rule.id(), "version", rule.version(), "key", event.key(), "case", event.caseId(), "at", event.at()));
        if (mine == 0) return;
        List<Map<String, Object>> results = new ArrayList<>();
        for (Action action : rule.rule().then()) results.add(perform(rule, event, action));
        finish(run, rule, event.caseId(), results);
    }

    private void finish(UUID run, Saved rule, UUID caseId, List<Map<String, Object>> results) {
        String status = results.stream().anyMatch(r -> r.get("result").equals("waiting")) ? "waiting" : results.stream().anyMatch(r -> r.get("result").equals("failed")) ? "failed" : "done";
        jdbc.update("update ai.rule_runs set status = :status, results = cast(:results as jsonb) where rule_run_id = :run", Map.of("status", status, "results", json.writeValueAsString(results), "run", run));
        // Other people read the audit log. The case would tell them what an own rule looks for.
        if (rule.owner() != null) audit.record(null, "rule_run", "own_rule", rule.id(), null, null, null, "Own workflow rule has run");
        else audit.record(null, "rule_run", "rule_run", run, caseId, null, Map.of("rule", rule.name(), "status", status, "actions", results.stream().map(r -> r.get("do") + ": " + r.get("result")).toList()), "Workflow rule, approved by the DG");
    }

    // ---------- The actions ----------

    /** result: done, skipped (with a reason under 'rule.skip.' in labels.js), waiting or failed. */
    private static Map<String, Object> result(Action action, String result, String reason, String who) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("do", Rule.code(action.does()));
        m.put("result", result);
        m.put("reason", reason);
        m.put("who", who);
        return m;
    }

    private Map<String, Object> perform(Saved rule, Event event, Action action) {
        try {
            if (rule.owner() != null) return performOwn(rule, event, action);
            AssignmentService.Officer officer = assignment.current(event.caseId()).orElse(null);
            boolean forSupervisor = action.does() == Rule.Do.NOTIFY_SUPERVISOR || "supervisor".equals(action.who());
            UUID to = forSupervisor ? deadlines.supervisorFor(event.caseId(), officer == null ? List.of() : List.of(officer.userId())) : officer == null ? null : officer.userId();
            if (to == null || !access.canReadCase(to, event.caseId())) return result(action, "skipped", "nobody", null);
            String name = jdbc.queryForObject("select display_name from iam.users where user_id = :id", Map.of("id", to), String.class);
            return switch (action.does()) {
                case NOTIFY_ME -> throw new IllegalStateException("Only for own rules");
                case NOTIFY_OFFICER, NOTIFY_SUPERVISOR -> {
                    // As everywhere in the app, nobody is told about what they did themselves.
                    if (to.equals(event.actor())) yield result(action, "skipped", "own_action", name);
                    if (alreadySent(to, rule, event)) yield result(action, "skipped", "already_sent", name);
                    yield notifications.tellFromRule(to, event.caseId(), rule.id(), event.key(), null) ? result(action, "done", null, name) : result(action, "skipped", "already_sent", name);
                }
                case ADD_TASK -> {
                    if (access.isClosed(event.caseId())) yield result(action, "skipped", "closed", name);
                    // Before a senior officer has confirmed the officer, a case can have no tasks. The rule waits for it.
                    if (officer.suggestion()) yield result(action, "waiting", "not_confirmed", name);
                    tasks.createByRule(to, event.caseId(), rule.name(), Map.of("title", action.title(), "ownerId", to.toString(), "dueOn", stats.today().plusDays(action.dueDays()).toString(), "priority", "normal"));
                    yield result(action, "done", null, name);
                }
                case RUN_AGENT -> {
                    if (!Boolean.TRUE.equals(jdbc.queryForObject("select is_active and owner_id is null from ai.case_agents where case_agent_id = :id", Map.of("id", action.agentId()), Boolean.class))) yield result(action, "skipped", "agent_off", name);
                    if (access.account(to).filter(a -> a.permissions().contains("agent:read")).isEmpty()) yield result(action, "skipped", "nobody", name);
                    // Several events in a row need one fresh result, not several.
                    if (agents.ranLately(to, action.agentId(), clock.instant().minus(Duration.ofHours(1)))) yield result(action, "skipped", "just_ran", name);
                    yield agents.runAndTell(to, action.agentId()) ? result(action, "done", null, name) : result(action, "failed", null, name);
                }
            };
        } catch (Problem | InvalidForm e) {
            log.warn("An action of workflow rule {} was not possible: {}", rule.id(), e.toString());
            return result(action, "skipped", "not_possible", null);
        } catch (RuntimeException e) {
            log.error("An action of workflow rule {} failed", rule.id(), e);
            return result(action, "failed", null, null);
        }
    }

    /** Always for the owner, never for anybody else. Their access, the officer of the case and the agent are checked again now. */
    private Map<String, Object> performOwn(Saved rule, Event event, Action action) {
        UUID me = rule.owner();
        if (access.account(me).filter(a -> a.permissions().contains(Needs.OWN_AGENT)).isEmpty() || !access.canReadCase(me, event.caseId())) return result(action, "skipped", "no_access", null);
        return switch (action.does()) {
            case NOTIFY_ME -> {
                boolean sent = !alreadySent(me, rule, event) && notifications.tellFromRule(me, event.caseId(), rule.id(), event.key(), rule.rule().when() == Rule.When.DUE_IN ? dueOn(event) : null);
                yield sent ? result(action, "done", null, null) : result(action, "skipped", "already_sent", null);
            }
            case ADD_TASK -> {
                if (access.isClosed(event.caseId())) yield result(action, "skipped", "closed", null);
                AssignmentService.Officer officer = assignment.current(event.caseId()).orElse(null);
                if (officer == null || !officer.userId().equals(me)) yield result(action, "skipped", "not_mine", null);
                if (officer.suggestion()) yield result(action, "waiting", "not_confirmed", null);
                // Everybody who can open the case sees the task, so the name of the rule is not recorded with it.
                tasks.createByRule(me, event.caseId(), null, Map.of("title", action.title(), "ownerId", me.toString(), "dueOn", stats.today().plusDays(action.dueDays()).toString(), "priority", "normal"));
                yield result(action, "done", null, null);
            }
            case RUN_AGENT -> {
                if (!agents.mayRun(me, action.agentId())) yield result(action, "skipped", "agent_off", null);
                if (agents.ranLately(me, action.agentId(), clock.instant().minus(Duration.ofHours(1)))) yield result(action, "skipped", "just_ran", null);
                yield agents.runAndTell(me, action.agentId()) ? result(action, "done", null, null) : result(action, "failed", null, null);
            }
            case NOTIFY_OFFICER, NOTIFY_SUPERVISOR -> throw new IllegalStateException("An own rule tells nobody else");
        };
    }

    /** The key of such an event ends with the date. */
    private static java.time.LocalDate dueOn(Event event) {
        return java.time.LocalDate.parse(event.key().substring(event.key().length() - 10));
    }

    /** Whether the app itself, or another rule, has told this person about the same event. A later reminder, such as after 3 days, is new. */
    private boolean alreadySent(UUID to, Saved rule, Event event) {
        MapSqlParameterSource values = new MapSqlParameterSource("to", to).addValue("case", event.caseId()).addValue("key", event.key()).addValue("at", event.at());
        String sent = "select exists (select 1 from iam.notifications where user_id = :to and case_id = :case and source_key is not null and ", byRule = "source_key like 'rule:%:' || :key" + (rule.owner() == null ? " and not exists (select 1 from ai.case_rules o where o.rule_id = notifications.rule_id and o.owner_id is not null)" : "");
        String byApp = switch (rule.rule().when()) {
            case OVERDUE -> {
                if (rule.rule().days() > 1) yield "false";
                // The app sends its own news first.
                deadlines.checkCase(event.caseId());
                yield "template_code in ('OVERDUE', 'ESCALATED') and task_id is null and due_on = cast(right(:key, 10) as date)";
            }
            case DUE_IN -> {
                deadlines.checkCase(event.caseId());
                values.addValue("today", stats.today());
                yield "template_code = 'DUE_SOON' and task_id is null and due_on = cast(right(:key, 10) as date) and (created_at at time zone 'Asia/Kolkata')::date = :today";
            }
            case DOCUMENT_APPROVED -> "template_code = 'DOCUMENT_APPROVED' and created_at between cast(:at as timestamptz) - interval '1 minute' and cast(:at as timestamptz) + interval '1 minute'";
            case CLOSURE_REQUESTED -> "template_code = 'CLOSURE_REQUESTED' and created_at between cast(:at as timestamptz) - interval '1 minute' and cast(:at as timestamptz) + interval '1 minute'";
            case CASE_REGISTERED, STAGE_CHANGED, EVIDENCE_ADDED -> "false";
        };
        return Boolean.TRUE.equals(jdbc.queryForObject(sent + "((" + byRule + ") or " + byApp + "))", values, Boolean.class));
    }

    /** Tasks that waited until the officer was confirmed. If the rule was switched off or changed since, they are not made. */
    private void finishWaiting() {
        for (Map<String, Object> w : jdbc.queryForList("select r.rule_run_id, r.rule_id, r.version, r.case_id, r.event_key, r.event_at, r.results::text results, c.case_no from ai.rule_runs r join casework.cases c using (case_id) where r.status = 'waiting' order by r.run_at", Map.of())) {
            UUID run = (UUID) w.get("rule_run_id"), caseId = (UUID) w.get("case_id");
            Saved rule = rules.any((UUID) w.get("rule_id"));
            boolean off = !rule.on() || rule.version() != (Integer) w.get("version");
            if (!off && !access.isClosed(caseId) && !assignment.hasStarted(caseId)) continue;
            // Only one of two runs at the same time goes on.
            if (jdbc.update("update ai.rule_runs set status = 'running' where rule_run_id = :run and status = 'waiting'", Map.of("run", run)) == 0) continue;
            Event event = new Event(caseId, (String) w.get("case_no"), (String) w.get("event_key"), (Timestamp) w.get("event_at"), null);
            List<Map<String, Object>> results = new ArrayList<>(json.readValue((String) w.get("results"), List.class));
            for (int i = 0; i < results.size(); i++) {
                if (!"waiting".equals(results.get(i).get("result"))) continue;
                if (off) results.set(i, Map.of("do", results.get(i).get("do"), "result", "skipped", "reason", "rule_off"));
                else results.set(i, perform(rule, event, rule.rule().then().get(i)));
            }
            finish(run, rule, caseId, results);
        }
    }

    // ---------- History ----------

    List<Map<String, Object>> history(UUID userId, UUID ruleId) {
        rules.rule(ruleId);
        return runs(userId, ruleId);
    }

    /** For the owner. A case they can no longer open is left out. */
    List<Map<String, Object>> ownHistory(UUID userId, UUID ruleId) {
        rules.own(userId, ruleId);
        return runs(userId, ruleId);
    }

    private List<Map<String, Object>> runs(UUID userId, UUID ruleId) {
        return jdbc.query(CaseAccess.WITH_VISIBLE_CASES + """
                select to_char(r.run_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "time", r.status, r.case_id::text case_id, c.case_no, r.results::text results
                from ai.rule_runs r join visible_cases using (case_id) join casework.cases c using (case_id) where r.rule_id = :rule order by r.run_at desc limit\s""" + LISTED, Map.of("userId", userId, "rule", ruleId), (r, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("time", r.getString("time"));
            m.put("status", r.getString("status"));
            m.put("caseId", r.getString("case_id"));
            m.put("caseNo", r.getString("case_no"));
            m.put("results", json.readValue(r.getString("results"), List.class));
            return m;
        });
    }
}
