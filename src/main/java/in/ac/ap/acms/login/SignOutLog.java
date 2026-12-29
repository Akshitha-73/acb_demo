package in.ac.ap.acms.login;

import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.session.HttpSessionDestroyedEvent;
import org.springframework.security.web.session.HttpSessionEventPublisher;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Records a session that ended because nobody used it. Tomcat notices this up to a minute late. */
@Component
class SignOutLog {
    private final LoginLog log;

    SignOutLog(LoginLog log) {
        this.log = log;
    }

    @Bean
    static HttpSessionEventPublisher sessionEvents() {
        return new HttpSessionEventPublisher();
    }

    @EventListener
    void ended(HttpSessionDestroyedEvent event) {
        long idle = System.currentTimeMillis() - event.getSession().getLastAccessedTime();
        if (idle < event.getSession().getMaxInactiveInterval() * 1000L) return;
        event.getSecurityContexts().forEach(context -> {
            Authentication user = context.getAuthentication();
            if (user != null) log.record(UUID.fromString(user.getName()), "session_timeout", null, null, null);
        });
    }
}
