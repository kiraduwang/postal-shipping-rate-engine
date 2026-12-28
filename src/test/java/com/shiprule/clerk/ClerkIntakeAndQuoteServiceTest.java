package com.shiprule.clerk;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import com.shiprule.policy.PolicyScreener;
import com.shiprule.policy.PolicyScreeningResult;
import com.shiprule.pricing.PricingService;
import com.shiprule.pricing.QuoteRequest;
import com.shiprule.pricing.QuoteResponse;
import com.shiprule.pricing.RateComparisonResult;
import com.shiprule.review.ManualReview;
import com.shiprule.review.ManualReviewService;
import com.shiprule.shipment.AiUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClerkIntakeAndQuoteServiceTest {

    @Mock
    private ClerkIntakeExtractor clerkIntakeExtractor;

    @Mock
    private PricingService pricingService;

    @Mock
    private ManualReviewService manualReviewService;

    private PolicyScreener policyScreener;
    private ClerkIntakeService intakeService;
    private ClerkQuoteService quoteService;

    @BeforeEach
    void setUp() {
        policyScreener = new PolicyScreener();
        intakeService = new ClerkIntakeService(
                clerkIntakeExtractor,
                new DeterministicIntakeParser(),
                policyScreener,
                pricingService,
                0.85
        );
        quoteService = new ClerkQuoteService(
                policyScreener,
                pricingService,
                manualReviewService,
                new ObjectMapper()
        );
    }

    @Test
    void offlineFallbackParsesExplicitFieldsRunsComparisonAndDoesNotAutoQueueReview() {
        when(clerkIntakeExtractor.extract(anyString()))
                .thenThrow(new AiUnavailableException("AI provider credentials are not configured."));
        when(pricingService.compareRates(eq("02108"), eq("90001"), eq(32), any()))
                .thenReturn(new RateComparisonResult("02108", "90001", 32, 8, "USD", List.of()));

        ClerkIntakeForm form = new ClerkIntakeForm();
        form.setRawIntakeText("2 lb box from Boston 02108 to Los Angeles CA 90001 - spare lithium-ion battery");

        ClerkIntakeService.ClerkAnalysisResult result = intakeService.analyze(form);

        assertThat(result.aiStatus()).isEqualTo(ClerkIntakeService.AiStatus.UNAVAILABLE);
        assertThat(result.form().getOriginZip()).isEqualTo("02108");
        assertThat(result.form().getDestinationZip()).isEqualTo("90001");
        assertThat(result.form().getWeightOz()).isEqualTo(32);
        assertThat(result.screening().surfaceOnly()).isTrue();
        assertThat(result.comparison()).isNotNull();
        verify(manualReviewService, never()).queueForReview(any(), any(), any(), any());
    }

    @Test
    void lowConfidenceExtractionRequiresExplicitVerificationAtIssuance() {
        when(clerkIntakeExtractor.extract(anyString())).thenReturn(new ClerkExtraction(
                "02108", "90001", 32, "Cotton shirts", 0.40, true
        ));
        when(pricingService.compareRates(eq("02108"), eq("90001"), eq(32), any()))
                .thenReturn(new RateComparisonResult("02108", "90001", 32, 8, "USD", List.of()));

        ClerkIntakeForm form = new ClerkIntakeForm();
        form.setRawIntakeText("Low confidence extraction input");
        ClerkIntakeService.ClerkAnalysisResult analysis = intakeService.analyze(form);
        assertThat(analysis.requiresClerkVerification()).isTrue();

        ClerkPreviewSnapshot preview = new ClerkPreviewSnapshot(
                "tok-low",
                form.getRawIntakeText(),
                "02108",
                "90001",
                32,
                8,
                "Cotton shirts",
                true,
                0.40,
                ClerkIntakeService.AiStatus.LOW_CONFIDENCE,
                Map.of("GROUND_ADVANTAGE", 0L),
                Map.of("GROUND_ADVANTAGE", 1650L),
                Instant.now().plusSeconds(300)
        );

        assertThatThrownBy(() -> quoteService.issueQuote(preview, "GROUND_ADVANTAGE", false, false))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(ErrorCode.CONFIRMATION_REQUIRED);
        verify(pricingService, never()).issuePolicyCheckedQuote(any(), anyLong(), anyInt(), anyLong(), any(), anyBoolean());
    }

    @Test
    void rejectsExpiredPreviewAndForgedServiceCodeOnQuoteIssuance() {
        ClerkPreviewSnapshot expired = new ClerkPreviewSnapshot(
                "tok-expired",
                "2 lb box",
                "02108",
                "90001",
                32,
                8,
                "Cotton shirts",
                false,
                null,
                ClerkIntakeService.AiStatus.SKIPPED,
                Map.of("GROUND_ADVANTAGE", 0L),
                Map.of("GROUND_ADVANTAGE", 1650L),
                Instant.now().minusSeconds(1)
        );
        assertThatThrownBy(() -> quoteService.issueQuote(expired, "GROUND_ADVANTAGE", false, true))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(ErrorCode.STALE_VERSION);

        ClerkPreviewSnapshot valid = new ClerkPreviewSnapshot(
                "tok-1",
                "2 lb box",
                "02108",
                "90001",
                32,
                8,
                "Cotton shirts",
                false,
                null,
                ClerkIntakeService.AiStatus.SKIPPED,
                Map.of("GROUND_ADVANTAGE", 0L),
                Map.of("GROUND_ADVANTAGE", 1650L),
                Instant.now().plusSeconds(300)
        );
        assertThatThrownBy(() -> quoteService.issueQuote(valid, "FORGED_SERVICE", false, true))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    @Test
    void delegatesIssuanceWithAuthoritativeScreeningAndVerifiesSerializableSessionObjects() throws Exception {
        ClerkPreviewSnapshot preview = new ClerkPreviewSnapshot(
                "tok-2",
                "2 lb box with spare lithium battery",
                "02108",
                "90001",
                32,
                8,
                "Cotton shirts",
                false,
                null,
                ClerkIntakeService.AiStatus.SKIPPED,
                Map.of("GROUND_ADVANTAGE", 2L),
                Map.of("GROUND_ADVANTAGE", 1650L),
                Instant.now().plusSeconds(300)
        );
        QuoteResponse quote = new QuoteResponse(
                UUID.randomUUID(), "GROUND_ADVANTAGE", 32, 8, 500L, 800L, 350L, 1650L, "USD", 2L
        );
        when(pricingService.issuePolicyCheckedQuote(
                eq(new QuoteRequest("GROUND_ADVANTAGE", 32, "02108", "90001")),
                eq(2L),
                eq(8),
                eq(1650L),
                any(PolicyScreeningResult.class),
                eq(true)
        )).thenReturn(quote);

        ClerkQuoteService.IssuedQuoteReceipt receipt = quoteService.issueQuote(preview, "GROUND_ADVANTAGE", true, true);
        assertThat(receipt.quote()).isEqualTo(quote);

        // Verify both session-stored objects survive Java serialization cleanly
        assertThat(roundTripSerialize(preview)).isEqualTo(preview);
        assertThat(roundTripSerialize(receipt)).isEqualTo(receipt);
    }

    @Test
    void explicitReviewSubmissionPreservesBothRawAndConflictingHazardousContents() {
        ClerkPreviewSnapshot snapshot = new ClerkPreviewSnapshot(
                "tok-rev",
                "Two cotton shirts",
                "02108",
                "90001",
                32,
                8,
                "Gasoline",
                false,
                0.50,
                ClerkIntakeService.AiStatus.LOW_CONFIDENCE,
                Map.of(),
                Map.of(),
                Instant.now().plusSeconds(300)
        );
        ManualReview review = new ManualReview();
        review.setId(99L);
        when(manualReviewService.queueForReview(anyString(), anyString(), eq(0.50), eq("CLERK_PROHIBITED_HAZMAT")))
                .thenReturn(review);

        ManualReview saved = quoteService.submitManualReview(snapshot);
        assertThat(saved.getId()).isEqualTo(99L);

        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(manualReviewService).queueForReview(
                payloadCaptor.capture(), anyString(), eq(0.50), eq("CLERK_PROHIBITED_HAZMAT")
        );
        assertThat(payloadCaptor.getValue())
                .contains("Two cotton shirts")
                .contains("Gasoline")
                .contains("POLICY_PROHIBITED_HAZMAT");
    }

    @SuppressWarnings("unchecked")
    private <T> T roundTripSerialize(T obj) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ObjectOutputStream oos = new ObjectOutputStream(bos)) {
            oos.writeObject(obj);
        }
        try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(bos.toByteArray()))) {
            return (T) ois.readObject();
        }
    }
}
