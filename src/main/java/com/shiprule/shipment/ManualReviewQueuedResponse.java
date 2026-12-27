package com.shiprule.shipment;

public record ManualReviewQueuedResponse(
        Long reviewId,
        String status,
        String reason,
        String correlationId
) {
}
