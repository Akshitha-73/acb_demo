package in.ac.ap.acms.search;

import java.util.UUID;

/** The details of a case as lines of text, read from the database at this moment. The caller has checked that the user can open the case. */
public interface CaseText {
    String of(UUID caseId);
}
