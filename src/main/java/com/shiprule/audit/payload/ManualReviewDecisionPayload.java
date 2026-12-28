package com.shiprule.audit.payload;

public record ManualReviewDecisionPayload(
        Long reviewId,
        String status,
        String reviewedBy,
        boolean hasReviewNotes,
        Long version
) {
}
