package in.ac.ap.acms.agents;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.access.Needs;
import in.ac.ap.acms.agents.AgentService.Agent;
import in.ac.ap.acms.agents.Job.Check;
import in.ac.ap.acms.stats.Figure;
import in.ac.ap.acms.stats.StatsService;
import in.ac.ap.acms.workflow.NotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Runs an agent for one person: finds the cases with the access of that person, and keeps which ones. It only reads cases.
 * Whenever a run is opened, cases the person can no longer open are left out, also from the count and the note.
 */
@Service
public class AgentRunner {
    private static final Logger log = LoggerFactory.getLogger(AgentRunner.class);
    private static final int LISTED = 500, HISTORY = 50;
    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final AgentService agents;
    private final StatsService stats;
    private final NoteWriter notes;
    private final NotificationService notifications;
    private final CaseAccess access;
    private final AuditLog audit;
    private final ObjectMapper json;
    private final Clock clock;

    AgentRunner(NamedParameterJdbcTemplate jdbc, TransactionTemplate transaction, AgentService agents, StatsService stats, NoteWriter notes, NotificationService notifications, CaseAccess access, AuditLog audit, ObjectMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.agents = agents;
        this.stats = stats;
        this.notes = notes;
        this.notifications = notifications;
        this.access = access;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
    }

    // ---------- Finding the cases ----------

    private record Found(UUID caseId, Integer days) {
    }

    /** The days shown with each case, and the condition. Both use the columns of StatsService.FACTS. */
    private record Query(String days, String where) {
    }

    private static final String ENOUGH = " and (cast(:days as int) is null or %s >= :days)";

    private static Query query(Check check) {
        String since = ":today - registered";
        return switch (check) {
            case OVERDUE -> new Query(":today - due", "overdue" + ENOUGH.formatted(":today - due"));
            case NO_EVIDENCE -> new Query(since, "not exists (select 1 from docs.evidence_items i where i.case_id = counted.case_id and i.set_aside_at is null and i.custody_status <> 'withdrawn')" + ENOUGH.formatted(since));
            // Without a number of days, the same limit as in AI analytics.
            case QUIET -> new Query(":today - touched", ":today - touched >= coalesce(cast(:days as int), (select value + 1 from workflow.pattern_limits where code = 'quiet_days'))");
            case OPEN_TASKS -> {
                String task = "from workflow.tasks k where k.case_id = counted.case_id and k.set_aside_at is null and k.status <> 'completed'", late = ":today - (k.due_at at time zone 'Asia/Kolkata')::date";
                yield new Query("(select nullif(greatest(max(" + late + "), 0), 0) " + task + ")", "exists (select 1 " + task + ENOUGH.formatted(late) + ")");
            }
            case MISSING_DOCUMENT -> new Query(":today - stage_since", "not exists (select 1 from docs.documents d where d.case_id = counted.case_id and d.status = 'active' and (:document = 'any' or d.document_type = :document))" + ENOUGH.formatted(":today - stage_since"));
            case PENDING -> new Query(since, "true" + ENOUGH.formatted(since));
            default -> throw new IllegalArgumentException("A measure of AI analytics");
        };
    }

    private List<Found> find(UUID userId, Job job) {
        Figure figure = job.figure();
        if (!job.check().hasDays()) return stats.caseIds(userId, figure).stream().map(id -> new Found(id, null)).toList();
        Query q = query(job.check());
        return jdbc.query(StatsService.FACTS + "select case_id, " + q.days() + " days from (select f.*, null::date on_day from facts f where f.pending) counted " + StatsService.FILTERS + " and " + q.where() + " order by days desc nulls last, case_no",
                stats.values(userId, figure).addValue("days", job.days(), Types.INTEGER).addValue("document", job.documentType(), Types.VARCHAR), (r, i) -> new Found(r.getObject(1, UUID.class), r.getObject(2, Integer.class)));
    }

    // ---------- Running ----------

