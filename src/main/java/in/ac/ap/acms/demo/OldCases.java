package in.ac.ap.acms.demo;

import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.account.NewUsers;
import in.ac.ap.acms.registration.FieldReader;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.*;

/**
 * Makes the 100 oldest sample cases, ACB/2026/00001 to 00100, look like the work of a real office. Only DemoCommand uses this, and only in demo mode.
 * Everything is recorded as "System (demo setup)", never as a demo user, and there is no closure request, because nobody asked or approved.
 * The dates of a case can lie in the past. The case history and the audit log keep the real time of the change.
 * Its entries in the case history have types of their own, so no workflow rule starts because of them.
 */
public class OldCases {
    /** The last digit of these case numbers goes with one town and one stage. */
    private static final int TOWNS = 10, LAST = 100;
    /** For each last digit, how many of the newest cases stay open. The others are closed. */
    private static final int[] STAY_OPEN = {0, 4, 0, 5, 5, 0, 2, 7, 10, 2};
    /** The due date of these is so many days ago. */
    private static final Map<Integer, Integer> OVERDUE = Map.of(14, 2, 28, 5, 17, 8, 58, 11, 78, 15, 33, 20);
    /** For each last digit, the district of the ten cases: mostly the town of the unit, sometimes a neighbour. */
    private static final String[][] DISTRICTS = {
            towns("NELLORE", 5, "ONGOLE", 2, "GUNTUR", 2, "TIRUPATI", 1), towns("VIJAYAWADA", 5, "GUNTUR", 3, "ELURU", 1, "ONGOLE", 1), towns("VISAKHAPATNAM", 7, "SRIKAKULAM", 3),
            towns("VIJAYAWADA", 7, "MACHILIPATNAM", 2, "ELURU", 1), towns("GUNTUR", 7, "VIJAYAWADA", 2, "ONGOLE", 1), towns("TIRUPATI", 7, "NELLORE", 2, "KADAPA", 1),
            towns("KURNOOL", 7, "ANANTAPUR", 2, "KADAPA", 1), towns("RAJAMAHENDRAVARAM", 5, "VISAKHAPATNAM", 3, "ELURU", 2), towns("TIRUPATI", 5, "KADAPA", 4, "NELLORE", 1),
            towns("ANANTAPUR", 4, "KURNOOL", 3, "TIRUPATI", 3)};

    /** digits: the cases they get. Each unit is above the units of those cases. */
    private record Officer(String name, String login, String unit, String digits) {
    }

    private static final List<Officer> OFFICERS = List.of(new Officer("Sravani Meda", "sravani.meda", "Rajamahendravaram Range 007", "7"), new Officer("Naveen Kumar Dasari", "naveen.dasari", "Kadapa Unit 008", "8"),
            new Officer("Haritha Rani Bolla", "haritha.bolla", "Vijayawada Range 003", "3"), new Officer("Kiran Teja Palepu", "kiran.palepu", "Guntur Range 004", "4"),
            new Officer("Prakash Rao Yerra", "prakash.yerra", "Head Office 001", "169"));

    private final JdbcTemplate jdbc;
    private final NewUsers users;
    private final AuditLog audit;
    private final ObjectMapper json;
    private final Clock clock;

    OldCases(JdbcTemplate jdbc, NewUsers users, AuditLog audit, ObjectMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.users = users;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
    }

    private static String[] towns(Object... namesAndNumbers) {
        List<String> result = new ArrayList<>();
        for (int i = 0; i < namesAndNumbers.length; i += 2) result.addAll(Collections.nCopies((Integer) namesAndNumbers[i + 1], (String) namesAndNumbers[i]));
        return result.toArray(String[]::new);
    }

    static boolean isOld(String caseNo) {
        return caseNo.matches("ACB/2026/00(0\\d\\d|100)") && !caseNo.endsWith("/00000");
    }

    // ---------- Doing it ----------

