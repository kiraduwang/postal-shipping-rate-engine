package com.shiprule.shipment;

public record NormalizedShipment(
        String recipientName,
        String streetAddress,
        String city,
        String state,
        String postalCode,
        String customsDescription,
        Double confidence,
        Boolean needsHumanReview
) {
}
