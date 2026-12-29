package in.ac.ap.acms.demo;

import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.account.NewUsers;
import in.ac.ap.acms.login.Passwords;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/** The four fictional people of the demo. Everything here is recorded as SYSTEM_NAME, never as one of them. */
public class DemoUsers {
    public static final String SYSTEM = "system.demo-setup", SYSTEM_NAME = "System (demo setup)", APPROVED = "Approved by: project owner";
    public static final String DIRECTOR = "vikram.varma", SENIOR = "lakshmi.devi", INSPECTOR = "arjun.naidu", ADMINISTRATOR = "meera.joshi";
    static final List<String> LOGINS = List.of(DIRECTOR, SENIOR, INSPECTOR, ADMINISTRATOR);
    public static final String RANGE = "Demo Range A";
    private static final String HEAD_OFFICE = "Head Office 001";

    private final JdbcTemplate jdbc;
    private final NewUsers users;
    private final Passwords passwords;
    private final AuditLog audit;

    DemoUsers(JdbcTemplate jdbc, NewUsers users, Passwords passwords, AuditLog audit) {
        this.jdbc = jdbc;
        this.users = users;
        this.passwords = passwords;
        this.audit = audit;
    }

    public static Optional<UUID> find(JdbcTemplate jdbc, String login) {
        return jdbc.queryForList("select user_id from iam.users where login_name = ?", UUID.class, login).stream().findFirst();
    }

    /** The highest rank first, because each one needs the supervisor above. A user who exists already is left alone. */
    @Transactional
    public List<String> create() {
        if (find(jdbc, SYSTEM).isEmpty()) {
            // It can never sign in: it is archived and has no password.
            jdbc.update("insert into iam.users(login_name, display_name, is_active, archived_at) values (?, ?, false, now())", SYSTEM, SYSTEM_NAME);
            audit.record(system(), "create", "user", system(), null, null, Map.of("name", SYSTEM_NAME), reason("Name for the audit entries of the demo setup"));
        }
        List<String> done = new ArrayList<>();
        done.add(create("Vikram Chandra Varma", DIRECTOR, "DG", HEAD_OFFICE, null));
        done.add(create("Lakshmi Prasanna Devi", SENIOR, "DSP", RANGE, DIRECTOR));
        done.add(create("Arjun Kiran Naidu", INSPECTOR, "INSPECTOR", RANGE, SENIOR));
        done.add(create("Meera Joshi", ADMINISTRATOR, "ADMINISTRATOR", HEAD_OFFICE, null));
        return done;
    }

    private String create(String name, String login, String rank, String unit, String supervisor) {
        if (find(jdbc, login).isPresent()) return login + ": exists already, left as it is";
        List<UUID> units = jdbc.queryForList("select unit_id from org.units where unit_name = ? and is_active", UUID.class, unit);
        if (units.size() != 1) throw new DemoProblem("There is not exactly one unit called " + unit);
        Map<String, Object> data = new HashMap<>(Map.of("name", name, "username", login, "rank", rank, "unitId", units.getFirst()));
        if (supervisor != null) data.put("supervisorId", need(supervisor));
        users.create(system(), data, reason("Demo user added"));
        return login + ": created (" + name + ", " + rank + ", " + unit + ")";
    }

    /** One password for all four. For fictional data only: whoever knows it can sign in as any of them. */
    @Transactional
    public void setPassword(String password) {
        for (String login : LOGINS) passwords.problem(password, login).ifPresent(problem -> {
            throw new DemoProblem(problem);
        });
        for (String login : LOGINS) {
            UUID id = need(login);
            passwords.set(id, password, false);
            audit.record(system(), "set_password", "user", id, null, null, null, reason("Password of a demo user set with the local command"));
        }
    }

    public int minLength() {
        return passwords.minLength();
    }

    /** Everybody who was there before the demo users. Somebody added later stays, so the command can run again. Nothing is deleted. */
    @Transactional
    public int archiveOthers() {
        for (String login : LOGINS) need(login);
        if (jdbc.queryForList("""
                select 1 from iam.users u join iam.user_roles ur using (user_id) join iam.roles r using (role_id)
                where u.login_name = ? and u.is_active and r.code = 'ADMINISTRATOR' and exists (select 1 from iam.auth_events e where e.user_id = u.user_id and e.event_type = 'login' and e.success)
                """, ADMINISTRATOR).isEmpty())
            throw new DemoProblem("Meera Joshi has not signed in with a password yet. Sign in as meera.joshi once, so that an administrator who works remains");
        List<Map<String, Object>> others = jdbc.queryForList("""
                select user_id, is_active from iam.users where archived_at is null and login_name <> all(string_to_array(?, ','))
                and created_at < (select min(created_at) from iam.users where login_name = any(string_to_array(?, ','))) for update
                """, String.join(",", LOGINS), String.join(",", LOGINS));
        for (Map<String, Object> user : others) {
            UUID id = (UUID) user.get("user_id");
            jdbc.update("update iam.users set is_active = false, archived_at = now() where user_id = ?", id);
            passwords.endSessions(id);
            audit.record(system(), "archive", "user", id, null, Map.of("active", user.get("is_active"), "archived", false), Map.of("active", false, "archived", true), reason("Not used in the demo"));
        }
        return others.size();
    }

    private UUID system() {
        return find(jdbc, SYSTEM).orElseThrow(() -> new DemoProblem("First create the demo users"));
    }

    private UUID need(String login) {
        return find(jdbc, login).orElseThrow(() -> new DemoProblem("There is no user " + login + ". First create the demo users"));
    }

    public static String reason(String text) {
        return "Demo setup: " + text + ". " + APPROVED;
    }
}
