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
        return http
                .securityMatcher("/api/**", "/ws/**")
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/v1/rates/**", "/ws/**").hasAuthority("SCOPE_rates:read")
                        .requestMatchers("/api/v1/shipments/**").hasAuthority("SCOPE_shipments:write")
                        .anyRequest().authenticated()
                )
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()))
                .build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain adminAndOpsSecurityFilterChain(HttpSecurity http) throws Exception {
        return http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/login", "/error").permitAll()
                        .requestMatchers("/", "/admin/**").hasRole("ADMIN")
                        .requestMatchers("/actuator/info", "/actuator/metrics", "/actuator/metrics/**").hasRole("ADMIN")
                        .requestMatchers("/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**").hasRole("ADMIN")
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
