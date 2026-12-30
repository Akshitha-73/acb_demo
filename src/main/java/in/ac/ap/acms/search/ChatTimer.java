package in.ac.ap.acms.search;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.concurrent.TimeUnit;

/** Deletes old chats every hour, and soon after the app starts. The tests switch it off. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "acms.chats.scheduled", havingValue = "true", matchIfMissing = true)
class ChatTimer {
    private final Chats chats;

    ChatTimer(Chats chats) {
        this.chats = chats;
    }

    @Scheduled(initialDelay = 1, fixedDelay = 60, timeUnit = TimeUnit.MINUTES)
    void run() {
        chats.deleteOld();
    }
}
