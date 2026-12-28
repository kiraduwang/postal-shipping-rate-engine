package com.shiprule.admin;

import com.shiprule.audit.AuditEventType;
import com.shiprule.audit.AuditLog;
import com.shiprule.audit.AuditLogRepository;
import com.shiprule.config.DomainConstraints;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
@RequestMapping("/admin/audit")
public class AdminAuditController {

    private static final int PAGE_SIZE = 25;

    private final AuditLogRepository auditLogRepository;

    public AdminAuditController(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    @GetMapping
    public String showAuditLog(
            @RequestParam(name = "eventType", required = false) String eventType,
            @RequestParam(name = "correlationId", required = false) String correlationId,
            @RequestParam(name = "page", defaultValue = "0") int page,
            Model model
    ) {
        int safePage = Math.max(0, Math.min(page, DomainConstraints.MAX_ADMIN_PAGE));
        String trimmedType = eventType == null ? "" : eventType.trim();
        String trimmedCorr = correlationId == null ? "" : correlationId.trim();

        PageRequest pageable = PageRequest.of(safePage, PAGE_SIZE);
        Page<AuditLog> auditPage;
        if (!trimmedType.isEmpty() && !trimmedCorr.isEmpty()) {
            auditPage = auditLogRepository.findByEventTypeAndCorrelationIdOrderByCreatedAtDescIdDesc(
                    trimmedType, trimmedCorr, pageable);
        } else if (!trimmedType.isEmpty()) {
            auditPage = auditLogRepository.findByEventTypeOrderByCreatedAtDescIdDesc(trimmedType, pageable);
        } else if (!trimmedCorr.isEmpty()) {
            auditPage = auditLogRepository.findByCorrelationIdOrderByCreatedAtDescIdDesc(trimmedCorr, pageable);
        } else {
            auditPage = auditLogRepository.findAllByOrderByCreatedAtDescIdDesc(pageable);
        }

        model.addAttribute("activeNav", "audit");
        model.addAttribute("auditPage", auditPage);
        model.addAttribute("selectedEventType", trimmedType);
        model.addAttribute("correlationIdFilter", trimmedCorr);
        model.addAttribute("eventTypes", AuditEventType.values());
        return "admin/audit";
    }
}
