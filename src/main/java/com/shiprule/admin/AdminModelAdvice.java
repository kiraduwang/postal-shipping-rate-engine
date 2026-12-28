package com.shiprule.admin;

import com.shiprule.audit.outbox.OutboxOperationsService;
import com.shiprule.review.ManualReviewService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice(basePackages = "com.shiprule.admin")
public class AdminModelAdvice {

    private final ManualReviewService manualReviewService;
    private final OutboxOperationsService outboxOperationsService;

    public AdminModelAdvice(
            ManualReviewService manualReviewService,
            OutboxOperationsService outboxOperationsService
    ) {
        this.manualReviewService = manualReviewService;
        this.outboxOperationsService = outboxOperationsService;
    }

    @ModelAttribute("pendingReviewCount")
    public long pendingReviewCount(HttpServletRequest request) {
        if (request != null && !"GET".equalsIgnoreCase(request.getMethod())) {
            return 0L;
        }
        return manualReviewService.countPending();
    }

    @ModelAttribute("failedOutboxCount")
    public long failedOutboxCount(HttpServletRequest request) {
        if (request != null && !"GET".equalsIgnoreCase(request.getMethod())) {
            return 0L;
        }
        return outboxOperationsService.countFailed();
    }
}
