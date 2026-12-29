package in.ac.ap.acms.login;

import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.access.Needs;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Changing your own password, and what an administrator can do to an account. An administrator never sees a password a user chose. */
@RestController
public class PasswordController {
    record ChangeRequest(String current, String password) {
    }

    record ActiveRequest(Boolean active) {
    }

    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final Passwords passwords;
    private final LoginAttempts attempts;
    private final LoginLog log;
    private final AuditLog audit;

    public PasswordController(JdbcTemplate jdbc, CurrentUser currentUser, Passwords passwords, LoginAttempts attempts, LoginLog log, AuditLog audit) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.passwords = passwords;
        this.attempts = attempts;
        this.log = log;
        this.audit = audit;
    }

    /** Also open while a temporary password must be changed. Ends the user's other sessions. */
    @PostMapping("/api/auth/password")
    @Needs(Needs.SIGN_IN)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void change(@RequestBody ChangeRequest change, HttpServletRequest request) {
        UUID userId = currentUser.requireId();
        String login = (String) user(userId).get("login_name");
        passwords.problem(change.password(), login).ifPresent(problem -> {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, problem);
        });
        if (user(userId).get("password_hash") == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "This account has no password yet. Ask an administrator.");
        int attempt = attempts.start(login);
        if (attempt > LoginAttempts.LIMIT) throw new ResponseStatusException(HttpStatus.LOCKED, LoginAttempts.LOCKED);
        if (!passwords.matches(userId, change.current() == null ? "" : change.current())) {
            log.record(userId, "password_change", "password", "wrong_password", request.getRemoteAddr());
            if (attempt == LoginAttempts.LIMIT) log.record(userId, "lockout", "password", "too_many_attempts", request.getRemoteAddr());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The current password is wrong");
        }
        attempts.succeeded(login);
        if (change.password().equals(change.current())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a different password");
        passwords.set(userId, change.password(), false);
        request.changeSessionId();
        currentUser.started(userId);
        log.record(userId, "password_change", "password", null, request.getRemoteAddr());
    }

    @PutMapping("/api/admin/users/{id}/active")
    @Needs("user:update")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void setActive(@PathVariable UUID id, @RequestBody ActiveRequest request) {
        if (request.active() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Say whether the account is active");
        Map<String, Object> user = someoneElse(id);
        if (user.get("is_active").equals(request.active())) return;
        jdbc.update("update iam.users set is_active = ? where user_id = ?", request.active(), id);
        passwords.endSessions(id);
        audit.record(currentUser.requireId(), request.active() ? "enable" : "disable", "user", id, null, Map.of("active", !request.active()), Map.of("active", request.active()), "Account switched " + (request.active() ? "on" : "off"));
    }

    /** The administrator sees this password once, to pass it on. The user must replace it at the next sign-in. */
    @PostMapping("/api/admin/users/{id}/temporary-password")
    @Needs("user:update")
    @Transactional
    public Map<String, Object> temporaryPassword(@PathVariable UUID id) {
        if (!(Boolean) someoneElse(id).get("is_active")) throw new ResponseStatusException(HttpStatus.CONFLICT, "Enable this account first");
        String password = passwords.setTemporary(id);
        audit.record(currentUser.requireId(), "temporary_password", "user", id, null, null, null, "Temporary password issued for 24 hours");
        return Map.of("password", password, "validUntil", OffsetDateTime.now().plusHours(24).toString());
    }

    private Map<String, Object> someoneElse(UUID id) {
        Map<String, Object> user = user(id);
        if (id.equals(currentUser.requireId())) throw new ResponseStatusException(HttpStatus.CONFLICT, "You cannot do this to your own account");
        return user;
    }

    private Map<String, Object> user(UUID id) {
        List<Map<String, Object>> found = jdbc.queryForList("select login_name, is_active, password_hash from iam.users where user_id = ? and archived_at is null", id);
        if (found.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found");
        return found.getFirst();
    }
}
