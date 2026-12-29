package in.ac.ap.acms;

import in.ac.ap.acms.search.AiClient;
import org.springframework.context.annotation.Primary;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Stream;

/** Stands in for Ollama. Texts that share words get similar vectors. */
@Primary
class FakeAiClient implements AiClient {
    volatile boolean down;
    volatile String failOnText;
    volatile String embeddingModel;
    volatile List<String> answer;
    volatile boolean chatDown;
    volatile long pauseMillis;
    volatile String lastRules;
    volatile String lastPrompt;
    final List<String> embedded = new ArrayList<>();
    final List<String> prompts = new java.util.concurrent.CopyOnWriteArrayList<>();

    FakeAiClient() {
        reset();
    }

    void reset() {
        down = false;
        failOnText = null;
        chatDown = false;
        pauseMillis = 0;
        answer = List.of("NO_ANSWER");
        lastPrompt = null;
        embeddingModel = "fake-embedding";
        embedded.clear();
        prompts.clear();
    }

    @Override
    public String embeddingModel() {
        return embeddingModel;
    }

    @Override
    public synchronized List<float[]> embed(List<String> texts) {
        if (down) throw new IllegalStateException("AI is down");
        List<float[]> vectors = new ArrayList<>();
        for (String text : texts) {
            if (failOnText != null && text.contains(failOnText)) throw new IllegalStateException("Cannot embed this text");
            embedded.add(text);
            float[] vector = new float[1024];
            vector[0] = 0.01f;
            for (String word : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{M}\\p{Nd}]+"))
                if (word.length() > 2) vector[Math.floorMod(word.hashCode(), 1024)] += 1;
            vectors.add(vector);
        }
        return vectors;
    }

    @Override
    public float[] embedQuestion(String question) {
        return embed(List.of(question)).getFirst();
    }

    @Override
    public Stream<String> answer(String rules, String prompt) {
        if (down || chatDown) throw new IllegalStateException("AI is down");
        lastRules = rules;
        lastPrompt = prompt;
        prompts.add(prompt);
        return answer.stream().peek(part -> {
            if (pauseMillis > 0) LockSupport.parkNanos(pauseMillis * 1_000_000);
        });
    }

    @Override
    public void warmUp() {
    }
}
