package com.shiprule.admin;

import com.shiprule.review.ManualReviewService;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice(basePackages = "com.shiprule.admin")
public class AdminModelAdvice {

    private final ManualReviewService manualReviewService;

    public AdminModelAdvice(ManualReviewService manualReviewService) {
        this.manualReviewService = manualReviewService;
    }

    @ModelAttribute("pendingReviewCount")
    public long pendingReviewCount() {
        return manualReviewService.countPending();
    }
}
