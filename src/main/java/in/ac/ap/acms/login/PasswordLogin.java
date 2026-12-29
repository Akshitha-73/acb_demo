package in.ac.ap.acms.login;

import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.access.Replies;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.CredentialsExpiredException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;

/**
 * Username and password sign-in with Spring Security's form login. PasswordCheck does the checking. Another way to sign in, such as SSO, is another class like this one:
 * it adds itself to HttpSecurity and calls CurrentUser.started(). Nothing in the access rules depends on how the user signed in.
 */
@Component
public class PasswordLogin {
    static final String WRONG = "Wrong username or password.";
    private final JdbcTemplate jdbc;
    private final LoginAttempts attempts;
    private final LoginLog log;
    private final CurrentUser currentUser;
    private final Replies replies;

    public PasswordLogin(JdbcTemplate jdbc, LoginAttempts attempts, LoginLog log, CurrentUser currentUser, Replies replies) {
        this.jdbc = jdbc;
        this.attempts = attempts;
        this.log = log;
        this.currentUser = currentUser;
        this.replies = replies;
    }

    public void addTo(HttpSecurity http) throws Exception {
        http.formLogin(f -> f.loginPage("/login").loginProcessingUrl("/api/auth/login")
                .successHandler(this::succeeded).failureHandler(this::failed));
    }

    private void succeeded(HttpServletRequest request, HttpServletResponse response, Authentication user) throws IOException {
        UUID userId = UUID.fromString(user.getName());
        currentUser.started(userId);
        jdbc.update("update iam.users set last_login_at = now() where user_id = ?", userId);
        log.record(userId, "login", "password", null, request.getRemoteAddr());
        replies.send(response, 200, Map.of("signedIn", true));
    }

    private void failed(HttpServletRequest request, HttpServletResponse response, AuthenticationException problem) throws IOException {
        if (problem instanceof AuthenticationServiceException) {
            replies.send(response, 503, "Sign-in is not available right now. Try again in a minute.");
            return;
        }
        String name = request.getParameter("username");
        Map<String, Object> user = PasswordCheck.find(jdbc, name).stream().findFirst().orElse(null);
        UUID userId = user == null ? null : (UUID) user.get("user_id");
        String address = request.getRemoteAddr();
        if (problem instanceof LockedException) {
            log.record(userId, "login", "password", "locked", address);
            replies.send(response, 423, LoginAttempts.LOCKED);
        } else if (problem instanceof CredentialsExpiredException) {
            log.record(userId, "login", "password", "temporary_password_expired", address);
            replies.send(response, 403, "This temporary password has expired. Ask an administrator for a new one.");
        } else {
            log.record(userId, "login", "password", user == null ? "unknown_user" : !(Boolean) user.get("is_active") ? "disabled" : user.get("password_hash") == null ? "not_set_up" : "wrong_password", address);
            if (attempts.isLocked(name)) {
                log.record(userId, "lockout", "password", "too_many_attempts", address);
                replies.send(response, 423, LoginAttempts.LOCKED);
            } else replies.send(response, 401, WRONG);
        }
    }
}
