package com.shiprule.admin;

import com.shiprule.review.ManualReviewService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice(basePackages = "com.shiprule.admin")
public class AdminModelAdvice {

    private final boolean devMode;
    private final boolean swaggerEnabled;
    private final ManualReviewService manualReviewService;

    public AdminModelAdvice(
            @Value("${shiprule.dev-mode:false}") boolean devMode,
            @Value("${springdoc.swagger-ui.enabled:true}") boolean swaggerEnabled,
            ManualReviewService manualReviewService
    ) {
        this.devMode = devMode;
        this.swaggerEnabled = swaggerEnabled;
        this.manualReviewService = manualReviewService;
    }

    @ModelAttribute("devMode")
    public boolean devMode() {
        return devMode;
    }

    @ModelAttribute("showSwaggerLink")
    public boolean showSwaggerLink() {
        return swaggerEnabled;
    }

    @ModelAttribute("showWsdlLink")
    public boolean showWsdlLink() {
        return devMode;
    }

    @ModelAttribute("pendingReviewCount")
    public long pendingReviewCount() {
        return manualReviewService.countPending();
    }
}
