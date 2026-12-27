package com.shiprule.shipment;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class ShipmentValidator {

    private static final Pattern ZIP_PATTERN = Pattern.compile("^[0-9]{5}(-[0-9]{4})?$");

    private static final Set<String> VALID_US_STATES = Set.of(
            "AL", "AK", "AZ", "AR", "CA", "CO", "CT", "DE", "DC", "FL",
            "GA", "HI", "ID", "IL", "IN", "IA", "KS", "KY", "LA", "ME",
            "MD", "MA", "MI", "MN", "MS", "MO", "MT", "NE", "NV", "NH",
            "NJ", "NM", "NY", "NC", "ND", "OH", "OK", "OR", "PA", "RI",
            "SC", "SD", "TN", "TX", "UT", "VT", "VA", "WA", "WV", "WI",
            "WY", "PR", "VI", "GU", "AS", "MP"
    );

    private final double confidenceThreshold;

    public ShipmentValidator(
            @Value("${shiprule.ai.confidence-threshold:0.85}") double confidenceThreshold
    ) {
        if (!Double.isFinite(confidenceThreshold) || confidenceThreshold < 0.0 || confidenceThreshold > 1.0) {
            throw new IllegalArgumentException("shiprule.ai.confidence-threshold must be finite and within [0.0, 1.0].");
        }
        this.confidenceThreshold = confidenceThreshold;
    }

    public Optional<ValidationFailure> validate(NormalizedShipment shipment) {
        if (shipment == null) {
            return Optional.of(new ValidationFailure("EMPTY_OUTPUT", "AI returned an empty normalization payload."));
        }
        if (shipment.confidence() == null || shipment.needsHumanReview() == null) {
            return Optional.of(new ValidationFailure(
                    "MISSING_VALIDATION_METADATA",
                    "AI omitted required confidence or needsHumanReview metadata."
            ));
        }
        double confidence = shipment.confidence();
        if (!Double.isFinite(confidence) || confidence < 0.0 || confidence > 1.0) {
            return Optional.of(new ValidationFailure(
                    "INVALID_CONFIDENCE",
                    "AI returned an out-of-range confidence score."
            ));
        }
        if (Boolean.TRUE.equals(shipment.needsHumanReview())) {
            return Optional.of(new ValidationFailure(
                    "MODEL_FLAGGED_REVIEW",
                    "AI flagged the shipment as requiring human review."
            ));
        }
        if (confidence < confidenceThreshold) {
            return Optional.of(new ValidationFailure(
                    "LOW_CONFIDENCE",
                    String.format(Locale.ROOT, "AI confidence %.2f is below threshold %.2f.",
                            confidence, confidenceThreshold)
            ));
        }
        if (isBlank(shipment.recipientName())
                || isBlank(shipment.streetAddress())
                || isBlank(shipment.city())
                || isBlank(shipment.customsDescription())) {
            return Optional.of(new ValidationFailure(
                    "MISSING_REQUIRED_FIELDS",
                    "Normalized shipment is missing required recipient, address, city, or customs fields."
            ));
        }
        String state = shipment.state() == null ? "" : shipment.state().trim().toUpperCase(Locale.ROOT);
        if (!VALID_US_STATES.contains(state)) {
            return Optional.of(new ValidationFailure(
                    "INVALID_STATE",
                    "Normalized state code is not a valid 2-letter US state or territory."
            ));
        }
        String postalCode = shipment.postalCode() == null ? "" : shipment.postalCode().trim();
        if (!ZIP_PATTERN.matcher(postalCode).matches()) {
            return Optional.of(new ValidationFailure(
                    "INVALID_POSTAL_CODE",
                    "Normalized postalCode does not match 5-digit ZIP or ZIP+4 syntax."
            ));
        }
        return Optional.empty();
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    public record ValidationFailure(String category, String reason) {
    }
}
