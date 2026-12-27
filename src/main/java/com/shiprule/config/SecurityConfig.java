package com.shiprule.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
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
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.util.Arrays;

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
                        .anyRequest().authenticated()
                )
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()))
                .build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain adminAndOpsSecurityFilterChain(HttpSecurity http) throws Exception {
        PathPatternRequestMatcher.Builder paths = PathPatternRequestMatcher.withDefaults();
        return http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(paths.matcher("/actuator/health"), paths.matcher("/actuator/health/**")).permitAll()
                        .requestMatchers(paths.matcher("/login"), paths.matcher("/error")).permitAll()
                        .requestMatchers(paths.matcher("/"), paths.matcher("/admin/**")).hasRole("ADMIN")
                        .requestMatchers(
                                paths.matcher("/actuator/info"),
                                paths.matcher("/actuator/metrics"),
                                paths.matcher("/actuator/metrics/**")
                        ).hasRole("ADMIN")
                        .requestMatchers(
                                paths.matcher("/swagger-ui/**"),
                                paths.matcher("/swagger-ui.html"),
                                paths.matcher("/v3/api-docs/**")
                        ).hasRole("ADMIN")
                        .anyRequest().denyAll()
                )
                .formLogin(Customizer.withDefaults())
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
            Environment environment,
            @Value("${shiprule.admin.username:admin}") String adminUsername,
            @Value("${shiprule.admin.password:}") String adminPassword
    ) {
        if (adminUsername == null || adminUsername.isBlank() || adminUsername.length() > 255) {
            throw new IllegalStateException("SHIPRULE_ADMIN_USERNAME must be non-blank and at most 255 characters.");
        }
        boolean prodActive = Arrays.asList(environment.getActiveProfiles()).contains("prod");
        if (prodActive && (adminPassword == null || adminPassword.isBlank())) {
            throw new IllegalStateException("SHIPRULE_ADMIN_PASSWORD is required when the 'prod' profile is active.");
        }
        String effectivePassword = (adminPassword == null || adminPassword.isBlank())
                ? "non-prod-test-only-disabled"
                : adminPassword;

        UserDetails admin = User.builder()
                .username(adminUsername.trim())
                .password(passwordEncoder.encode(effectivePassword))
                .roles("ADMIN")
                .build();
        return new InMemoryUserDetailsManager(admin);
    }
}
