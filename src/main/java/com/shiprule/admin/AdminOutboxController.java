package com.shiprule.admin;

import com.shiprule.audit.outbox.OutboxEvent;
import com.shiprule.audit.outbox.OutboxOperationsService;
import com.shiprule.audit.outbox.OutboxReplayForm;
import com.shiprule.audit.outbox.OutboxStatus;
import com.shiprule.config.DomainConstraints;
import com.shiprule.error.DomainException;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.UUID;

@Controller
@RequestMapping("/admin/outbox")
public class AdminOutboxController {

    private static final int PAGE_SIZE = 20;

    private final OutboxOperationsService outboxOperationsService;

    public AdminOutboxController(OutboxOperationsService outboxOperationsService) {
        this.outboxOperationsService = outboxOperationsService;
    }

    @GetMapping
    public String showMonitor(
            @RequestParam(name = "status", required = false) OutboxStatus status,
            @RequestParam(name = "page", defaultValue = "0") int page,
            Model model
    ) {
        int safePage = Math.max(0, Math.min(page, DomainConstraints.MAX_ADMIN_PAGE));
        Page<OutboxEvent> eventPage = outboxOperationsService.listEvents(status, PageRequest.of(safePage, PAGE_SIZE));

        model.addAttribute("activeNav", "outbox");
        model.addAttribute("summary", outboxOperationsService.getSummary());
        model.addAttribute("eventPage", eventPage);
        model.addAttribute("selectedStatus", status);
        model.addAttribute("statuses", OutboxStatus.values());
        return "admin/outbox";
    }

    @PostMapping("/{eventId}/replay")
    public String replayFailedEvent(
            @PathVariable UUID eventId,
            @RequestParam(name = "status", required = false) OutboxStatus status,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @Valid @ModelAttribute OutboxReplayForm form,
            BindingResult bindingResult,
            RedirectAttributes redirectAttributes
    ) {
        int safePage = Math.max(0, Math.min(page, DomainConstraints.MAX_ADMIN_PAGE));
        if (status != null) {
            redirectAttributes.addAttribute("status", status.name());
        }
        if (safePage > 0) {
            redirectAttributes.addAttribute("page", safePage);
        }

        if (bindingResult.hasErrors()) {
            String message = bindingResult.getFieldErrors().stream()
                    .findFirst()
                    .map(err -> err.getDefaultMessage())
                    .orElse("Operational replay reason is required.");
            redirectAttributes.addFlashAttribute("errorMessage", message);
            return "redirect:/admin/outbox";
        }

        try {
            OutboxEvent replayed = outboxOperationsService.replayFailedEvent(eventId, form.getReason());
            redirectAttributes.addFlashAttribute(
                    "successMessage",
                    "Requeued failed outbox event " + replayed.getEventId()
                            + " (replay #" + replayed.getReplayCount() + ") for Kafka delivery."
            );
        } catch (DomainException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
        }
        return "redirect:/admin/outbox";
    }
}
