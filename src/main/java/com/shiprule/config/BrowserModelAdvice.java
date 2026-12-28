package com.shiprule.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice(basePackages = {"com.shiprule.admin", "com.shiprule.clerk"})
public class BrowserModelAdvice {

    private final boolean devMode;
    private final boolean swaggerEnabled;

    public BrowserModelAdvice(
            @Value("${shiprule.dev-mode:false}") boolean devMode,
            @Value("${springdoc.swagger-ui.enabled:true}") boolean swaggerEnabled
    ) {
        this.devMode = devMode;
        this.swaggerEnabled = swaggerEnabled;
    }

    @ModelAttribute("devMode")
    public boolean devMode() {
        return devMode;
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
