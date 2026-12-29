package in.ac.ap.acms.drafting;

import in.ac.ap.acms.workflow.WorkflowService.Stage;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** The documents that can be written, and when each one is offered. DEMO ASSUMPTIONS: ACB has not confirmed the stages. */
public enum DraftType {
    PRESS_NOTE, WITNESS_NOTICE, ENQUIRY_REPORT, GOVERNMENT_LETTER, CHARGESHEET_DRAFT, OTHER_DOCUMENT;

    /** Stored in the database, and the end of the label codes in labels.js. */
    public final String code = name().toLowerCase(java.util.Locale.ROOT);

    static Optional<DraftType> of(Object code) {
        return Arrays.stream(values()).filter(t -> t.code.equals(code)).findFirst();
    }

    boolean suits(String caseType, List<Stage> stages) {
        boolean discreet = caseType.equals("DISCREET_ENQUIRY");
        int now = stages.stream().filter(Stage::current).mapToInt(Stage::sequence).findFirst().orElse(0);
        int registered = sequence(stages, "CASE_REGISTRATION"), investigation = sequence(stages, "INVESTIGATION");
        return switch (this) {
            case PRESS_NOTE -> !discreet && applies(stages, "PRESS_NOTE_RELEASE") && now >= registered;
            case WITNESS_NOTICE -> !discreet && now >= registered && now <= investigation;
            case ENQUIRY_REPORT -> now == investigation;
            case GOVERNMENT_LETTER -> now >= sequence(stages, "GOVERNMENT_ACTION");
            case CHARGESHEET_DRAFT -> applies(stages, "CHARGESHEET_FILING") && now >= investigation && now <= sequence(stages, "CHARGESHEET_FILING");
            case OTHER_DOCUMENT -> true;
        };
    }

    private static int sequence(List<Stage> stages, String code) {
        return stages.stream().filter(s -> s.code().equals(code)).mapToInt(Stage::sequence).findFirst().orElseThrow();
    }

    private static boolean applies(List<Stage> stages, String code) {
        return stages.stream().anyMatch(s -> s.code().equals(code) && s.applies());
    }
}
