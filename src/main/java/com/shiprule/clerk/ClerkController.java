package com.shiprule.clerk;

import com.shiprule.error.DomainException;
import com.shiprule.pricing.RateComparisonOption;
import com.shiprule.review.ManualReview;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.LinkedHashMap;
import java.util.Map;

@Controller
@RequestMapping("/clerk")
public class ClerkController {

    private final ClerkIntakeService clerkIntakeService;
    private final ClerkQuoteService clerkQuoteService;
    private final ClerkSessionPreviewStore previewStore;

    public ClerkController(
            ClerkIntakeService clerkIntakeService,
            ClerkQuoteService clerkQuoteService,
            ClerkSessionPreviewStore previewStore
    ) {
        this.clerkIntakeService = clerkIntakeService;
        this.clerkQuoteService = clerkQuoteService;
        this.previewStore = previewStore;
    }

    @GetMapping
    public String showWorkbench(
            @RequestParam(name = "sample", required = false) String sampleParam,
            HttpSession session,
            Model model
    ) {
        model.addAttribute("activeNav", "clerk");
        model.addAttribute("samples", ClerkSample.values());

        ClerkSample sample = ClerkSample.fromParam(sampleParam).orElse(null);
        if (sample != null) {
            ClerkIntakeForm presetForm = sample.toForm();
            ClerkIntakeService.ClerkAnalysisResult analysis = clerkIntakeService.compareOnly(presetForm);
            populateAnalysisModel(model, session, analysis);
            model.addAttribute("activeSample", sample.param());
            return "clerk/index";
        }

        if (!model.containsAttribute("intakeForm")) {
            model.addAttribute("intakeForm", new ClerkIntakeForm());
        }
        return "clerk/index";
    }

    @PostMapping("/analyze")
    public String analyzeShipment(
            @Valid @ModelAttribute("intakeForm") ClerkIntakeForm form,
            BindingResult bindingResult,
            HttpSession session,
            Model model
    ) {
        model.addAttribute("activeNav", "clerk");
        model.addAttribute("samples", ClerkSample.values());
        if (bindingResult.hasErrors()) {
            model.addAttribute("errorMessage", firstFieldError(bindingResult));
            return "clerk/index";
        }
        ClerkIntakeService.ClerkAnalysisResult analysis = clerkIntakeService.analyze(form);
        populateAnalysisModel(model, session, analysis);
        return "clerk/index";
    }

    @PostMapping("/compare")
    public String compareRates(
            @Valid @ModelAttribute("intakeForm") ClerkIntakeForm form,
            BindingResult bindingResult,
            HttpSession session,
            Model model
    ) {
        model.addAttribute("activeNav", "clerk");
        model.addAttribute("samples", ClerkSample.values());
        if (bindingResult.hasErrors()) {
            model.addAttribute("errorMessage", firstFieldError(bindingResult));
            return "clerk/index";
        }
        ClerkIntakeService.ClerkAnalysisResult analysis = clerkIntakeService.compareOnly(form);
        populateAnalysisModel(model, session, analysis);
        return "clerk/index";
    }

    @PostMapping("/quote")
    public String issueQuote(
            @RequestParam(name = "previewToken", required = false) String previewToken,
            @RequestParam(name = "serviceCode", required = false) String serviceCode,
            @RequestParam(name = "surfaceHandlingConfirmed", defaultValue = "false") boolean surfaceHandlingConfirmed,
            @RequestParam(name = "shipmentDetailsConfirmed", defaultValue = "false") boolean shipmentDetailsConfirmed,
            HttpSession session,
            RedirectAttributes redirectAttributes
    ) {
        ClerkPreviewSnapshot preview = previewStore.consume(session, previewToken).orElse(null);
        try {
            ClerkQuoteService.IssuedQuoteReceipt receipt = clerkQuoteService.issueQuote(
                    preview, serviceCode, surfaceHandlingConfirmed, shipmentDetailsConfirmed
            );
            redirectAttributes.addFlashAttribute("issuedReceipt", receipt);
            redirectAttributes.addFlashAttribute(
                    "successMessage",
                    "Issued ShipRule Quote " + receipt.quote().quoteId() + " for " + receipt.quote().serviceCode() + "."
            );
        } catch (DomainException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
        }
        return "redirect:/clerk";
    }

    @PostMapping("/review")
    public String submitManualReview(
            @RequestParam(name = "analysisToken", required = false) String analysisToken,
            HttpSession session,
            RedirectAttributes redirectAttributes
    ) {
        ClerkPreviewSnapshot snapshot = previewStore.consume(session, analysisToken).orElse(null);
        try {
            ManualReview review = clerkQuoteService.submitManualReview(snapshot);
            redirectAttributes.addFlashAttribute("submittedReviewId", review.getId());
            redirectAttributes.addFlashAttribute("submittedReviewCorrelationId", review.getCorrelationId());
            redirectAttributes.addFlashAttribute(
                    "successMessage",
                    "Routed shipment intake to Manual Review Queue as item #" + review.getId() + "."
            );
        } catch (DomainException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
        }
        return "redirect:/clerk";
    }

    private void populateAnalysisModel(
            Model model,
            HttpSession session,
            ClerkIntakeService.ClerkAnalysisResult analysis
    ) {
        model.addAttribute("intakeForm", analysis.form());
        model.addAttribute("analysis", analysis);

        Map<String, Long> versions = new LinkedHashMap<>();
        Map<String, Long> totals = new LinkedHashMap<>();
        Integer postalZone = null;
        if (analysis.comparison() != null) {
            postalZone = analysis.comparison().postalZone();
            for (RateComparisonOption option : analysis.comparison().options()) {
                versions.put(option.serviceCode(), option.ruleVersion());
                if (option.breakdown() != null) {
                    totals.put(option.serviceCode(), option.breakdown().totalCents());
                }
            }
        }

        // Always store a server-owned analysis snapshot (even for incomplete shipments)
        // so both Quote Issuance and Manual Review rely strictly on server-trusted data.
        ClerkPreviewSnapshot snapshot = previewStore.store(
                session,
                analysis.form().getRawIntakeText(),
                analysis.form().getOriginZip(),
                analysis.form().getDestinationZip(),
                analysis.form().getWeightOz(),
                postalZone,
                analysis.form().getContentsDescription(),
                analysis.requiresClerkVerification(),
                analysis.aiConfidence(),
                analysis.aiStatus(),
                versions,
                totals
        );
        model.addAttribute("analysisToken", snapshot.token());
        if (snapshot.hasRateComparison()) {
            model.addAttribute("previewToken", snapshot.token());
        }
    }

    private String firstFieldError(BindingResult bindingResult) {
        return bindingResult.getFieldErrors().stream()
                .findFirst()
                .map(err -> err.getField() + ": " + err.getDefaultMessage())
                .orElse("Please correct the highlighted shipment fields.");
    }
}
