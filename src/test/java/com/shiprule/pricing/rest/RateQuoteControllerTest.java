package com.shiprule.pricing.rest;

import com.shiprule.config.DevSecurityConfig;
import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import com.shiprule.error.GlobalExceptionHandler;
import com.shiprule.observability.CorrelationIdContext;
import com.shiprule.observability.CorrelationIdFilter;
import com.shiprule.pricing.PricingService;
import com.shiprule.pricing.QuoteResponse;
import com.shiprule.review.ManualReviewService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = RateQuoteController.class)
@Import({DevSecurityConfig.class, GlobalExceptionHandler.class, CorrelationIdFilter.class})
@ActiveProfiles("dev")
class RateQuoteControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PricingService pricingService;

    @MockitoBean
    private ManualReviewService manualReviewService;

    @Test
    void returnsItemizedQuoteAndEchoesCorrelationId() throws Exception {
        UUID quoteId = UUID.fromString("11111111-2222-3333-4444-555555555555");
        when(pricingService.calculateQuote(any())).thenReturn(new QuoteResponse(
                quoteId, "GROUND_ADVANTAGE", 16, 8, 500L, 400L, 350L, 1250L, "USD", 2L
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
                .andExpect(jsonPath("$.postalZone").value(8))
                .andExpect(jsonPath("$.totalCents").value(1250))
                .andExpect(jsonPath("$.ruleVersion").value(2));
    }

    @Test
    void returnsRfc9457ProblemDetailOnInvalidZip() throws Exception {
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
                .andExpect(jsonPath("$.fieldErrors.originZip").exists())
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
    }

    @Test
    void rejectsFractionalWeightInsteadOfTruncating() throws Exception {
        mockMvc.perform(post("/api/v1/rates/quote")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "serviceCode": "GROUND_ADVANTAGE",
                                  "weightOz": 16.9,
                                  "originZip": "02108",
                                  "destinationZip": "90001"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
    }

    @Test
    void returnsUnprocessableEntityProblemDetailForInactiveService() throws Exception {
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
