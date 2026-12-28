package com.shiprule.clerk;

import com.shiprule.shipment.AiUnavailableException;

public class UnavailableClerkIntakeExtractor implements ClerkIntakeExtractor {

    private final String reason;

    public UnavailableClerkIntakeExtractor(String reason) {
        this.reason = reason;
    }

    @Override
    public ClerkExtraction extract(String rawIntakeText) {
        throw new AiUnavailableException(reason);
    }
}
