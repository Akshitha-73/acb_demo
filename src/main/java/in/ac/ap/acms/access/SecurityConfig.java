package in.ac.ap.acms.access;

import in.ac.ap.acms.login.LoginLog;
import in.ac.ap.acms.login.PasswordLogin;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.UUID;

/** Nothing opens without signing in, except what is listed here. RouteRules then checks the rank for each route. */
@Configuration
public class SecurityConfig implements WebMvcConfigurer {
    private static final String[] OPEN = {"/login", "/login.js", "/login.css", "/theme.css", "/acb-logo.png", "/fonts/*.woff2", "/api/health", "/api/auth/me", "/api/auth/demo-users", "/api/auth/demo-login"};

    @Override
    public void addViewControllers(ViewControllerRegistry pages) {
        pages.addViewController("/login").setViewName("forward:/login.html");
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http, CaseAccess access, PasswordLogin passwordLogin, LoginLog log, Replies replies) throws Exception {
        passwordLogin.addTo(http);
        return http
                .authorizeHttpRequests(a -> a
                        .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.ASYNC, DispatcherType.FORWARD).permitAll()
                        .requestMatchers(OPEN).permitAll()
                        .requestMatchers("/api/auth/password").authenticated()
                        .anyRequest().hasAuthority(Account.READY))
                .addFilterAfter(new LiveAccountFilter(access), SecurityContextHolderFilter.class)
                .sessionManagement(s -> s.sessionFixation(f -> f.newSession()))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((request, response, x) -> {
                            if (request.getMethod().equals("GET") && !request.getServletPath().startsWith("/api/")) response.sendRedirect("/login");
                            else replies.send(response, 401, "Please sign in first");
                        })
                        .accessDeniedHandler((request, response, x) -> {
                            if (x instanceof CsrfException) replies.send(response, 403, "This page is out of date. Reload it and try again.");
                            else if (request.getServletPath().startsWith("/api/")) replies.send(response, 403, "Change your temporary password first");
                            else response.sendRedirect("/login");
                        }))
                .requestCache(AbstractHttpConfigurer::disable)
                .logout(l -> l.logoutUrl("/api/auth/logout")
                        .addLogoutHandler((request, response, user) -> {
                            if (user != null) log.record(UUID.fromString(user.getName()), "logout", null, null, request.getRemoteAddr());
                        })
                        .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)))
                .csrf(c -> {
                    CookieCsrfTokenRepository cookie = CookieCsrfTokenRepository.withHttpOnlyFalse(); // our own script reads this one and sends it back
                    cookie.setCookieCustomizer(x -> x.sameSite("Strict"));
                    c.spa().csrfTokenRepository(cookie);
                })
                .build();
    }
}
