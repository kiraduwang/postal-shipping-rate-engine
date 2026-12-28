package com.shiprule.audit.payload;

public record ManualReviewQueuedPayload(
        Long reviewId,
        String status,
        String reasonCategory,
        String reason,
        Double confidenceScore,
        int payloadLength,
        String payloadSha256
) {
}
