package com.shiprule.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.util.HttpSessionMutexListener;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@Configuration
@Profile("!dev | prod")
public class SecurityConfig {

    public SecurityConfig(Environment environment) {
        boolean devActive = Arrays.asList(environment.getActiveProfiles()).contains("dev");
        boolean prodActive = Arrays.asList(environment.getActiveProfiles()).contains("prod");
        if (devActive && prodActive) {
            throw new IllegalStateException(
                    "Invalid profile combination: 'dev' and 'prod' profiles must not be active simultaneously."
            );
        }
    }

    @Bean
    @Order(1)
    public SecurityFilterChain apiAndSoapSecurityFilterChain(HttpSecurity http) throws Exception {
        // Explicit PathPatternRequestMatcher works across both DispatcherServlet (/api/**)
        // and Spring-WS MessageDispatcherServlet (/ws/**).
        PathPatternRequestMatcher.Builder paths = PathPatternRequestMatcher.withDefaults();
        RequestMatcher apiAndWs = new OrRequestMatcher(
                paths.matcher("/api/**"),
                paths.matcher("/ws"),
                paths.matcher("/ws/**")
        );

        SecurityHeaders.applyBaseHeaders(http);
        return http
                .securityMatcher(apiAndWs)
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                paths.matcher("/api/v1/rates/**"),
                                paths.matcher("/ws"),
                                paths.matcher("/ws/**")
                        ).hasAuthority("SCOPE_rates:read")
                        .requestMatchers(paths.matcher("/api/v1/shipments/**"))
                        .hasAuthority("SCOPE_shipments:write")
                        .anyRequest().denyAll()
                )
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()))
                .build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain swaggerDocsSecurityFilterChain(HttpSecurity http) throws Exception {
        PathPatternRequestMatcher.Builder paths = PathPatternRequestMatcher.withDefaults();
        RequestMatcher docsPaths = new OrRequestMatcher(
                paths.matcher("/swagger-ui/**"),
                paths.matcher("/swagger-ui.html"),
                paths.matcher("/v3/api-docs/**")
        );

        SecurityHeaders.applyBaseHeaders(http);
        return http
                .securityMatcher(docsPaths)
                .authorizeHttpRequests(auth -> auth.anyRequest().hasRole("ADMIN"))
                .formLogin(login -> login.loginPage("/login").successHandler(roleAwareLoginSuccessHandler()))
                .build();
    }

    @Bean
    @Order(3)
    public SecurityFilterChain adminAndOpsSecurityFilterChain(HttpSecurity http) throws Exception {
        PathPatternRequestMatcher.Builder paths = PathPatternRequestMatcher.withDefaults();
        SecurityHeaders.applyStrictAppHeaders(http);
        return http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                paths.matcher(HttpMethod.GET, "/css/**"),
                                paths.matcher(HttpMethod.HEAD, "/css/**"),
                                paths.matcher(HttpMethod.GET, "/js/**"),
                                paths.matcher(HttpMethod.HEAD, "/js/**")
                        ).permitAll()
                        .requestMatchers(paths.matcher("/actuator/health"), paths.matcher("/actuator/health/**")).permitAll()
                        .requestMatchers(paths.matcher("/login"), paths.matcher("/error")).permitAll()
                        .requestMatchers(paths.matcher("/clerk"), paths.matcher("/clerk/**")).hasAnyRole("CLERK", "ADMIN")
                        .requestMatchers(paths.matcher("/")).hasAnyRole("CLERK", "ADMIN")
                        .requestMatchers(paths.matcher("/admin/**")).hasRole("ADMIN")
                        .requestMatchers(
                                paths.matcher("/actuator/info"),
                                paths.matcher("/actuator/metrics"),
                                paths.matcher("/actuator/metrics/**")
                        ).hasRole("ADMIN")
                        .anyRequest().denyAll()
                )
                .formLogin(login -> login
                        .loginPage("/login")
                        .successHandler(roleAwareLoginSuccessHandler())
                        .permitAll()
                )
                .logout(Customizer.withDefaults())
                .build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public UserDetailsService adminUserDetailsService(
            PasswordEncoder passwordEncoder,
            @Value("${shiprule.admin.username:admin}") String adminUsername,
            @Value("${shiprule.admin.password:}") String adminPassword,
            @Value("${shiprule.clerk.username:}") String clerkUsername,
            @Value("${shiprule.clerk.password:}") String clerkPassword
    ) {
        if (adminUsername == null || adminUsername.isBlank() || adminUsername.length() > 255) {
            throw new IllegalStateException("SHIPRULE_ADMIN_USERNAME must be non-blank and at most 255 characters.");
        }
        if (adminPassword == null || adminPassword.isBlank()) {
            throw new IllegalStateException(
                    "SHIPRULE_ADMIN_PASSWORD is required whenever SecurityConfig is active."
            );
        }

        List<UserDetails> users = new ArrayList<>();
        users.add(User.builder()
                .username(adminUsername.trim())
                .password(passwordEncoder.encode(adminPassword))
                .roles("ADMIN")
                .build());

        boolean hasClerkUser = clerkUsername != null && !clerkUsername.isBlank();
        boolean hasClerkPass = clerkPassword != null && !clerkPassword.isBlank();
        if (hasClerkUser != hasClerkPass) {
            throw new IllegalStateException(
                    "SHIPRULE_CLERK_USERNAME and SHIPRULE_CLERK_PASSWORD must both be set when configuring a clerk account."
            );
        }
        if (hasClerkUser) {
            String trimmedClerk = clerkUsername.trim();
            if (trimmedClerk.length() > 255) {
                throw new IllegalStateException("SHIPRULE_CLERK_USERNAME must be at most 255 characters.");
            }
            if (trimmedClerk.equalsIgnoreCase(adminUsername.trim())) {
                throw new IllegalStateException("SHIPRULE_CLERK_USERNAME must differ from SHIPRULE_ADMIN_USERNAME.");
            }
            users.add(User.builder()
                    .username(trimmedClerk)
                    .password(passwordEncoder.encode(clerkPassword))
                    .roles("CLERK")
                    .build());
        }

        return new InMemoryUserDetailsManager(users);
    }

    @Bean
    public HttpSessionMutexListener httpSessionMutexListener() {
        return new HttpSessionMutexListener();
    }

    private AuthenticationSuccessHandler roleAwareLoginSuccessHandler() {
        SavedRequestAwareAuthenticationSuccessHandler adminHandler = new SavedRequestAwareAuthenticationSuccessHandler();
        adminHandler.setDefaultTargetUrl("/admin/rules");

        SavedRequestAwareAuthenticationSuccessHandler clerkHandler = new SavedRequestAwareAuthenticationSuccessHandler();
        clerkHandler.setDefaultTargetUrl("/clerk");
        clerkHandler.setAlwaysUseDefaultTargetUrl(true);

        return (request, response, authentication) -> {
            boolean isAdmin = authentication.getAuthorities().stream()
                    .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
            if (isAdmin) {
                adminHandler.onAuthenticationSuccess(request, response, authentication);
            } else {
                clerkHandler.onAuthenticationSuccess(request, response, authentication);
            }
        };
    }
}