    @Transactional
    public List<String> cleanUp() {
        if (!jdbc.queryForList("select 1 from casework.demo_cleanup where undone_at is null limit 1").isEmpty()) throw new DemoProblem("The clean-up was done already");
        UUID system = user(DemoUsers.SYSTEM);
        user(DemoUsers.DIRECTOR);
        List<Map<String, Object>> cases = jdbc.queryForList("""
                select c.case_id, c.case_no, c.status, c.closed_at, c.current_stage_id, c.department_id, t.code type, s.code stage, g.case_stage_id, g.started_at, g.due_at, g.owner_user_id, a.assignment_id, u.display_name officer,
                       exists (select 1 from casework.case_registrations r where r.case_id = c.case_id) has_district,
                       u.is_active or a.due_on is not null or exists (select 1 from workflow.closure_requests q where q.case_id = c.case_id) in_use
                from casework.cases c join ref.case_types t using (case_type_id) join ref.lifecycle_stages s on s.stage_id = c.current_stage_id
                left join workflow.case_stages g on g.case_id = c.case_id and g.status = 'in_progress'
                left join casework.case_assignments a on a.case_id = c.case_id and a.status = 'active' and a.effective_to is null left join iam.users u on u.user_id = a.user_id
                where c.case_no between 'ACB/2026/00001' and 'ACB/2026/00100' and c.case_attributes ->> 'synthetic' = 'true' order by c.case_no for update of c
                """).stream().filter(c -> isOld((String) c.get("case_no"))).toList();
        if (cases.isEmpty()) throw new DemoProblem("There are no old sample cases here");
        List<UUID> departments = jdbc.queryForList("select department_id from org.departments where is_active order by department_code", UUID.class);
        Map<String, UUID> officers = new HashMap<>();
        for (Officer o : OFFICERS) officers.put(o.login(), officer(o, system));

        int districts = 0, filledDepartments = 0, closed = 0, given = 0;
        List<String> done = new ArrayList<>();
        for (Map<String, Object> c : cases) {
            int number = Integer.parseInt(((String) c.get("case_no")).substring(9)), digit = number % TOWNS, tens = (number - 1) / TOWNS;
            UUID id = (UUID) c.get("case_id");
            Map<String, Object> added = new LinkedHashMap<>();
            if (!(Boolean) c.get("has_district")) {
                String district = DISTRICTS[digit][(tens * 3) % 10];
                jdbc.update("insert into casework.case_registrations(case_id, source, source_details, district) values (?, 'OPT_10', 'Demo setup: old sample case', ?)", id, district);
                added.put("district", district);
                districts++;
            }
            if (c.get("department_id") == null && !departments.isEmpty()) {
                UUID department = departments.get(number * number % 17 % departments.size());
                jdbc.update("update casework.cases set department_id = ? where case_id = ?", department, id);
                added.put("department", department.toString());
                filledDepartments++;
            }
            if (!added.isEmpty()) audit.record(system, "demo_fill", "case", id, id, null, added, DemoUsers.reason("Missing details of an old sample case"));

            if (Set.of("closed", "disposed", "judgement").contains(((String) c.get("status")).toLowerCase(Locale.ROOT))) continue;
            if (Boolean.TRUE.equals(c.get("in_use")) || c.get("case_stage_id") == null) {
                done.add(c.get("case_no") + ": left as it is, because somebody works on it");
                continue;
            }
            if (tens < STAY_OPEN[digit]) {
                Officer officer = OFFICERS.stream().filter(o -> o.digits().indexOf('0' + digit) >= 0).findFirst().orElseThrow();
                give(system, c, officers.get(officer.login()), officer.name(), due(number, c));
                given++;
            } else {
                close(system, c, number);
                closed++;
            }
        }
        done.add(districts + " cases got a district, " + filledDepartments + " a department");
        done.add(closed + " cases were closed, and " + given + " were given to " + OFFICERS.size() + " fictional officers who have no password");
        done.add("To put the cases back: demo undo-clean-up");
        return done;
    }

    private UUID officer(Officer o, UUID system) {
        Optional<UUID> there = DemoUsers.find(jdbc, o.login());
        if (there.isPresent()) {
            // From an earlier clean-up that was undone.
            jdbc.update("update iam.users set is_active = true, archived_at = null where user_id = ? and not is_active", there.get());
            return there.get();
        }
        List<UUID> unit = jdbc.queryForList("select unit_id from org.units where unit_name = ? and is_active", UUID.class, o.unit());
        if (unit.size() != 1) throw new DemoProblem("There is not exactly one unit called " + o.unit());
        // No password is set, so nobody can sign in with this name.
        return users.create(system, Map.of("name", o.name(), "username", o.login(), "rank", "INSPECTOR", "unitId", unit.getFirst(), "supervisorId", user(DemoUsers.DIRECTOR)), DemoUsers.reason("Fictional officer for old sample cases, without a password"));
    }

    private LocalDate due(int number, Map<String, Object> c) {
        LocalDate started = day(c.get("started_at"));
        if (!OVERDUE.containsKey(number)) return today().plusDays(5 + number * 17L % 71);
        LocalDate due = today().minusDays(OVERDUE.get(number));
        return due.isAfter(started) ? due : started.plusDays(1);
    }

