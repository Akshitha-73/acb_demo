package in.ac.ap.acms.workflow;

import java.util.UUID;

/**
 * Whose rights are checked, and who is recorded as having done it. On every screen that is the same person.
 * Only the local demo commands differ: they pass the same checks as an officer, but are recorded as the system, with who approved it.
 */
record Actor(UUID checked, UUID recorded, String approval) {
    static Actor of(UUID userId) {
        return new Actor(userId, userId, null);
    }

    /** The reason as it is recorded. */
    String reason(String text) {
        return approval == null ? text : text == null ? approval : text + ". " + approval;
    }
}
