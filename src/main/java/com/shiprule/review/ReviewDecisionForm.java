package com.shiprule.review;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public class ReviewDecisionForm {

    @NotNull(message = "Decision is required")
    private ReviewStatus decision;

    @Size(max = 500, message = "Review notes must be at most 500 characters")
    private String reviewNotes;

    @NotNull(message = "Version is required for optimistic locking")
    private Long version;

    public ReviewStatus getDecision() {
        return decision;
    }

    public void setDecision(ReviewStatus decision) {
        this.decision = decision;
    }

    public String getReviewNotes() {
        return reviewNotes;
    }

    public void setReviewNotes(String reviewNotes) {
        this.reviewNotes = reviewNotes;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }
}
