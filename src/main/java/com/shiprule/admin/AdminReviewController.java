package com.shiprule.admin;

import com.shiprule.config.DomainConstraints;
import com.shiprule.error.DomainException;
import com.shiprule.review.ManualReview;
import com.shiprule.review.ManualReviewService;
import com.shiprule.review.ReviewDecisionForm;
import com.shiprule.review.ReviewStatus;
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

@Controller
@RequestMapping("/admin/reviews")
public class AdminReviewController {

    private static final int PAGE_SIZE = 20;

    private final ManualReviewService manualReviewService;

    public AdminReviewController(ManualReviewService manualReviewService) {
        this.manualReviewService = manualReviewService;
    }

    @GetMapping
    public String showReviews(
            @RequestParam(name = "status", required = false) ReviewStatus status,
            @RequestParam(name = "page", defaultValue = "0") int page,
            Model model
    ) {
        int safePage = Math.max(0, Math.min(page, DomainConstraints.MAX_ADMIN_PAGE));
        Page<ManualReview> reviewPage = manualReviewService.listReviews(status, PageRequest.of(safePage, PAGE_SIZE));

        model.addAttribute("activeNav", "reviews");
        model.addAttribute("reviewPage", reviewPage);
        model.addAttribute("selectedStatus", status);
        model.addAttribute("statuses", ReviewStatus.values());
        return "admin/reviews";
    }

    @PostMapping("/{id}/decision")
    public String resolveReview(
            @PathVariable Long id,
            @RequestParam(name = "status", required = false) ReviewStatus statusFilter,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @Valid @ModelAttribute ReviewDecisionForm form,
            BindingResult bindingResult,
            RedirectAttributes redirectAttributes
    ) {
        int safePage = Math.max(0, Math.min(page, DomainConstraints.MAX_ADMIN_PAGE));
        if (statusFilter != null) {
            redirectAttributes.addAttribute("status", statusFilter.name());
        }
        if (safePage > 0) {
            redirectAttributes.addAttribute("page", safePage);
        }

        if (bindingResult.hasErrors()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Invalid review decision submission.");
            return "redirect:/admin/reviews";
        }
        try {
            ManualReview resolved = manualReviewService.resolveReview(id, form);
            redirectAttributes.addFlashAttribute(
                    "successMessage",
                    "Review #" + resolved.getId() + " marked " + resolved.getStatus() + "."
            );
        } catch (DomainException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
        }
        return "redirect:/admin/reviews";
    }
}
