package in.ac.ap.acms.search;

import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.ollama.api.OllamaEmbeddingOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;

@Component
public class OllamaAiClient implements AiClient {
    private static final String KEEP_LOADED = "30m";
    private static final Duration LONGEST_PAUSE = Duration.ofSeconds(120);
    private final EmbeddingModel embeddings;
    private final ChatModel chat;
    private final String embeddingModel;

    public OllamaAiClient(EmbeddingModel embeddings, ChatModel chat, @Value("${spring.ai.ollama.embedding.model}") String embeddingModel) {
        this.embeddings = embeddings;
        this.chat = chat;
        this.embeddingModel = embeddingModel;
    }

    @Override
    public String embeddingModel() {
        return embeddingModel;
    }

    @Override
    public List<float[]> embed(List<String> texts) {
        var options = OllamaEmbeddingOptions.builder().model(embeddingModel).keepAlive(KEEP_LOADED).build();
        return embeddings.call(new EmbeddingRequest(texts, options)).getResults().stream().map(Embedding::getOutput).toList();
    }

    @Override
    public float[] embedQuestion(String question) {
        return embed(List.of("Instruct: Given a question about a case file, retrieve passages that answer the question\nQuery:" + question)).getFirst();
    }

    /** Thinking, temperature and the keep-loaded time are set in application.yaml. */
    @Override
    public Stream<String> answer(String rules, String prompt) {
        return chat.stream(new Prompt(List.of(new SystemMessage(rules), new UserMessage(prompt))))
                .timeout(LONGEST_PAUSE)
                .mapNotNull(part -> part.getResult() == null ? null : part.getResult().getOutput().getText())
                .toStream(1);
    }

    @Override
    public void warmUp() {
        chat.call("Reply with OK");
    }
}
