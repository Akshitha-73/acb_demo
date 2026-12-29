package in.ac.ap.acms.access;

import in.ac.ap.acms.login.Passwords;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.*;

/** Who is signed in. Also the passwordless picker for development and automated tests: off unless acms.demo-login.enabled is true. */
@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private static final String PROFILE = """
            select u.user_id::text id, u.login_name "user", u.display_name "displayName", r.code "roleCode", r.name role,
                   coalesce(un.unit_name, 'No unit') unit
            from iam.users u
            left join lateral (select ur.role_id, ur.unit_id from iam.user_roles ur
                               where ur.user_id = u.user_id and ur.valid_from <= now() and (ur.valid_to is null or ur.valid_to > now())
                               order by ur.valid_from desc limit 1) ur on true
            left join iam.roles r on r.role_id = ur.role_id
            left join org.units un on un.unit_id = coalesce(ur.unit_id, u.home_unit_id)
            where u.is_active and
            """;
    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final CaseAccess access;
    private final Passwords passwords;
    private final boolean demoLogin;
    private final List<String> demoUsers;
    private final Duration sessionTimeout;

    public AuthController(JdbcTemplate jdbc, CurrentUser currentUser, CaseAccess access,
                          @Value("${acms.demo-login.enabled:false}") boolean demoLogin, Passwords passwords,
                          @Value("${acms.demo-login.users:}") List<String> demoUsers, @Value("${server.servlet.session.timeout}") Duration sessionTimeout) {
        this.sessionTimeout = sessionTimeout;
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.currentUser = currentUser;
        this.access = access;
        this.demoLogin = demoLogin;
        this.demoUsers = demoUsers;
    }

    @GetMapping("/me")
    @Needs(Needs.NOTHING)
    public Map<String, Object> me() {
        return profile(currentUser.id());
    }

    private Map<String, Object> profile(Optional<UUID> id) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("demoLogin", demoLogin);
        result.put("passwordMinLength", passwords.minLength());
        List<Map<String, Object>> profile = id.isEmpty() ? List.of() : jdbc.queryForList(PROFILE + "u.user_id = ?", id.get());
        result.put("signedIn", !profile.isEmpty());
        if (!profile.isEmpty()) {
            result.putAll(profile.getFirst());
            // Read here, not from the request: straight after signing in, the request still belongs to nobody.
            Account account = access.account(id.get()).orElseThrow();
            Set<String> permissions = account.mustChangePassword() ? Set.of() : account.permissions();
            result.put("mustChangePassword", account.mustChangePassword());
            result.put("sessionSeconds", sessionTimeout.toSeconds());
            result.put("permissions", permissions);
            result.put("canReadDocuments", permissions.contains("document:read"));
            result.put("canRegister", permissions.contains(Needs.REGISTRAR));
            result.put("canReadAudit", permissions.contains("audit:read"));
            result.put("canIndex", permissions.contains("configuration:update"));
            result.put("settings", settings(id.get()));
        }
        return result;
    }

    private Map<String, Object> settings(UUID userId) {
        return jdbc.query("select text_size, theme, muted from iam.user_settings where user_id = ?", (r, i) -> Map.<String, Object>of("textSize", r.getString("text_size"), "theme", r.getString("theme"),
                "muted", List.of((String[]) r.getArray("muted").getArray())), userId).stream().findFirst().orElse(Map.of("textSize", "normal", "theme", "light", "muted", List.of()));
    }

    @GetMapping("/demo-users")
    @Needs(Needs.NOTHING)
    public List<Map<String, Object>> demoUsers() {
        requireDemoLogin();
        List<Map<String, Object>> users = new ArrayList<>();
        for (String login : demoUsers) users.addAll(jdbc.queryForList(PROFILE + "u.login_name = ?", login.trim()));
        return users;
    }

    @PostMapping("/demo-login")
    @Needs(Needs.NOTHING)
    public Map<String, Object> demoLogin(@RequestBody Map<String, Object> body) {
        requireDemoLogin();
        String username = String.valueOf(body.get("username"));
        List<UUID> ids = jdbc.queryForList("select user_id from iam.users where login_name = ? and is_active", UUID.class, username);
        if (ids.isEmpty()) {
            jdbc.update("insert into iam.auth_events(event_type,provider,success,failure_code) values ('demo_login','local-demo',false,'unknown_user')");
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unknown user");
        }
        jdbc.update("insert into iam.auth_events(user_id,event_type,provider,success) values (?,'demo_login','local-demo',true)", ids.getFirst());
        currentUser.signIn(ids.getFirst());
        return profile(Optional.of(ids.getFirst()));
    }

    private void requireDemoLogin() {
        if (!demoLogin) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Demo login is switched off");
    }
}
