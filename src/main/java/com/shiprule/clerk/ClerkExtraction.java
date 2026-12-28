package com.shiprule.clerk;

public record ClerkExtraction(
        String originZip,
        String destinationZip,
        Integer weightOz,
        String contentsDescription,
        Double confidence,
        Boolean needsHumanReview
) {
}
