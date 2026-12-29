package in.ac.ap.acms.access;

import java.util.Set;

/** An active account as it is in the database right now. */
public record Account(Set<String> permissions, boolean mustChangePassword, int sessionVersion) {
    /** Held by every signed-in user except one who still has to change a temporary password. */
    static final String READY = "ready";
}
