package in.ac.ap.acms.search;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Loads the chat model in the background when the app starts. The app works without it. */
@Component
class ChatModelWarmUp {
    private static final Logger log = LoggerFactory.getLogger(ChatModelWarmUp.class);
    private final AiClient ai;

    ChatModelWarmUp(AiClient ai) {
        this.ai = ai;
    }

    @EventListener(ApplicationReadyEvent.class)
    void load() {
        Thread.ofVirtual().name("chat-warm-up").start(() -> {
            try {
                ai.warmUp();
            } catch (Exception e) {
                log.warn("The chat model is not available yet: {}", e.toString());
            }
        });
    }
}
