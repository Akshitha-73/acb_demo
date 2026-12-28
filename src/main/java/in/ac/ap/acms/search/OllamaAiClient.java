package in.ac.ap.acms.search;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class OllamaAiClient implements AiClient {
    private final EmbeddingModel embeddings;
    private final String embeddingModel;

    public OllamaAiClient(EmbeddingModel embeddings, @Value("${spring.ai.ollama.embedding.model}") String embeddingModel) {
        this.embeddings = embeddings;
        this.embeddingModel = embeddingModel;
    }

    @Override
    public String embeddingModel() {
        return embeddingModel;
    }

    @Override
    public List<float[]> embed(List<String> texts) {
        return embeddings.embed(texts);
    }
}
