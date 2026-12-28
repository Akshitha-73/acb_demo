package in.ac.ap.acms.access;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Reads the account and its rank from the database on every request, so disabling a user or changing their rank works at once.
 * The session only says who the user is, never what they may do.
 */
class LiveAccountFilter extends OncePerRequestFilter {
    private final CaseAccess access;

    LiveAccountFilter(CaseAccess access) {
        this.access = access;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        Authentication session = SecurityContextHolder.getContext().getAuthentication();
        if (session != null) {
            Optional<Set<String>> permissions = access.permissions(UUID.fromString(session.getName()));
            SecurityContext live = SecurityContextHolder.createEmptyContext();
            if (permissions.isPresent()) {
                live.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(session.getPrincipal(), null, AuthorityUtils.createAuthorityList(permissions.get())));
            } else {
                HttpSession old = request.getSession(false);
                if (old != null) old.invalidate();
            }
            SecurityContextHolder.setContext(live);
        }
        chain.doFilter(request, response);
    }
}
