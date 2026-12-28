package in.ac.ap.acms.login;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Optional;
import java.util.UUID;

/** Sets passwords. Only the bcrypt hash is stored, so nobody can read a password back. */
@Component
public class Passwords {
    static final int MIN_LENGTH = 12;
    /** bcrypt ignores everything after 72 bytes. */
    static final int MAX_BYTES = 72;
    /** No look-alikes such as 0 and O, because somebody has to type it. */
    private static final String LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();

    public Passwords(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    PasswordEncoder encoder() {
        return encoder;
    }

    /** What is wrong with this password, or empty if it is fine. */
    public static Optional<String> problem(String password, String login) {
        if (password == null || password.codePointCount(0, password.length()) < MIN_LENGTH) return Optional.of("Use at least " + MIN_LENGTH + " characters");
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) return Optional.of("This password is too long");
        if (password.equalsIgnoreCase(login)) return Optional.of("The password cannot be your username");
        return Optional.empty();
    }

    /** Saves the hash, ends the user's other sessions and removes a lock. */
    @Transactional
    public void set(UUID userId, String password, boolean temporary) {
        jdbc.update("update iam.users set password_hash = ? where user_id = ?", encoder.encode(password), userId);
        jdbc.update("""
                insert into iam.login_state(user_id, must_change, temporary_until) values (?, ?, case when ? then now() + interval '24 hours' end)
                on conflict (user_id) do update set must_change = excluded.must_change, temporary_until = excluded.temporary_until,
                    session_version = iam.login_state.session_version + 1, changed_at = now()
                """, userId, temporary, temporary);
        jdbc.update("delete from iam.login_attempts where name_key = (select lower(login_name) from iam.users where user_id = ?)", userId);
    }

    @Transactional
    public String setTemporary(UUID userId) {
        SecureRandom random = new SecureRandom();
        String password = random.ints(16, 0, LETTERS.length()).collect(StringBuilder::new, (s, i) -> s.append(LETTERS.charAt(i)), StringBuilder::append).toString();
        set(userId, password, true);
        return password;
    }

    /** Stops every session of this user, also after the account is switched on again. */
    @Transactional
    public void endSessions(UUID userId) {
        jdbc.update("insert into iam.login_state(user_id) values (?) on conflict (user_id) do update set session_version = iam.login_state.session_version + 1", userId);
    }

    boolean matches(UUID userId, String password) {
        return encoder.matches(password, jdbc.queryForObject("select password_hash from iam.users where user_id = ?", String.class, userId));
    }
}