    UUID run(UUID userId, UUID agentId, boolean scheduled) {
        Agent agent = agents.active(userId, agentId);
        UUID run = UUID.randomUUID();
        jdbc.update("insert into ai.agent_runs(run_id, case_agent_id, user_id, name, job, scheduled, started_at) values (:run, :agent, :user, :name, cast(:job as jsonb), :scheduled, :now)",
                Map.of("run", run, "agent", agentId, "user", userId, "name", agent.name(), "job", json.writeValueAsString(agent.job().toMap()), "scheduled", scheduled, "now", now()));
        String status = "done";
        try {
            transaction.executeWithoutResult(t -> {
                List<Found> found = find(userId, agent.job());
                BigDecimal average = agent.job().check() == Check.STAGE_DAYS ? stats.count(userId, agent.job().figure()).days() : null;
                MapSqlParameterSource[] rows = new MapSqlParameterSource[found.size()];
                for (int i = 0; i < rows.length; i++) rows[i] = new MapSqlParameterSource("run", run).addValue("case", found.get(i).caseId()).addValue("place", i).addValue("days", found.get(i).days(), Types.INTEGER);
                if (rows.length > 0) jdbc.batchUpdate("insert into ai.agent_run_cases(run_id, case_id, place, days) values (:run, :case, :place, :days)", rows);
                jdbc.update("update ai.agent_runs set status = 'done', finished_at = :now, average_days = :average where run_id = :run", new MapSqlParameterSource("run", run).addValue("now", now()).addValue("average", average, Types.NUMERIC));
            });
        } catch (RuntimeException e) {
            log.error("Agent run {} failed", run, e);
            status = "failed";
            jdbc.update("update ai.agent_runs set status = 'failed', finished_at = :now where run_id = :run", Map.of("run", run, "now", now()));
        }
        // How many cases were found is not written to the audit log, because other people read it.
        Map<String, Object> after = new HashMap<>(AgentService.audited(agent));
        after.putAll(Map.of("scheduled", scheduled, "status", status));
        audit.record(userId, "agent_run", "agent_run", run, null, null, after, "AI agent run");
        return run;
    }

    private Timestamp now() {
        return Timestamp.from(clock.instant());
    }

    /** Every scheduled run whose time has come. If several were missed because the app was off, there is one run and not several. */
    public void runDue() {
        jdbc.update("update ai.agent_runs set status = 'failed', finished_at = :now where status = 'running' and started_at < :old", Map.of("now", now(), "old", Timestamp.from(clock.instant().minus(Duration.ofMinutes(10)))));
        List<Map<String, Object>> due = jdbc.queryForList("select u.case_agent_id, u.user_id, u.next_run_at, a.owner_id is not null own from ai.agent_users u join ai.case_agents a using (case_agent_id) where u.is_on and a.is_active and a.deleted_at is null and (a.owner_id is null or a.owner_id = u.user_id) and u.next_run_at <= :now order by u.next_run_at, u.user_id", Map.of("now", now()));
        for (Map<String, Object> d : due) {
            UUID agentId = (UUID) d.get("case_agent_id"), userId = (UUID) d.get("user_id");
            try {
                Instant next = agents.active(userId, agentId).timing().next(clock.instant());
                // Whoever moves the time on does the run, so it cannot happen twice.
                int mine = jdbc.update("update ai.agent_users set next_run_at = :next where case_agent_id = :agent and user_id = :user and next_run_at = :due",
                        new MapSqlParameterSource("agent", agentId).addValue("user", userId).addValue("due", d.get("next_run_at")).addValue("next", next == null ? null : Timestamp.from(next), Types.TIMESTAMP));
                // A disabled user has no account, so nothing runs for them. The time still moves on, so nothing is made up later.
                String needed = (Boolean) d.get("own") ? Needs.OWN_AGENT : "agent:read";
                if (mine == 0 || access.account(userId).filter(a -> a.permissions().contains(needed)).isEmpty()) continue;
                runAndTell(userId, agentId);
            } catch (RuntimeException e) {
                log.error("A scheduled run of agent {} failed", agentId, e);
            }
        }
    }

    /** Whether this person can run the agent now: their own one or one for everyone, not switched off and not deleted. */
    boolean mayRun(UUID userId, UUID agentId) {
        try {
            agents.active(userId, agentId);
            return access.account(userId).filter(a -> a.permissions().contains("agent:read")).isPresent();
        } catch (in.ac.ap.acms.Problem e) {
            return false;
        }
    }

    /** Without the person: the note is written, and the bell tells them. Returns whether it worked. */
    boolean runAndTell(UUID userId, UUID agentId) {
        UUID run = run(userId, agentId, true);
        boolean worked = "done".equals(run(userId, run).get("status"));
        if (worked) writeNote(userId, run);
        notifications.tellAgentRun(userId, run, worked);
        return worked;
    }

