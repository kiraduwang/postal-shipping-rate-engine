package com.shiprule.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import java.util.Arrays;

@ControllerAdvice(basePackages = {"com.shiprule.admin", "com.shiprule.clerk", "com.shiprule.config"})
public class BrowserModelAdvice {

    private final boolean devMode;
    private final boolean swaggerEnabled;
    private final String appVersion;

    public BrowserModelAdvice(
            Environment environment,
            @Value("${springdoc.swagger-ui.enabled:true}") boolean swaggerEnabled,
            @Value("${info.app.version:2.0.0}") String appVersion
    ) {
        boolean devProfile = Arrays.asList(environment.getActiveProfiles()).contains("dev");
        boolean prodProfile = Arrays.asList(environment.getActiveProfiles()).contains("prod");
        this.devMode = devProfile && !prodProfile;
        this.swaggerEnabled = swaggerEnabled;
        this.appVersion = appVersion;
    }

    @ModelAttribute("devMode")
    public boolean devMode() {
        return devMode;
    }

    @ModelAttribute("appVersion")
    public String appVersion() {
        return appVersion;
    }

    @ModelAttribute("canViewAdmin")
    public boolean canViewAdmin() {
        if (devMode) {
            return true;
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            return false;
        }
        for (GrantedAuthority authority : auth.getAuthorities()) {
            if ("ROLE_ADMIN".equals(authority.getAuthority())) {
                return true;
            }
        }
        return false;
    }

    @ModelAttribute("showSwaggerLink")
    public boolean showSwaggerLink() {
        return swaggerEnabled && canViewAdmin();
    }

    @ModelAttribute("showWsdlLink")
    public boolean showWsdlLink() {
        return devMode;
    }
}
