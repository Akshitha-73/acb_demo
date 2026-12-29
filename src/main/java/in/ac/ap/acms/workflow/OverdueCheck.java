package in.ac.ap.acms.workflow;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.concurrent.TimeUnit;

/** Looks for due dates every hour, and one minute after the app starts, because this computer is not always on. The tests switch it off. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "acms.overdue-check.hourly", havingValue = "true", matchIfMissing = true)
class OverdueCheck {
    private final DeadlineService deadlines;

    OverdueCheck(DeadlineService deadlines) {
        this.deadlines = deadlines;
    }

    @Scheduled(initialDelay = 1, fixedDelay = 60, timeUnit = TimeUnit.MINUTES)
    void run() {
        deadlines.checkAll();
    }
}
