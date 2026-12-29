package in.ac.ap.acms.login;

import in.ac.ap.acms.access.AuditLog;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.io.Console;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The local command that sets a password: docker exec -it acms-app java -jar app.jar set-password demo.dg
 * The password is typed twice, hidden, and never appears on the command line. It also rescues a locked-out or disabled administrator.
 */
public class SetPassword {
    public static int run(String[] args) {
        Console console = System.console();
        if (args.length != 2) return stop("Usage: set-password <username>");
        if (console == null) return stop("Run this in a terminal window: the password must be typed by hand.");
        var source = new DriverManagerDataSource(System.getenv("DB_URL"), System.getenv("DB_USERNAME"), System.getenv("DB_PASSWORD"));
        JdbcTemplate jdbc = new JdbcTemplate(source);
        Passwords passwords = Passwords.forCommand(jdbc);
        List<Map<String, Object>> found = jdbc.queryForList("""
                select u.user_id, u.login_name, u.display_name, u.is_active, coalesce(string_agg(r.name, ', '), 'no role') role from iam.users u
                left join iam.user_roles ur on ur.user_id = u.user_id and (ur.valid_to is null or ur.valid_to > now()) left join iam.roles r on r.role_id = ur.role_id
                where lower(u.login_name) = lower(?) group by u.user_id""", args[1].strip());
        if (found.size() != 1) return stop("There is no user called " + args[1]);
        Map<String, Object> user = found.getFirst();
        console.printf("Setting the password for %s (%s, %s)%n", user.get("login_name"), user.get("display_name"), user.get("role"));
        boolean enable = false;
        if (!(Boolean) user.get("is_active")) {
            enable = "yes".equalsIgnoreCase(console.readLine("This account is disabled or archived. Type yes to bring it back: ").strip());
            if (!enable) return stop("Nothing was changed.");
        }
        String password = String.valueOf(console.readPassword("New password (at least %d characters, not shown): ", passwords.minLength()));
        Optional<String> problem = passwords.problem(password, (String) user.get("login_name"));
        if (problem.isPresent()) return stop(problem.get() + ". Nothing was changed.");
        if (!password.equals(String.valueOf(console.readPassword("Type it again: ")))) return stop("The two passwords are different. Nothing was changed.");
        UUID id = (UUID) user.get("user_id");
        boolean switchOn = enable;
        new TransactionTemplate(new DataSourceTransactionManager(source)).executeWithoutResult(x -> {
            if (switchOn) jdbc.update("update iam.users set is_active = true, archived_at = null where user_id = ?", id);
            passwords.set(id, password, false);
            new AuditLog(jdbc, JsonMapper.shared()).record(null, "set_password", "user", id, null, null, switchOn ? Map.of("active", true) : null, "Password set with the local command");
        });
        console.printf("Done. %s can now sign in. Any lock was removed and other sessions were ended.%n", user.get("login_name"));
        return 0;
    }

    private static int stop(String message) {
        System.err.println(message);
        return 1;
    }
}
