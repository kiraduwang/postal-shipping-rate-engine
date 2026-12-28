package com.shiprule.admin;

import com.shiprule.error.DomainException;
import com.shiprule.rules.RateRuleForm;
import com.shiprule.rules.RateRuleService;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/admin/rules")
public class AdminRuleController {

    private final RateRuleService rateRuleService;

    public AdminRuleController(RateRuleService rateRuleService) {
        this.rateRuleService = rateRuleService;
    }

    @GetMapping
    public String showRules(Model model) {
        var rules = rateRuleService.listAll();
        long activeCount = rules.stream().filter(r -> r.isActive()).count();
        long inactiveCount = rules.size() - activeCount;
        long airEligibleCount = rules.stream().filter(r -> r.isActive() && r.isRequiresAirEligibility()).count();

        model.addAttribute("activeNav", "rules");
        model.addAttribute("rules", rules);
        model.addAttribute("activeRuleCount", activeCount);
        model.addAttribute("inactiveRuleCount", inactiveCount);
        model.addAttribute("airEligibleRuleCount", airEligibleCount);
        return "admin/rules";
    }

    @PostMapping("/{id}")
    public String updateRule(
            @PathVariable Long id,
            @Valid @ModelAttribute RateRuleForm form,
            BindingResult bindingResult,
            RedirectAttributes redirectAttributes
    ) {
        if (bindingResult.hasErrors()) {
            String message = bindingResult.getFieldErrors().stream()
                    .findFirst()
                    .map(err -> err.getField() + ": " + err.getDefaultMessage())
                    .orElse("Invalid rate rule values submitted.");
            redirectAttributes.addFlashAttribute("errorMessage", message);
            return "redirect:/admin/rules";
        }

        try {
            var updated = rateRuleService.updateRule(id, form);
            redirectAttributes.addFlashAttribute(
                    "successMessage",
                    "Updated " + updated.getServiceCode() + " (now version " + updated.getVersion() + ")."
            );
        } catch (DomainException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
        }
        return "redirect:/admin/rules";
    }
}
