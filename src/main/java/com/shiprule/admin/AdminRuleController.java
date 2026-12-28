package com.shiprule.admin;

import com.shiprule.error.DomainException;
import com.shiprule.rules.RateRule;
import com.shiprule.rules.RateRuleForm;
import com.shiprule.rules.RateRuleService;
import com.shiprule.rules.RateRuleSimulationService;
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

import java.util.List;

@Controller
@RequestMapping("/admin/rules")
public class AdminRuleController {

    private final RateRuleService rateRuleService;
    private final RateRuleSimulationService simulationService;

    public AdminRuleController(
            RateRuleService rateRuleService,
            RateRuleSimulationService simulationService
    ) {
        this.rateRuleService = rateRuleService;
        this.simulationService = simulationService;
    }

    @GetMapping
    public String showRules(Model model) {
        populateRulesModel(model);
        return "admin/rules";
    }

    @PostMapping("/{id}/simulate")
    public String simulateRule(
            @PathVariable Long id,
            @Valid @ModelAttribute RateRuleForm form,
            BindingResult bindingResult,
            Model model
    ) {
        populateRulesModel(model);
        model.addAttribute("simulatedRuleId", id);
        model.addAttribute("simulatedForm", form);
        if (bindingResult.hasErrors()) {
            model.addAttribute("errorMessage", firstFieldError(bindingResult));
            return "admin/rules";
        }
        try {
            RateRuleSimulationService.SimulationResult simulation = simulationService.simulate(id, form);
            model.addAttribute("simulation", simulation);
        } catch (DomainException ex) {
            model.addAttribute("errorMessage", ex.getMessage());
        }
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
            redirectAttributes.addFlashAttribute("errorMessage", firstFieldError(bindingResult));
            return "redirect:/admin/rules";
        }

        try {
            RateRuleService.RuleUpdateResult result = rateRuleService.updateRuleWithChangeStatus(id, form);
            if (result.changed()) {
                redirectAttributes.addFlashAttribute(
                        "successMessage",
                        "Updated " + result.rule().getServiceCode()
                                + " (now version v" + result.rule().getVersion() + ")."
                );
            } else {
                redirectAttributes.addFlashAttribute(
                        "successMessage",
                        "No changes detected for " + result.rule().getServiceCode()
                                + " (remains version v" + result.rule().getVersion() + "; no audit event emitted)."
                );
            }
        } catch (DomainException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
        }
        return "redirect:/admin/rules";
    }

    private void populateRulesModel(Model model) {
        List<RateRule> rules = rateRuleService.listAll();
        long activeCount = rules.stream().filter(RateRule::isActive).count();
        long inactiveCount = rules.size() - activeCount;
        long airEligibleCount = rules.stream().filter(r -> r.isActive() && r.isRequiresAirEligibility()).count();
        long dimEnabledCount = rules.stream().filter(r -> r.isActive() && r.isDimensionalEnabled()).count();

        model.addAttribute("activeNav", "rules");
        model.addAttribute("rules", rules);
        model.addAttribute("activeRuleCount", activeCount);
        model.addAttribute("inactiveRuleCount", inactiveCount);
        model.addAttribute("airEligibleRuleCount", airEligibleCount);
        model.addAttribute("dimEnabledRuleCount", dimEnabledCount);
    }

    private String firstFieldError(BindingResult bindingResult) {
        return bindingResult.getFieldErrors().stream()
                .findFirst()
                .map(err -> err.getField() + ": " + err.getDefaultMessage())
                .orElse("Invalid rate rule values submitted.");
    }
}