    /** One due date for the officer and the stage, so that the page does not show two that contradict each other. */
    private void give(UUID system, Map<String, Object> c, UUID officer, String name, LocalDate due) {
        UUID id = (UUID) c.get("case_id"), assignment = UUID.randomUUID();
        String reason = DemoUsers.reason("Old sample case given to a fictional officer");
        jdbc.update("update casework.case_assignments set effective_to = now(), status = 'reassigned' where assignment_id = ?", c.get("assignment_id"));
        jdbc.update("""
                insert into casework.case_assignments(assignment_id, case_id, user_id, assignment_role, assigned_unit_id, assigned_by, reason, due_on, instructions)
                select ?, case_id, ?, 'investigating_officer', primary_unit_id, ?, ?, ?, 'Fictional sample case' from casework.cases where case_id = ?
                """, assignment, officer, system, reason, due, id);
        jdbc.update("update workflow.case_stages set due_at = ?, owner_user_id = ? where case_stage_id = ?", due.atStartOfDay(FieldReader.INDIA).toOffsetDateTime(), officer, c.get("case_stage_id"));
        touch(system, id);
        jdbc.update("insert into workflow.events(case_id, event_type, from_status, to_status, reason, details, actor_id) values (?, 'demo_assigned', ?, ?, ?, jsonb_build_object('date', ?::text), ?)", id, c.get("officer"), name, reason, due.toString(), system);
        audit.record(system, "demo_assign", "case", id, id, Map.of("officer", Objects.toString(c.get("officer"), "none"), "dueOn", Objects.toString(day(c.get("due_at")), "none")), Map.of("officer", name, "dueOn", due.toString()), reason);
        remember(c, "assigned", Map.of("assignment", assignment.toString()));
    }

    /** Judgement for a case in court. An enquiry can lead to a new case. For all others, no further action. */
    static String outcome(String type, String stage, int number) {
        if (Set.of("TRAP", "DA", "CRIMINAL_MISCONDUCT").contains(type)) return stage.equals("COURT_FILING") ? "judgement" : "no_action";
        return (number / TOWNS + number) % (type.equals("DISCREET_ENQUIRY") ? 4 : 2) == 0 ? "register_case" : "no_action";
    }

    private void close(UUID system, Map<String, Object> c, int number) {
        UUID id = (UUID) c.get("case_id");
        LocalDate started = day(c.get("started_at")), on = started.plusDays(3 + number * 7L % 25), yesterday = today().minusDays(1);
        if (on.isAfter(yesterday)) on = started.isBefore(yesterday) ? yesterday.minusDays(number % Math.min(4, yesterday.toEpochDay() - started.toEpochDay())) : yesterday;
        String outcome = outcome((String) c.get("type"), (String) c.get("stage"), number), reason = DemoUsers.reason("Old sample case closed, dated " + on);
        boolean judgement = outcome.equals("judgement");
        Timestamp at = Timestamp.from(on.atTime(11 + number % 6, 0).atZone(FieldReader.INDIA).toInstant());
        Timestamp begun = (Timestamp) c.get("started_at");
        if (at.before(begun)) at = Timestamp.from(begun.toInstant().plusSeconds(3600));
        jdbc.update("update workflow.case_stages set status = 'completed', completed_at = ?, outcome = ?, notes = ? where case_stage_id = ?", at, outcome, reason, c.get("case_stage_id"));
        Map<String, Object> after = new LinkedHashMap<>();
        if (judgement) {
            UUID stage = UUID.randomUUID();
            jdbc.update("insert into workflow.case_stages(case_stage_id, case_id, stage_id, status, started_at, completed_at, outcome, notes) select ?, ?, stage_id, 'completed', ?, ?, ?, ? from ref.lifecycle_stages where code = 'JUDGEMENT'", stage, id, at, at, outcome, reason);
            jdbc.update("update casework.cases set current_stage_id = (select stage_id from ref.lifecycle_stages where code = 'JUDGEMENT') where case_id = ?", id);
            after.put("judgement", stage.toString());
        }
        jdbc.update("update casework.cases set status = ?, closed_at = ? where case_id = ?", judgement ? "disposed" : "closed", at, id);
        touch(system, id);
        jdbc.update("insert into workflow.events(case_id, event_type, to_status, reason, details, actor_id) values (?, 'demo_closed', ?, ?, jsonb_build_object('date', ?::text), ?)", id, outcome, reason, on.toString(), system);
        audit.record(system, "demo_close", "case", id, id, Map.of("status", c.get("status")), Map.of("status", judgement ? "disposed" : "closed", "outcome", outcome, "closedOn", on.toString()), reason);
        remember(c, "closed", after);
    }

    private void remember(Map<String, Object> c, String kind, Map<String, Object> after) {
        Map<String, Object> before = new LinkedHashMap<>();
        for (String key : List.of("status", "current_stage_id", "case_stage_id", "due_at", "owner_user_id", "assignment_id")) before.put(key, c.get(key) instanceof Timestamp t ? t.toInstant().toString() : Objects.toString(c.get(key), null));
        jdbc.update("insert into casework.demo_cleanup(case_id, kind, before, after) values (?, ?, cast(? as jsonb), cast(? as jsonb))", c.get("case_id"), kind, json.writeValueAsString(before), json.writeValueAsString(after));
    }

