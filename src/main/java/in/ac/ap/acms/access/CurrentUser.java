package in.ac.ap.acms.access;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** The signed-in user, from the server session. Never from a parameter or a header. The name in the session is the user's ID. */
@Component
public class CurrentUser {
    private final HttpServletRequest request;
    private final HttpServletResponse response;
    private final CaseAccess access;

    public CurrentUser(HttpServletRequest request, HttpServletResponse response, CaseAccess access) {
        this.access = access;
        this.request = request;
        this.response = response;
    }

    public Optional<UUID> id() {
        Authentication user = SecurityContextHolder.getContext().getAuthentication();
        return user == null || user instanceof AnonymousAuthenticationToken ? Optional.empty() : Optional.of(UUID.fromString(user.getName()));
    }

    public UUID requireId() {
        return id().orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in first"));
    }

    /** What this user may do right now: LiveAccountFilter reads it from the database for each request. */
    public List<String> permissions() {
        return id().isEmpty() ? List.of() : SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream().map(a -> a.getAuthority()).sorted().toList();
    }

    public boolean can(String permission) {
        return permissions().contains(permission);
    }

    /** Every way of signing in calls this once Spring has made the new session. It ties the session to the account as it is now. */
    public void started(UUID userId) {
        request.getSession().setAttribute(LiveAccountFilter.VERSION, access.account(userId).orElseThrow().sessionVersion());
    }

    /** For the passwordless picker. Always starts a new session, so nothing carries over from the previous user. */
    public void signIn(UUID userId) {
        signOut();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(userId.toString(), null, List.of()));
        new HttpSessionSecurityContextRepository().saveContext(context, request, response);
        started(userId);
    }

    private void signOut() {
        HttpSession session = request.getSession(false);
        if (session != null) session.invalidate();
        SecurityContextHolder.clearContext();
    }
}
