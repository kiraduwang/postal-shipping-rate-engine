package com.shiprule.admin;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class HomeRedirectController {

    @GetMapping("/")
    public String home(Authentication authentication) {
        if (authentication != null && authentication.getAuthorities().stream()
                .noneMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()))
                && authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_CLERK".equals(a.getAuthority()))) {
            return "redirect:/clerk";
        }
        return "redirect:/clerk";
    }
}
