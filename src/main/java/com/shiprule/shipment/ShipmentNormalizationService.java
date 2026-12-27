package com.shiprule.shipment;

import com.shiprule.observability.CorrelationIdContext;
import com.shiprule.review.ManualReview;
import com.shiprule.review.ManualReviewService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Optional;

@Service
public class ShipmentNormalizationService {

    private static final Logger log = LoggerFactory.getLogger(ShipmentNormalizationService.class);

    private final ShipmentNormalizer shipmentNormalizer;
    private final ShipmentValidator shipmentValidator;
    private final ManualReviewService manualReviewService;

    public ShipmentNormalizationService(
            ShipmentNormalizer shipmentNormalizer,
            ShipmentValidator shipmentValidator,
            ManualReviewService manualReviewService
    ) {
        this.shipmentNormalizer = shipmentNormalizer;
        this.shipmentValidator = shipmentValidator;
        this.manualReviewService = manualReviewService;
    }

    /**
     * Intentionally non-transactional so external AI calls never hold open a database connection.
     * Fallback persistence runs in its own short transaction inside ManualReviewService.
     */
    public NormalizationOutcome normalize(ShipmentNormalizeRequest request) {
        String rawText = request.rawText().trim();
        String correlationId = CorrelationIdContext.currentOrGenerate();

        NormalizedShipment candidate;
        try {
            candidate = shipmentNormalizer.normalize(rawText);
        } catch (AiUnavailableException ex) {
            log.info("AI normalization unavailable; routing to manual review: {}", ex.getMessage());
            ManualReview review = manualReviewService.queueForReview(
                    rawText,
                    ex.getMessage(),
                    null,
                    "AI_UNAVAILABLE"
            );
            return new NormalizationOutcome.QueuedForReview(new ManualReviewQueuedResponse(
                    review.getId(),
                    "QUEUED_FOR_MANUAL_REVIEW",
                    review.getReason(),
                    correlationId
            ));
        } catch (Exception ex) {
            log.warn("AI normalization call failed ({}); routing to manual review", ex.getClass().getSimpleName());
            ManualReview review = manualReviewService.queueForReview(
                    rawText,
                    "AI provider error or timeout during normalization.",
                    null,
                    "AI_PROVIDER_ERROR"
            );
            return new NormalizationOutcome.QueuedForReview(new ManualReviewQueuedResponse(
                    review.getId(),
                    "QUEUED_FOR_MANUAL_REVIEW",
                    review.getReason(),
                    correlationId
            ));
        }

        Optional<ShipmentValidator.ValidationFailure> validationFailure = shipmentValidator.validate(candidate);
        if (validationFailure.isPresent()) {
            ShipmentValidator.ValidationFailure failure = validationFailure.get();
            Double confidence = candidate == null
                    || candidate.confidence() == null
                    || !Double.isFinite(candidate.confidence())
                    ? null
                    : candidate.confidence();
            ManualReview review = manualReviewService.queueForReview(
                    rawText,
                    failure.reason(),
                    confidence,
                    failure.category()
            );
            return new NormalizationOutcome.QueuedForReview(new ManualReviewQueuedResponse(
                    review.getId(),
                    "QUEUED_FOR_MANUAL_REVIEW",
                    review.getReason(),
                    correlationId
            ));
        }

        NormalizedShipment sanitized = new NormalizedShipment(
                candidate.recipientName().trim(),
                candidate.streetAddress().trim(),
                candidate.city().trim(),
                candidate.state().trim().toUpperCase(Locale.ROOT),
                candidate.postalCode().trim(),
                candidate.customsDescription().trim(),
                candidate.confidence(),
                false
        );

        return new NormalizationOutcome.Normalized(new ShipmentNormalizeResponse(
                "NORMALIZED",
                sanitized,
                correlationId
        ));
    }

    public sealed interface NormalizationOutcome permits NormalizationOutcome.Normalized, NormalizationOutcome.QueuedForReview {

        record Normalized(ShipmentNormalizeResponse response) implements NormalizationOutcome {
        }

        record QueuedForReview(ManualReviewQueuedResponse response) implements NormalizationOutcome {
        }
    }
}
