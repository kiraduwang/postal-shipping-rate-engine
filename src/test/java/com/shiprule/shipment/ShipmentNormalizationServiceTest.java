package com.shiprule.shipment;

import com.shiprule.review.ManualReview;
import com.shiprule.review.ManualReviewService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ShipmentNormalizationServiceTest {

    @Mock
    private ShipmentNormalizer shipmentNormalizer;

    @Mock
    private ManualReviewService manualReviewService;

    private ShipmentNormalizationService service;

    @BeforeEach
    void setUp() {
        ShipmentValidator validator = new ShipmentValidator(0.85);
        service = new ShipmentNormalizationService(shipmentNormalizer, validator, manualReviewService);
    }

    @Test
    void returnsNormalizedShipmentWhenConfidenceAndDeterministicValidationPass() {
        when(shipmentNormalizer.normalize(anyString())).thenReturn(new NormalizedShipment(
                "Jane Doe", "123 Oak St", "Boston", "ma", "02108", "Cotton shirts", 0.95, false
        ));

        var outcome = service.normalize(new ShipmentNormalizeRequest("Jane Doe 123 Oak St Boston MA 02108"));

        assertThat(outcome).isInstanceOf(ShipmentNormalizationService.NormalizationOutcome.Normalized.class);
        var normalized = ((ShipmentNormalizationService.NormalizationOutcome.Normalized) outcome).response();
        assertThat(normalized.status()).isEqualTo("NORMALIZED");
        assertThat(normalized.shipment().state()).isEqualTo("MA");
        assertThat(normalized.shipment().postalCode()).isEqualTo("02108");
        verify(manualReviewService, never()).queueForReview(any(), any(), any(), any());
    }

    @Test
    void routesLowConfidenceResultToManualReviewQueue() {
        when(shipmentNormalizer.normalize(anyString())).thenReturn(new NormalizedShipment(
                "Jane Doe", "123 Oak St", "Boston", "MA", "02108", "Cotton shirts", 0.72, false
        ));
        ManualReview queued = buildReview(42L, "AI confidence 0.72 is below threshold 0.85.");
        when(manualReviewService.queueForReview(anyString(), anyString(), eq(0.72), eq("LOW_CONFIDENCE")))
                .thenReturn(queued);

        var outcome = service.normalize(new ShipmentNormalizeRequest("messy shipment text"));

        assertThat(outcome).isInstanceOf(ShipmentNormalizationService.NormalizationOutcome.QueuedForReview.class);
        var response = ((ShipmentNormalizationService.NormalizationOutcome.QueuedForReview) outcome).response();
        assertThat(response.reviewId()).isEqualTo(42L);
        assertThat(response.status()).isEqualTo("QUEUED_FOR_MANUAL_REVIEW");
    }

    @Test
    void routesHighConfidenceInvalidStateToManualReviewQueue() {
        when(shipmentNormalizer.normalize(anyString())).thenReturn(new NormalizedShipment(
                "Jane Doe", "123 Oak St", "Atlantis", "ZZ", "02108", "Cotton shirts", 0.99, false
        ));
        ManualReview queued = buildReview(43L, "Normalized state code is not a valid 2-letter US state or territory.");
        when(manualReviewService.queueForReview(anyString(), anyString(), eq(0.99), eq("INVALID_STATE")))
                .thenReturn(queued);

        var outcome = service.normalize(new ShipmentNormalizeRequest("Jane Doe 123 Oak St Atlantis ZZ 02108"));

        assertThat(outcome).isInstanceOf(ShipmentNormalizationService.NormalizationOutcome.QueuedForReview.class);
        verify(manualReviewService).queueForReview(anyString(), anyString(), eq(0.99), eq("INVALID_STATE"));
    }

    @Test
    void routesAiExceptionOrMissingKeyToManualReviewInsteadOfThrowing500() {
        when(shipmentNormalizer.normalize(anyString()))
                .thenThrow(new AiUnavailableException("AI provider credentials are not configured."));
        ManualReview queued = buildReview(44L, "AI provider credentials are not configured.");
        when(manualReviewService.queueForReview(anyString(), anyString(), isNull(), eq("AI_UNAVAILABLE")))
                .thenReturn(queued);

        var outcome = service.normalize(new ShipmentNormalizeRequest("raw payload"));

        assertThat(outcome).isInstanceOf(ShipmentNormalizationService.NormalizationOutcome.QueuedForReview.class);
        var response = ((ShipmentNormalizationService.NormalizationOutcome.QueuedForReview) outcome).response();
        assertThat(response.reviewId()).isEqualTo(44L);
    }

    @Test
    void routesProviderTimeoutOrRuntimeExceptionToManualReviewInsteadOfThrowing500() {
        when(shipmentNormalizer.normalize(anyString()))
                .thenThrow(new RuntimeException("Read timed out"));
        ManualReview queued = buildReview(45L, "AI provider error or timeout during normalization.");
        when(manualReviewService.queueForReview(anyString(), anyString(), isNull(), eq("AI_PROVIDER_ERROR")))
                .thenReturn(queued);

        var outcome = service.normalize(new ShipmentNormalizeRequest("raw payload"));

        assertThat(outcome).isInstanceOf(ShipmentNormalizationService.NormalizationOutcome.QueuedForReview.class);
        verify(manualReviewService).queueForReview(anyString(), anyString(), isNull(), eq("AI_PROVIDER_ERROR"));
    }

    @Test
    void routesMissingValidationMetadataToManualReviewQueue() {
        when(shipmentNormalizer.normalize(anyString())).thenReturn(new NormalizedShipment(
                "Jane Doe", "123 Oak St", "Boston", "MA", "02108", "Cotton shirts", 0.99, null
        ));
        ManualReview queued = buildReview(46L, "AI omitted required confidence or needsHumanReview metadata.");
        when(manualReviewService.queueForReview(anyString(), anyString(), eq(0.99), eq("MISSING_VALIDATION_METADATA")))
                .thenReturn(queued);

        var outcome = service.normalize(new ShipmentNormalizeRequest("raw payload"));

        assertThat(outcome).isInstanceOf(ShipmentNormalizationService.NormalizationOutcome.QueuedForReview.class);
        verify(manualReviewService).queueForReview(anyString(), anyString(), eq(0.99), eq("MISSING_VALIDATION_METADATA"));
    }

    private ManualReview buildReview(Long id, String reason) {
        ManualReview review = new ManualReview();
        review.setId(id);
        review.setReason(reason);
        return review;
    }
}
