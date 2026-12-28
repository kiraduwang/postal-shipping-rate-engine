package com.shiprule.clerk;

import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import com.shiprule.pricing.PackageDimensions;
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

    @ModelAttribute("activeNav")
    public String activeNav() {
        return "clerk";
    }

    @ModelAttribute("samples")
    public ClerkSample[] samples() {
        return ClerkSample.values();
    }

    @GetMapping
    public String showWorkbench(
            @RequestParam(name = "sample", required = false) String sampleParam,
            HttpSession session,
            Model model
    ) {
        ClerkSample sample = ClerkSample.fromParam(sampleParam).orElse(null);
        if (sample != null) {
            ClerkIntakeForm presetForm = sample.toForm();
            ClerkIntakeService.ClerkAnalysisResult analysis = clerkIntakeService.compareOnly(presetForm);
            populateAnalysisModel(model, session, analysis, sample.key());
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
        if (bindingResult.hasErrors()) {
            model.addAttribute("errorMessage", firstFieldError(bindingResult));
            return "clerk/index";
        }
        ClerkIntakeService.ClerkAnalysisResult analysis = clerkIntakeService.analyze(form);
        populateAnalysisModel(model, session, analysis, null);
        return "clerk/index";
    }

    @PostMapping("/compare")
    public String compareRates(
            @Valid @ModelAttribute("intakeForm") ClerkIntakeForm form,
            BindingResult bindingResult,
            HttpSession session,
            Model model
    ) {
        if (bindingResult.hasErrors()) {
            model.addAttribute("errorMessage", firstFieldError(bindingResult));
            return "clerk/index";
        }
        ClerkIntakeService.ClerkAnalysisResult analysis = clerkIntakeService.compareOnly(form);
        populateAnalysisModel(model, session, analysis, null);
        return "clerk/index";
    }

    @PostMapping("/quote")
    public String issueQuote(
            @RequestParam(name = "previewToken", required = false) String previewToken,
            @RequestParam(name = "serviceCode", required = false) String serviceCode,
            @RequestParam(name = "surfaceHandlingConfirmed", defaultValue = "false") boolean surfaceHandlingConfirmed,
            @RequestParam(name = "shipmentDetailsConfirmed", defaultValue = "false") boolean shipmentDetailsConfirmed,
            HttpSession session,
            Model model,
            RedirectAttributes redirectAttributes
    ) {
        ClerkSessionPreviewStore.PreviewReservation reservation =
                previewStore.reserve(session, previewToken).orElse(null);

        if (reservation == null) {
            redirectAttributes.addFlashAttribute(
                    "errorMessage",
                    "Preview session expired, already used, or currently being processed. Run Analyze or Compare Rates again."
            );
            return "redirect:/clerk";
        }

        try {
            ClerkQuoteService.IssuedQuoteReceipt receipt = clerkQuoteService.issueQuote(
                    reservation.snapshot(), serviceCode, surfaceHandlingConfirmed, shipmentDetailsConfirmed
            );
            previewStore.complete(session, reservation);
            redirectAttributes.addFlashAttribute("issuedReceipt", receipt);
            redirectAttributes.addFlashAttribute(
                    "successMessage",
                    "Issued ShipRule Quote " + receipt.quote().quoteId() + " for " + receipt.quote().serviceCode() + "."
            );
            return "redirect:/clerk";
        } catch (DomainException ex) {
            if (isRecoverablePreviewError(ex.getErrorCode())) {
                previewStore.release(session, reservation);
                restoreImmutablePreviewModel(model, reservation.snapshot(), ex.getMessage());
                return "clerk/index";
            }
            previewStore.complete(session, reservation);
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
            return "redirect:/clerk";
        } catch (RuntimeException ex) {
            previewStore.release(session, reservation);
            throw ex;
        }
    }

    @PostMapping("/review")
    public String submitManualReview(
            @RequestParam(name = "analysisToken", required = false) String analysisToken,
            HttpSession session,
            Model model,
            RedirectAttributes redirectAttributes
    ) {
        ClerkSessionPreviewStore.PreviewReservation reservation =
                previewStore.reserve(session, analysisToken).orElse(null);

        if (reservation == null) {
            redirectAttributes.addFlashAttribute(
                    "errorMessage",
                    "Analysis session expired, already submitted, or currently being processed. Run Analyze or Compare Rates again."
            );
            return "redirect:/clerk";
        }

        try {
            ManualReview review = clerkQuoteService.submitManualReview(reservation.snapshot());
            previewStore.complete(session, reservation);
            redirectAttributes.addFlashAttribute("submittedReviewId", review.getId());
            redirectAttributes.addFlashAttribute("submittedReviewCorrelationId", review.getCorrelationId());
            redirectAttributes.addFlashAttribute(
                    "successMessage",
                    "Routed shipment intake to Manual Review Queue as item #" + review.getId() + "."
            );
            return "redirect:/clerk";
        } catch (DomainException ex) {
            if (isRecoverablePreviewError(ex.getErrorCode())) {
                previewStore.release(session, reservation);
                restoreImmutablePreviewModel(model, reservation.snapshot(), ex.getMessage());
                return "clerk/index";
            }
            previewStore.complete(session, reservation);
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
            return "redirect:/clerk";
        } catch (RuntimeException ex) {
            previewStore.release(session, reservation);
            throw ex;
        }
    }

    private boolean isRecoverablePreviewError(ErrorCode code) {
        return code == ErrorCode.CONFIRMATION_REQUIRED
                || code == ErrorCode.INVALID_REQUEST
                || code == ErrorCode.POLICY_RESTRICTED;
    }

    /**
     * Restores the exact immutable previewed rates, AI status, notes, and active sample associated
     * with the preserved token without re-querying live pricing (H1 & L1).
     */
    private void restoreImmutablePreviewModel(
            Model model,
            ClerkPreviewSnapshot snapshot,
            String errorMessage
    ) {
        ClerkIntakeService.ClerkAnalysisResult preserved = snapshot.toPreservedAnalysisResult();
        model.addAttribute("intakeForm", preserved.form());
        model.addAttribute("analysis", preserved);
        model.addAttribute("analysisToken", snapshot.token());
        if (snapshot.hasRateComparison()) {
            model.addAttribute("previewToken", snapshot.token());
        }
        if (snapshot.activeSample() != null) {
            model.addAttribute("activeSample", snapshot.activeSample());
        }
        model.addAttribute("errorMessage", errorMessage);
    }

    private void populateAnalysisModel(
            Model model,
            HttpSession session,
            ClerkIntakeService.ClerkAnalysisResult analysis,
            String activeSample
    ) {
        model.addAttribute("intakeForm", analysis.form());
        model.addAttribute("analysis", analysis);
        if (activeSample != null) {
            model.addAttribute("activeSample", activeSample);
        }

        Map<String, ClerkPreviewSnapshot.PreviewedRate> previewedRates = new LinkedHashMap<>();
        Integer postalZone = null;
        PackageDimensions dimensions = null;
        if (analysis.comparison() != null) {
            postalZone = analysis.comparison().postalZone();
            dimensions = analysis.comparison().dimensions();
            for (RateComparisonOption option : analysis.comparison().options()) {
                if (option.breakdown() != null) {
                    previewedRates.put(option.serviceCode(), new ClerkPreviewSnapshot.PreviewedRate(
                            option.ruleVersion(),
                            option.billableWeight().billableWeightOz(),
                            option.billableWeight().dimensionalWeightOz(),
                            option.billableWeight().dimensionalPricingApplied(),
                            option.breakdown().totalCents()
                    ));
                }
            }
        } else {
            try {
                dimensions = PackageDimensions.fromNullable(
                        analysis.form().getLengthIn(),
                        analysis.form().getWidthIn(),
                        analysis.form().getHeightIn()
                );
            } catch (DomainException ignored) {
                dimensions = null;
            }
        }

        ClerkPreviewSnapshot snapshot = previewStore.store(
                session,
                analysis,
                dimensions,
                postalZone,
                previewedRates,
                activeSample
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
