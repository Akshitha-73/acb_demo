package in.ac.ap.acms.login;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Locks a name for 15 minutes after 5 wrong attempts. Unknown names are locked the same way, so a lock does not show that a user exists. */
@Component
public class LoginAttempts {
    static final int LIMIT = 5;
    static final String LOCKED = "Too many wrong attempts. Try again in 15 minutes, or ask an administrator.";
    private final JdbcTemplate jdbc;

    public LoginAttempts(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Counts the attempt before the password is checked, so many guesses sent at the same moment cannot pass the limit.
     * Returns its number. Above LIMIT the password must not be checked at all.
     */
    int start(String name) {
        return jdbc.queryForObject("""
                insert into iam.login_attempts as a (name_key, failures) values (?, 1)
                on conflict (name_key) do update set
                    failures = case when a.locked_until <= now() then 1 else least(a.failures, 1000) + 1 end,
                    locked_until = case when a.locked_until > now() then a.locked_until
                                        when a.locked_until is null and a.failures + 1 >= ? then now() + interval '15 minutes' end
                returning failures""", Integer.class, key(name), LIMIT);
    }

    void succeeded(String name) {
        jdbc.update("delete from iam.login_attempts where name_key = ?", key(name));
    }

    boolean isLocked(String name) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from iam.login_attempts where name_key = ? and locked_until > now())", Boolean.class, key(name == null ? "" : name)));
    }

    private String key(String name) {
        String login = name.strip().toLowerCase();
        if (login.indexOf('\0') < 0 && Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from iam.users where lower(login_name) = ?)", Boolean.class, login))) return login;
        try {
            return "unknown:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(login.getBytes(StandardCharsets.UTF_8)), 0, 2);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
