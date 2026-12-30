package in.ac.ap.acms.search;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Answers about the recorded details of one case. The database gives every value and the AI is not used. */
public interface RecordAnswers {
    /** One piece of a value. kind: the code of a field, or text, name, stage, days or state, so that the page can write it in the language of the user. */
    record Part(String kind, String value) {
    }

    /** One detail. state: recorded, missing, or other_type if the form of this case type does not have it. A detail can have several rows. */
    record Line(String field, String state, List<List<Part>> rows) {
    }

    /** outcome: record, summary (the page shows the case summary), or which_case (the question does not say which one). corrected: the question with its spelling mistakes put right. */
    record Answer(String outcome, UUID caseId, String caseNo, List<Line> lines, String corrected) {
    }

    /** Empty if this is not only about recorded details, or not about one case that this user can open. The documents are searched then. */
    Optional<Answer> of(UUID userId, String question, UUID caseId);
}
