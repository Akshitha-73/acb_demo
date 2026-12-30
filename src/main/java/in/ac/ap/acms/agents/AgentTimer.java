package in.ac.ap.acms.agents;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.concurrent.TimeUnit;

/** Looks every minute whether an agent should run, and soon after the app starts, because the laptop may have been off. The tests switch it off. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "acms.agents.scheduled", havingValue = "true", matchIfMissing = true)
class AgentTimer {
    private final AgentRunner runner;

    AgentTimer(AgentRunner runner) {
        this.runner = runner;
    }

    @Scheduled(initialDelay = 20, fixedDelay = 60, timeUnit = TimeUnit.SECONDS)
    void run() {
        runner.runDue();
    }
}
