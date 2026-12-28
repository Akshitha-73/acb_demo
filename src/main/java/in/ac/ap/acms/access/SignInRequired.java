package in.ac.ap.acms.access;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Every API route needs a signed-in user, except health and signing in. A new route is protected without doing anything. */
@Configuration
public class SignInRequired implements WebMvcConfigurer {
    private final CurrentUser currentUser;

    public SignInRequired(CurrentUser currentUser) {
        this.currentUser = currentUser;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                // A streamed answer comes back through here when it ends. It was checked when it started.
                if (request.getDispatcherType() == DispatcherType.REQUEST) currentUser.requireId();
                return true;
            }
        }).addPathPatterns("/api/**").excludePathPatterns("/api/health", "/api/auth/**");
    }
}
