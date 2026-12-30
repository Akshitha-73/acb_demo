package in.ac.ap.acms.agents;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.concurrent.TimeUnit;

/** Looks every minute for new events, and soon after the app starts. The tests switch it off. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "acms.rules.scheduled", havingValue = "true", matchIfMissing = true)
class RuleTimer {
    private final RuleEngine engine;

    RuleTimer(RuleEngine engine) {
        this.engine = engine;
    }

    @Scheduled(initialDelay = 30, fixedDelay = 60, timeUnit = TimeUnit.SECONDS)
    void run() {
        engine.runAll();
    }
}
