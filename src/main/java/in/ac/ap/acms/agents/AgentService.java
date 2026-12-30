package in.ac.ap.acms.agents;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.agents.Job.Check;
import in.ac.ap.acms.registration.FieldReader;
import in.ac.ap.acms.registration.InvalidForm;
import in.ac.ap.acms.stats.StatsService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

/** The setup of the agents, and who has switched them on. The administrator sees whether runs worked, and never what they found. */
@Service
public class AgentService {
    static final int MAX_DESCRIPTION = 500;
    private final NamedParameterJdbcTemplate jdbc;
    private final AuditLog audit;
    private final ObjectMapper json;
    private final Clock clock;
    private final JobReader reader;
    private final StatsService stats;

    AgentService(NamedParameterJdbcTemplate jdbc, AuditLog audit, ObjectMapper json, Clock clock, JobReader reader, StatsService stats) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
        this.reader = reader;
        this.stats = stats;
    }

    record Agent(UUID id, String code, String name, String description, Job job, Timing timing, boolean active) {
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> parse(String text) {
        return json.readValue(text, Map.class);
    }

    private List<Agent> agents(String where, Map<String, Object> values) {
        return jdbc.query("select * from ai.case_agents " + where + " order by code is null, array_position(array['overdue', 'no_evidence', 'quiet'], code), created_at", values, (r, i) -> new Agent(r.getObject("case_agent_id", UUID.class), r.getString("code"), r.getString("name"),
                r.getString("description"), Job.saved(parse(r.getString("job"))), Timing.saved(parse(r.getString("timing"))), r.getBoolean("is_active")));
    }

    Agent agent(UUID id) {
        return agents("where case_agent_id = :id", Map.of("id", id)).stream().findFirst().orElseThrow(() -> new Problem(HttpStatus.NOT_FOUND, "agent_not_found", "Agent not found"));
    }

    /** For running: an agent that the administrator has switched off does not run for anybody. */
    Agent active(UUID id) {
        Agent agent = agent(id);
        if (!agent.active()) throw new Problem(HttpStatus.CONFLICT, "agent_off", "This agent is switched off");
        return agent;
    }

    private Map<String, Object> shown(Agent a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.id().toString());
        m.put("code", a.code());
        m.put("name", a.name());
        m.put("description", a.description());
        m.put("job", a.job().toMap());
        m.put("timing", a.timing().toMap());
        m.put("active", a.active());
        m.put("names", names(a.job()));
        return m;
    }

    /** The names of the unit, the district and the officer in the filters. */
    Map<String, Object> names(Job job) {
        return names(job.unitId(), job.officerId(), job.district(), job.caseType());
    }

    Map<String, Object> names(UUID unit, UUID officer, String district, String type) {
        MapSqlParameterSource values = new MapSqlParameterSource().addValue("unit", unit, Types.OTHER).addValue("officer", officer, Types.OTHER).addValue("district", district, Types.VARCHAR).addValue("type", type, Types.VARCHAR);
        return jdbc.queryForMap("""
                select (select unit_name from org.units where unit_id = :unit) "unitId", (select display_name from iam.users where user_id = :officer) "officerId", (select name from ref.case_types where code = :type) "caseType",
                       (select label from ref.lookup_values where lookup_type = 'district' and code = :district) district
                """, values);
    }

    /** For the lists of a workflow rule. */
    List<Map<String, Object>> agentNames() {
        return agents("", Map.of()).stream().map(a -> Map.<String, Object>of("code", a.id().toString(), "name", a.name(), "active", a.active())).toList();
    }

    // ---------- For the people who run agents ----------

    List<Map<String, Object>> list(UUID userId) {
        return agents("where is_active", Map.of()).stream().map(a -> {
            Map<String, Object> m = shown(a);
            m.remove("description");
            List<Map<String, Object>> mine = jdbc.queryForList("select is_on, to_char(next_run_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') next from ai.agent_users where case_agent_id = :id and user_id = :user", Map.of("id", a.id(), "user", userId));
            boolean on = !mine.isEmpty() && (Boolean) mine.getFirst().get("is_on");
            m.put("on", on);
            m.put("next", on ? mine.getFirst().get("next") : null);
            return m;
        }).toList();
    }

    /** Only the scheduled runs. Running an agent by hand needs no switch. */
    @Transactional
    public void setOn(UUID userId, UUID id, boolean on) {
        Agent agent = active(id);
        Instant next = agent.timing().next(clock.instant());
        if (on && next == null) throw new Problem(HttpStatus.CONFLICT, "agent_no_schedule", "This agent runs only by hand");
        jdbc.update("insert into ai.agent_users values (:id, :user, :on, :next) on conflict (case_agent_id, user_id) do update set is_on = excluded.is_on, next_run_at = excluded.next_run_at",
                new MapSqlParameterSource("id", id).addValue("user", userId).addValue("on", on).addValue("next", on ? Timestamp.from(next) : null, Types.TIMESTAMP));
        audit.record(userId, on ? "agent_on" : "agent_off", "agent_run", id, null, null, Map.of("agent", agent.name()), "Scheduled runs for this person");
    }

    // ---------- For the administrator ----------

    /** Every agent, how many people have it on, and whether the last runs worked. Nothing about what was found. */
    List<Map<String, Object>> setup() {
        return agents("", Map.of()).stream().map(a -> {
            Map<String, Object> m = shown(a), id = Map.of("id", a.id());
            m.put("people", jdbc.queryForObject("select count(*) from ai.agent_users where case_agent_id = :id and is_on", id, Integer.class));
            m.put("runs", jdbc.queryForList("""
                    select to_char(r.started_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "time", u.display_name person, r.scheduled, r.status
                    from ai.agent_runs r join iam.users u using (user_id) where r.case_agent_id = :id order by r.started_at desc limit 3
                    """, id));
            return m;
        }).toList();
    }

    /** The lists of the form. They hold every unit, district and officer, and say nothing about cases. */
    Map<String, List<Map<String, Object>>> lists() {
        return Map.of("caseTypes", jdbc.queryForList("select code, name from ref.case_types where is_active order by name", Map.of()),
                "stages", jdbc.queryForList("select code, name from ref.lifecycle_stages where is_active order by sequence_no", Map.of()),
                "districts", jdbc.queryForList("select code, label name from ref.lookup_values where lookup_type = 'district' order by label", Map.of()),
                "units", jdbc.queryForList("select unit_id::text code, unit_name name from org.units order by unit_name", Map.of()),
                "officers", jdbc.queryForList("select o.user_id::text code, o.display_name name from " + CaseAccess.REGISTERING_OFFICERS + " o order by o.display_name", Map.of()));
    }

    Map<String, Object> options() {
        Map<String, Object> result = new LinkedHashMap<>(lists());
        result.put("documentTypes", Job.DOCUMENTS);
        result.put("checks", Arrays.stream(Check.values()).map(Check::code).toList());
        result.put("quietDays", stats.limits().get("quiet_days"));
        return result;
    }

    JobReader.Reading read(UUID actor, Object text) {
        String description = Objects.toString(text, "").replace("\u0000", "").strip();
        if (description.isEmpty() || description.length() > MAX_DESCRIPTION) throw new Problem(HttpStatus.BAD_REQUEST, "agent_description", "Describe the job in up to 500 characters");
        JobReader.Reading reading = reader.read(description, lists(), stats.today());
        Map<String, Object> after = new LinkedHashMap<>(Map.of("description", description, "outcome", reading.outcome()));
        if (reading.job() != null) after.put("job", reading.job());
        audit.record(actor, "agent_described", "agent", null, null, null, after, "Description turned into a form");
        return reading;
    }

    /** id: null for a new agent. A new agent starts switched on, because the administrator has just checked it. */
    @Transactional
    public UUID save(UUID actor, UUID id, Map<String, Object> body) {
        FieldReader form = new FieldReader(clock);
        String name = form.text("name", body.get("name"), true, 100), description = form.text("description", body.get("description"), false, MAX_DESCRIPTION);
        Job job = job(form, map(body.get("job")));
        Timing timing = timing(form, map(body.get("timing")));
        Map<String, String> errors = form.errors;
        if (!Boolean.TRUE.equals(body.get("confirmed"))) errors.put("confirmed", "agent_confirm");
        if (!errors.isEmpty()) throw InvalidForm.wrong(errors);

        Agent before = id == null ? null : agent(id);
        MapSqlParameterSource values = new MapSqlParameterSource("id", id == null ? UUID.randomUUID() : id).addValue("name", name).addValue("description", description, Types.VARCHAR).addValue("job", json.writeValueAsString(job.toMap())).addValue("timing", json.writeValueAsString(timing.toMap())).addValue("actor", actor);
        if (id == null) jdbc.update("insert into ai.case_agents(case_agent_id, name, description, job, timing, is_active, created_by) values (:id, :name, :description, cast(:job as jsonb), cast(:timing as jsonb), true, :actor)", values);
        else {
            jdbc.update("update ai.case_agents set name = :name, description = coalesce(:description, description), job = cast(:job as jsonb), timing = cast(:timing as jsonb), updated_at = now() where case_agent_id = :id", values);
            if (!before.timing().equals(timing)) planAgain(id, timing);
        }
        UUID saved = (UUID) values.getValue("id");
        audit.record(actor, id == null ? "create" : "update", "agent", saved, null, before == null ? null : audited(before.name(), before.job(), before.timing()), audited(name, job, timing), id == null ? "AI agent created" : "AI agent changed");
        return saved;
    }

    private static Map<String, Object> audited(String name, Job job, Timing timing) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("job", job.toMap());
        m.put("timing", timing.toMap());
        return m;
    }

    @Transactional
    public void setActive(UUID actor, UUID id, boolean active) {
        Agent agent = agent(id);
        if (agent.active() == active) return;
        jdbc.update("update ai.case_agents set is_active = :active, updated_at = now() where case_agent_id = :id", Map.of("active", active, "id", id));
        // After a pause the next run is the next one on the schedule, not one for the time it was off.
        if (active) planAgain(id, agent.timing());
        audit.record(actor, "update", "agent", id, null, Map.of("name", agent.name(), "active", agent.active()), Map.of("name", agent.name(), "active", active), active ? "AI agent switched on" : "AI agent switched off");
    }

    private void planAgain(UUID id, Timing timing) {
        Instant next = timing.next(clock.instant());
        jdbc.update("update ai.agent_users set next_run_at = :next, is_on = is_on and :scheduled where case_agent_id = :id and is_on", new MapSqlParameterSource("id", id).addValue("scheduled", next != null).addValue("next", next == null ? null : Timestamp.from(next), Types.TIMESTAMP));
    }

    // ---------- The form: only what is on the lists ----------

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object value) {
        return value instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    private Job job(FieldReader form, Map<String, Object> m) {
        Map<String, String> errors = form.errors;
        Check check = Check.of(m.get("check")).orElse(null);
        if (check == null) errors.put("check", "required");
        Map<String, List<Map<String, Object>>> lists = lists();
        String type = listed(form, m, "caseType", lists.get("caseTypes")), stage = listed(form, m, "stage", lists.get("stages")), district = listed(form, m, "district", lists.get("districts"));
        String unit = listed(form, m, "unitId", lists.get("units")), officer = listed(form, m, "officerId", lists.get("officers"));
        String document = form.text("documentType", m.get("documentType"), check == Check.MISSING_DOCUMENT, 40);
        if (document != null && !Job.DOCUMENTS.contains(document)) errors.put("documentType", "unknown_choice");
        Integer days = whole(form, "days", m.get("days"), 1, 3650);
        String period = form.text("period", m.get("period"), false, 20);
        if (period != null && !period.matches("all|this_month|last_month|last_(?:3|6|12)_months|this_year|last_year|y20\\d\\d|m20\\d\\d-(?:0[1-9]|1[0-2])")) errors.put("period", "unknown_choice");
        if (!errors.isEmpty() || check == null) return null;
        // What does not belong to the check is not kept.
        return new Job(check, type, stage, unit == null ? null : UUID.fromString(unit), district, officer == null ? null : UUID.fromString(officer), check.hasDays() ? days : null, check == Check.MISSING_DOCUMENT ? document : null, check.hasDays() ? null : period);
    }

    static String listed(FieldReader form, Map<String, Object> m, String key, List<Map<String, Object>> list) {
        String code = form.text(key, m.get(key), false, 100);
        if (code != null && list.stream().noneMatch(x -> code.equals(x.get("code")))) form.errors.put(key, "unknown_choice");
        return code;
    }

    static Integer whole(FieldReader form, String key, Object value, int least, int most) {
        String text = form.text(key, value, false, 10);
        if (text == null) return null;
        if (!text.matches("\\d{1,5}") || Integer.parseInt(text) < least || Integer.parseInt(text) > most) {
            form.errors.put(key, "agent_number");
            return null;
        }
        return Integer.valueOf(text);
    }

    private static Timing timing(FieldReader form, Map<String, Object> m) {
        String every = form.text("every", m.get("every"), true, 20);
        if (every == null) return null;
        if (!Timing.CHOICES.contains(every)) form.errors.put("every", "unknown_choice");
        if (every.equals(Timing.MANUAL)) return new Timing(every, null, null);
        Integer hour = whole(form, "hour", m.get("hour"), 0, 23), day = every.equals("daily") ? null : whole(form, "day", m.get("day"), 1, every.equals("weekly") ? 7 : 28);
        if (hour == null) form.errors.putIfAbsent("hour", "required");
        if (day == null && !every.equals("daily")) form.errors.putIfAbsent("day", "required");
        return new Timing(every, day, hour);
    }
}
