package in.ac.ap.acms.search;

import java.util.List;
import java.util.stream.Stream;

/** Everything search needs from the AI models. Tests replace it with a fake. */
public interface AiClient {
    String embeddingModel();

    /** Turns texts into vectors, in the same order. Throws if the AI service cannot be reached. */
    List<float[]> embed(List<String> texts);

    /** Questions are embedded with an instruction, which the embedding model needs to match them to passages. */
    float[] embedQuestion(String question);

    /** Streams the answer as it is written, without the model's thinking. Close the stream to stop the model. */
    Stream<String> answer(String rules, String prompt);

    /** Loads the chat model so the first question does not wait for it. */
    void warmUp();
}