    boolean ranLately(UUID userId, UUID agentId, Instant since) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from ai.agent_runs where user_id = :user and case_agent_id = :agent and scheduled and status <> 'failed' and started_at > :since)", Map.of("user", userId, "agent", agentId, "since", Timestamp.from(since)), Boolean.class));
    }

    // ---------- Reading a run ----------

    private static final String VISIBLE = CaseAccess.WITH_VISIBLE_CASES + ", seen as (select rc.* from ai.agent_run_cases rc join ai.agent_runs r using (run_id) join visible_cases using (case_id) where r.user_id = :userId) ";

    List<Map<String, Object>> history(UUID userId) {
        return jdbc.queryForList(VISIBLE + """
                select r.run_id::text id, r.name, to_char(r.started_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "time", r.scheduled, r.status, (select count(*)::int from seen s where s.run_id = r.run_id) count
                from ai.agent_runs r where r.user_id = :userId order by r.started_at desc limit\s""" + HISTORY, Map.of("userId", userId));
    }

    /** One run of this person, with the access of this moment. Nothing says that a case was left out. */
    Map<String, Object> run(UUID userId, UUID runId) {
        MapSqlParameterSource values = new MapSqlParameterSource("userId", userId).addValue("run", runId).addValue("today", stats.today());
        Map<String, Object> saved = jdbc.queryForList("""
                select name, job::text job, to_char(started_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "time", scheduled, status, average_days, note,
                       (select count(*) from ai.agent_run_cases c where c.run_id = r.run_id) saved from ai.agent_runs r where run_id = :run and user_id = :userId""", values).stream().findFirst()
                .orElseThrow(() -> new Problem(HttpStatus.NOT_FOUND, "agent_run_not_found", "Run not found"));
        Job job = Job.saved(agents.parse((String) saved.get("job")));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", runId.toString());
        for (String key : List.of("name", "time", "scheduled", "status")) result.put(key, saved.get(key));
        result.put("job", job.toMap());
        result.put("names", agents.names(job));
        result.putAll(jdbc.queryForMap(VISIBLE + "select count(*)::int count, max(days) most from seen where run_id = :run", values));
        int count = (Integer) result.get("count");
        boolean everything = count == ((Number) saved.get("saved")).intValue();
        List<Map<String, Object>> places = jdbc.queryForList(VISIBLE + "select u.unit_name place, count(*)::int n from seen join casework.cases c using (case_id) join org.units u on u.unit_id = c.primary_unit_id where run_id = :run group by u.unit_name order by n desc, u.unit_name limit 2", values);
        // Worth saying only if one unit has more than the others, and at least a quarter of all.
        boolean clear = places.size() == 2 && !places.get(0).get("n").equals(places.get(1).get("n")) && (Integer) places.get(0).get("n") * 4 >= count;
        result.put("place", clear ? places.getFirst().get("place") : null);
        result.put("placeCount", clear ? places.getFirst().get("n") : 0);
        // Both were made from all the cases. If one of them is hidden now, only what is counted again just now is shown.
        result.put("average", everything ? saved.get("average_days") : null);
        result.put("note", everything && count > 0 ? saved.get("note") : null);
        result.put("rows", jdbc.queryForList(StatsService.FACTS + """
                select f.case_id::text "caseId", f.case_no id, t.name category, coalesce(u.unit_name, 'Unassigned') unit, coalesce(o.display_name, 'Unassigned') officer, o.is_active is false and f.pending "officerInactive", s.name stage,
                       case when f.pending then 'Active' else 'Disposed' end status, rc.days
                from ai.agent_run_cases rc join facts f using (case_id) join ref.case_types t on t.code = f.case_type left join ref.lifecycle_stages s on s.code = f.stage left join org.units u on u.unit_id = f.unit_id left join iam.users o on o.user_id = f.officer_id
                where rc.run_id = :run order by rc.place limit\s""" + LISTED, values));
        return result;
    }

    /** The AI puts the numbers into words. If it is off, or its text does not match the numbers, the page shows its own sentence. */
    void writeNote(UUID userId, UUID runId) {
        Map<String, Object> run = run(userId, runId);
        Job job = Job.saved(jobOf(run));
        if (!"done".equals(run.get("status")) || run.get("note") != null || (Integer) run.get("count") == 0 || job.check() == Check.STAGE_DAYS) return;
        int saved = Objects.requireNonNull(jdbc.queryForObject("select count(*)::int from ai.agent_run_cases where run_id = :run", Map.of("run", runId), Integer.class));
        if (saved != (Integer) run.get("count")) return;
        String what = switch (job.check()) {
            case OVERDUE -> "overdue cases";
            case NO_EVIDENCE -> "cases with no evidence";
            case QUIET -> "cases with no recent activity";
            case OPEN_TASKS -> "cases with open tasks";
            case MISSING_DOCUMENT -> job.documentType().equals("any") ? "cases with no document" : "cases with no " + job.documentType().replace('_', ' ');
            case PENDING -> "pending cases";
            case REGISTERED -> "registered cases";
            case DISPOSED -> "disposed cases";
            case ESCALATED -> "cases sent to a supervisor";
            case REASSIGNED -> "cases with a changed officer";
            default -> "cases that reached judgement";
        }, days = switch (job.check()) {
            case OVERDUE, OPEN_TASKS -> "overdue";
            case QUIET -> "without activity";
            case MISSING_DOCUMENT -> "in this stage";
            default -> "since registration";
        };
        notes.write(new NoteWriter.Facts(what, days, saved, (Integer) run.get("most"), (String) run.get("place"), (Integer) run.get("placeCount")))
                .ifPresent(text -> jdbc.update("update ai.agent_runs set note = :note where run_id = :run and user_id = :user", Map.of("note", text, "run", runId, "user", userId)));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> jobOf(Map<String, Object> run) {
        return (Map<String, Object>) run.get("job");
    }
}
