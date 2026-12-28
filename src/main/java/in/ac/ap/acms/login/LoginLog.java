package in.ac.ap.acms.login;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Records sign-ins in iam.auth_events. Never a password, and never the name typed for an unknown user, which may be a password. */
@Component
public class LoginLog {
    private final JdbcTemplate jdbc;

    public LoginLog(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void record(UUID userId, String event, String provider, String failure, String address) {
        jdbc.update("insert into iam.auth_events(user_id, event_type, provider, success, failure_code, source_ip) values (?, ?, ?, ?, ?, cast(? as inet))",
                userId, event, provider, failure == null, failure, address);
    }
}
