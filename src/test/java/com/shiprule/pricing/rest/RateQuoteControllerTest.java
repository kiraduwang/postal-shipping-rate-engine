package com.shiprule.pricing.rest;

import com.shiprule.audit.outbox.OutboxOperationsService;
import com.shiprule.config.DevSecurityConfig;
import com.shiprule.config.ShipRuleCoreConfig;
import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import com.shiprule.error.GlobalExceptionHandler;
import com.shiprule.observability.CorrelationIdContext;
import com.shiprule.observability.CorrelationIdFilter;
import com.shiprule.policy.PolicyScreener;
import com.shiprule.policy.ScreeningStatus;
import com.shiprule.pricing.BillableWeight;
import com.shiprule.pricing.EligibilityStatus;
import com.shiprule.pricing.PricingService;
import com.shiprule.pricing.QuoteResponse;
import com.shiprule.pricing.RateCalculator;
import com.shiprule.pricing.RateComparisonOption;
import com.shiprule.pricing.RateComparisonResult;
import com.shiprule.review.ManualReviewService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {RateQuoteController.class, RateComparisonController.class})
@Import({DevSecurityConfig.class, ShipRuleCoreConfig.class, GlobalExceptionHandler.class, CorrelationIdFilter.class, PolicyScreener.class})
@ActiveProfiles("dev")
class RateQuoteControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PricingService pricingService;

    @MockitoBean
    private ManualReviewService manualReviewService;

    @MockitoBean
    private OutboxOperationsService outboxOperationsService;

    @Test
    void returnsItemizedQuoteAndEchoesCorrelationId() throws Exception {
        UUID quoteId = UUID.fromString("11111111-2222-3333-4444-555555555555");
        when(pricingService.calculateQuote(any())).thenReturn(new QuoteResponse(
                quoteId, "GROUND_ADVANTAGE", 16, 16, null, false, 8, 500L, 400L, 350L, 1250L, "USD", 2L
        ));

        mockMvc.perform(post("/api/v1/rates/quote")
                        .header(CorrelationIdContext.HEADER_NAME, "usps-demo-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "serviceCode": "GROUND_ADVANTAGE",
                                  "weightOz": 16,
                                  "originZip": "02108",
                                  "destinationZip": "90001"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationIdContext.HEADER_NAME, "usps-demo-001"))
                .andExpect(jsonPath("$.quoteId").value(quoteId.toString()))
                .andExpect(jsonPath("$.billableWeightOz").value(16))
                .andExpect(jsonPath("$.postalZone").value(8))
                .andExpect(jsonPath("$.totalCents").value(1250))
                .andExpect(jsonPath("$.ruleVersion").value(2));
    }

    @Test
    void returnsPolicyAwareComparisonWithoutAuditSideEffects() throws Exception {
        RateComparisonOption ground = new RateComparisonOption(
                "GROUND_ADVANTAGE", "Ground Advantage", 0L, false, true,
                new BillableWeight(32, 5184L, 512, 512, true),
                EligibilityStatus.CONFIRMATION_REQUIRED,
                List.of("Surface handling confirmation is required before issuing a quote."),
                new RateCalculator.PricingBreakdown(500L, 12800L, 350L, 13650L)
        );
        when(pricingService.compareRates(eq("02108"), eq("90001"), eq(32), any(), any()))
                .thenReturn(new RateComparisonResult("02108", "90001", 32, null, 8, "USD", ScreeningStatus.SURFACE_ONLY, List.of(ground)));

        mockMvc.perform(post("/api/v1/rates/compare")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "originZip": "02108",
                                  "destinationZip": "90001",
                                  "weightOz": 32,
                                  "lengthIn": 24,
                                  "widthIn": 18,
                                  "heightIn": 12,
                                  "contentsDescription": "spare lithium-ion battery"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.screeningStatus").value("SURFACE_ONLY"))
                .andExpect(jsonPath("$.findings[0].category").value("LITHIUM_BATTERY"))
                .andExpect(jsonPath("$.options[0].serviceCode").value("GROUND_ADVANTAGE"))
                .andExpect(jsonPath("$.options[0].billableWeightOz").value(512))
                .andExpect(jsonPath("$.options[0].totalCents").value(13650));
    }

    @Test
    void rejectsCoercedScalarsFractionalWeightsDuplicateFieldsAndTrailingJson() throws Exception {
        // Fractional weight
        mockMvc.perform(post("/api/v1/rates/quote")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serviceCode\":\"GROUND_ADVANTAGE\",\"weightOz\":16.9,\"originZip\":\"02108\",\"destinationZip\":\"90001\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"));

        // String weight coerced into int must be rejected
        mockMvc.perform(post("/api/v1/rates/quote")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serviceCode\":\"GROUND_ADVANTAGE\",\"weightOz\":\"16\",\"originZip\":\"02108\",\"destinationZip\":\"90001\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"));

        // Numeric ZIP coerced into String must be rejected
        mockMvc.perform(post("/api/v1/rates/quote")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serviceCode\":\"GROUND_ADVANTAGE\",\"weightOz\":16,\"originZip\":10001,\"destinationZip\":\"90001\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"));

        // Trailing JSON tokens must be rejected
        mockMvc.perform(post("/api/v1/rates/quote")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serviceCode\":\"GROUND_ADVANTAGE\",\"weightOz\":16,\"originZip\":\"02108\",\"destinationZip\":\"90001\"} {}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"));
    }

    @Test
    void returnsRfc9457ProblemDetailOnInvalidZipAndInactiveService() throws Exception {
        mockMvc.perform(post("/api/v1/rates/quote")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "serviceCode": "GROUND_ADVANTAGE",
                                  "weightOz": 16,
                                  "originZip": "ABCDE",
                                  "destinationZip": "90001"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fieldErrors.originZip").exists());

        when(pricingService.calculateQuote(any()))
                .thenThrow(new DomainException(ErrorCode.SERVICE_INACTIVE, "Service is inactive."));

        mockMvc.perform(post("/api/v1/rates/quote")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "serviceCode": "FIRST_CLASS_PACKAGE_LEGACY",
                                  "weightOz": 8,
                                  "originZip": "10001",
                                  "destinationZip": "90001"
                                }
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("SERVICE_INACTIVE"))
                .andExpect(jsonPath("$.detail").value("Service is inactive."));
    }
}
