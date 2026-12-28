package com.shiprule.policy;

public enum PolicySeverity {
    ADVISORY(1),
    SURFACE_ONLY(2),
    REVIEW_REQUIRED(3),
    PROHIBITED(4);

    private final int rank;

    PolicySeverity(int rank) {
        this.rank = rank;
    }

    public int rank() {
        return rank;
    }
}
