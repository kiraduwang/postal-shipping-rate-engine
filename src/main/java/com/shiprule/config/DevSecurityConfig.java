package com.shiprule.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.util.HttpSessionMutexListener;

@Configuration
@Profile("dev & !prod")
public class DevSecurityConfig {

    @Bean
    @Order(1)
    public SecurityFilterChain devApiAndSoapSecurityFilterChain(HttpSecurity http) throws Exception {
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
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain devSwaggerSecurityFilterChain(HttpSecurity http) throws Exception {
        PathPatternRequestMatcher.Builder paths = PathPatternRequestMatcher.withDefaults();
        RequestMatcher docsPaths = new OrRequestMatcher(
                paths.matcher("/swagger-ui/**"),
                paths.matcher("/swagger-ui.html"),
                paths.matcher("/v3/api-docs/**")
        );

        SecurityHeaders.applyBaseHeaders(http);
        return http
                .securityMatcher(docsPaths)
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .build();
    }

    @Bean
    @Order(3)
    public SecurityFilterChain devBrowserSecurityFilterChain(HttpSecurity http) throws Exception {
        PathPatternRequestMatcher.Builder paths = PathPatternRequestMatcher.withDefaults();
        // Keep CSRF and strict CSP active for browser workflows even in local dev mode.
        SecurityHeaders.applyStrictAppHeaders(http);
        return http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                paths.matcher(HttpMethod.GET, "/css/**"),
                                paths.matcher(HttpMethod.HEAD, "/css/**"),
                                paths.matcher(HttpMethod.GET, "/js/**"),
                                paths.matcher(HttpMethod.HEAD, "/js/**")
                        ).permitAll()
                        .requestMatchers(
                                paths.matcher("/"),
                                paths.matcher("/clerk"),
                                paths.matcher("/clerk/**"),
                                paths.matcher("/admin/**"),
                                paths.matcher("/actuator/**"),
                                paths.matcher("/login"),
                                paths.matcher("/error")
                        ).permitAll()
                        .anyRequest().denyAll()
                )
                .build();
    }

    @Bean
    public HttpSessionMutexListener httpSessionMutexListener() {
        return new HttpSessionMutexListener();
    }
}
