package in.ac.ap.acms.login;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.CredentialsExpiredException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** Spring's own password check with a limit on wrong attempts. The only one in the app, so the limit cannot be passed by. */
@Component
class PasswordCheck extends DaoAuthenticationProvider {
    private final LoginAttempts attempts;

    PasswordCheck(JdbcTemplate jdbc, Passwords passwords, LoginAttempts attempts) {
        super(name -> load(jdbc, name));
        this.attempts = attempts;
        setPasswordEncoder(passwords.encoder());
    }

    @Override
    public Authentication authenticate(Authentication login) {
        if (attempts.start(login.getName()) > LoginAttempts.LIMIT) throw new LockedException(LoginAttempts.LOCKED);
        try {
            Authentication user = super.authenticate(login);
            attempts.succeeded(login.getName());
            return user;
        } catch (CredentialsExpiredException e) {
            attempts.succeeded(login.getName());
            throw e;
        }
    }

    /** The name in the session is the user's ID. A disabled account and one without a password look like an unknown user. */
    private static UserDetails load(JdbcTemplate jdbc, String name) {
        List<Map<String, Object>> found = find(jdbc, name).stream().filter(u -> (Boolean) u.get("is_active") && u.get("password_hash") != null).toList();
        if (found.size() != 1) throw new UsernameNotFoundException("Not found");
        Map<String, Object> user = found.getFirst();
        return User.withUsername(user.get("user_id").toString()).password((String) user.get("password_hash")).authorities(List.of())
                .credentialsExpired((Boolean) user.get("expired")).build();
    }

    static List<Map<String, Object>> find(JdbcTemplate jdbc, String name) {
        if (name == null || name.indexOf('\0') >= 0) return List.of();
        return jdbc.queryForList("""
                select u.user_id, u.is_active, u.password_hash, coalesce(s.must_change and s.temporary_until <= now(), false) expired
                from iam.users u left join iam.login_state s on s.user_id = u.user_id where lower(u.login_name) = ?""", name.strip().toLowerCase());
    }
}
