package in.ac.ap.acms.access;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.UUID;

/** Reads the signed-in user from the server session. Never from a parameter or a header. */
@Component
public class CurrentUser {
    private static final String SESSION_KEY = "acms.userId";
    private final HttpServletRequest request;

    public CurrentUser(HttpServletRequest request) {
        this.request = request;
    }

    public Optional<UUID> id() {
        HttpSession session = request.getSession(false);
        return session == null ? Optional.empty() : Optional.ofNullable((UUID) session.getAttribute(SESSION_KEY));
    }

    public UUID requireId() {
        return id().orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in first"));
    }

    /** Always starts a new session, so nothing carries over from the previous user. */
    public void signIn(UUID userId) {
        signOut();
        request.getSession(true).setAttribute(SESSION_KEY, userId);
    }

    public void signOut() {
        HttpSession session = request.getSession(false);
        if (session != null) session.invalidate();
    }
}