    // ---------- Putting it back ----------

    /** The cases are open again as before, with the officer and the due date they had. Districts stay, because they were only missing. History and audit log keep every entry. */
    @Transactional
    public List<String> undo() {
        UUID system = user(DemoUsers.SYSTEM);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select d.cleanup_id, d.case_id, d.kind, d.before::text before, d.after::text after, c.case_no, c.status,
                       (select a.assignment_id::text from casework.case_assignments a where a.case_id = c.case_id and a.status = 'active' and a.effective_to is null) assignment,
                       exists (select 1 from workflow.events e where e.case_id = c.case_id and e.occurred_at > d.done_at and e.event_type not like 'demo%' and e.event_type <> 'escalated') used
                from casework.demo_cleanup d join casework.cases c using (case_id) where d.undone_at is null order by c.case_no for update of c
                """);
        if (rows.isEmpty()) throw new DemoProblem("There is no clean-up to undo");
        List<String> done = new ArrayList<>();
        int back = 0;
        for (Map<String, Object> r : rows) {
            Map<?, ?> before = json.readValue((String) r.get("before"), Map.class), after = json.readValue((String) r.get("after"), Map.class);
            boolean assigned = r.get("kind").equals("assigned");
            if ((Boolean) r.get("used") || (assigned ? !after.get("assignment").equals(r.get("assignment")) || !r.get("status").equals(before.get("status")) : !Set.of("closed", "disposed").contains((String) r.get("status")))) {
                done.add(r.get("case_no") + ": left as it is, because somebody worked on it after the clean-up");
                continue;
            }
            UUID id = (UUID) r.get("case_id"), stage = id(before, "case_stage_id");
            String reason = DemoUsers.reason("The clean-up of the old sample cases was undone");
            if (assigned) {
                jdbc.update("update casework.case_assignments set effective_to = now(), status = 'replaced' where assignment_id = ?", id(after, "assignment"));
                jdbc.update("update casework.case_assignments set effective_to = null, status = 'active' where assignment_id = ?", id(before, "assignment_id"));
                jdbc.update("update workflow.escalations set status = 'resolved', resolved_at = now(), resolution = 'No longer overdue' where case_id = ? and status = 'open' and source_key is not null", id);
            } else {
                jdbc.update("update workflow.case_stages set status = 'in_progress', completed_at = null, outcome = null, notes = null where case_stage_id = ?", stage);
                if (after.containsKey("judgement")) jdbc.update("update workflow.case_stages set status = 'pending', started_at = null, completed_at = null, outcome = null, notes = null where case_stage_id = ?", id(after, "judgement"));
                jdbc.update("update casework.cases set status = ?, closed_at = null, current_stage_id = ? where case_id = ?", before.get("status"), id(before, "current_stage_id"), id);
            }
            jdbc.update("update workflow.case_stages set due_at = cast(? as timestamptz), owner_user_id = ? where case_stage_id = ?", before.get("due_at"), id(before, "owner_user_id"), stage);
            touch(system, id);
            jdbc.update("insert into workflow.events(case_id, event_type, reason, actor_id) values (?, 'demo_undone', ?, ?)", id, reason, system);
            audit.record(system, "demo_undo", "case", id, id, Map.of("status", r.get("status")), Map.of("status", before.get("status")), reason);
            jdbc.update("update casework.demo_cleanup set undone_at = now() where cleanup_id = ?", r.get("cleanup_id"));
            back++;
        }
        for (Officer o : OFFICERS) {
            UUID officer = user(o.login());
            if (jdbc.update("update iam.users set is_active = false, archived_at = now() where user_id = ? and is_active and not exists (select 1 from casework.case_assignments a where a.user_id = iam.users.user_id and a.status = 'active' and a.effective_to is null)", officer) == 1)
                audit.record(system, "archive", "user", officer, null, Map.of("active", true, "archived", false), Map.of("active", false, "archived", true), DemoUsers.reason("The clean-up was undone"));
        }
        done.add(back + " cases are as they were before the clean-up. Their districts stay.");
        return done;
    }

    // ---------- Helpers ----------

    private void touch(UUID system, UUID caseId) {
        jdbc.update("update casework.cases set updated_at = clock_timestamp(), updated_by = ? where case_id = ?", system, caseId);
    }

    private static UUID id(Map<?, ?> map, String key) {
        return map.get(key) == null ? null : UUID.fromString((String) map.get(key));
    }

    private UUID user(String login) {
        return DemoUsers.find(jdbc, login).orElseThrow(() -> new DemoProblem("There is no user " + login + ". First create the demo users"));
    }

    private static LocalDate day(Object at) {
        return at == null ? null : ((Timestamp) at).toInstant().atZone(FieldReader.INDIA).toLocalDate();
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(FieldReader.INDIA));
    }
}
