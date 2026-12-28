package in.ac.ap.acms;

import in.ac.ap.acms.search.AiClient;
import org.springframework.context.annotation.Primary;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Stands in for Ollama. Texts that share words get similar vectors. */
@Primary
class FakeAiClient implements AiClient {
    volatile boolean down;
    volatile String failOnText;
    volatile String embeddingModel;
    final List<String> embedded = new ArrayList<>();

    FakeAiClient() {
        reset();
    }

    void reset() {
        down = false;
        failOnText = null;
        embeddingModel = "fake-embedding";
        embedded.clear();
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
}
