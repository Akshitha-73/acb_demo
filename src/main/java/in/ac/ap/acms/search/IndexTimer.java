package in.ac.ap.acms.search;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.concurrent.TimeUnit;

/** Indexes what is still waiting: soon after the app starts, and every minute, because the AI may have been off. The tests switch it off. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "acms.search.auto-index", havingValue = "true", matchIfMissing = true)
class IndexTimer {
    private final DocumentIndexer indexer;

    IndexTimer(DocumentIndexer indexer) {
        this.indexer = indexer;
    }

    @Scheduled(initialDelay = 10, fixedDelay = 60, timeUnit = TimeUnit.SECONDS)
    void run() {
        indexer.catchUp();
    }
}
