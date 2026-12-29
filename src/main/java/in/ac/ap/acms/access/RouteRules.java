package in.ac.ap.acms.access;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Checks the user's rank for every route. SecurityConfig has already checked that they are signed in. */
@Configuration
public class RouteRules implements WebMvcConfigurer {
    private final CurrentUser currentUser;

    public RouteRules(CurrentUser currentUser) {
        this.currentUser = currentUser;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                // A streamed answer and an error page come back through here. They were checked when they started.
                if (request.getDispatcherType() == DispatcherType.REQUEST && handler instanceof HandlerMethod route) check(route);
                return true;
            }
        });
    }

    private void check(HandlerMethod route) {
        Needs needs = route.getMethodAnnotation(Needs.class);
        if (needs != null && needs.value().equals(Needs.NOTHING)) return;
        currentUser.requireId();
        if (needs == null || !needs.value().equals(Needs.SIGN_IN) && !currentUser.can(needs.value()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your rank cannot do this");
    }
}
