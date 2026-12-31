package in.ac.ap.acms.reports;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.concurrent.TimeUnit;

/** Looks every minute whether a scheduled report is due, and soon after the app starts, because the laptop may have been off. The tests switch it off. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "acms.reports.scheduled", havingValue = "true", matchIfMissing = true)
class ReportTimer {
    private final SavedReports reports;

    ReportTimer(SavedReports reports) {
        this.reports = reports;
    }

    @Scheduled(initialDelay = 25, fixedDelay = 60, timeUnit = TimeUnit.SECONDS)
    void run() {
        reports.runDue();
    }
}
