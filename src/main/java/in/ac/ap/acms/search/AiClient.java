package in.ac.ap.acms.search;

import java.util.List;

/** Everything search needs from the AI models. Tests replace it with a fake. */
public interface AiClient {
    String embeddingModel();

    /** Turns texts into vectors, in the same order. Throws if the AI service cannot be reached. */
    List<float[]> embed(List<String> texts);
}
