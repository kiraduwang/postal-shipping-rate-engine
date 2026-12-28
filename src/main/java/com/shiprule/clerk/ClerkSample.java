package com.shiprule.clerk;

import java.util.Locale;
import java.util.Optional;

public enum ClerkSample {
    STANDARD(
            "standard",
            "Standard Domestic (Boston -> LA, 2 lb)",
            "Standard 2 lb package from Boston 02108 to Jane Doe, 123 Oak St Apt 4B, Los Angeles CA 90001 - two cotton t-shirts",
            "02108",
            "90001",
            32,
            "Two cotton t-shirts"
    ),
    LITHIUM(
            "lithium",
            "Lithium Battery Restriction (Air Blocked)",
            "Priority 2 lb box from Boston 02108 to Jane Doe, 123 Oak St Apt 4B, Los Angeles CA 90001 - 2 cotton t-shirts and a spare lithium-ion battery",
            "02108",
            "90001",
            32,
            "2 cotton t-shirts and a spare lithium-ion battery"
    ),
    AMBIGUOUS(
            "ambiguous",
            "Incomplete / Ambiguous (Manual Review)",
            "From Boston 02108 to Alex Rivera somewhere in California - possibly contains spare lithium cells, weight unclear",
            "02108",
            "",
            null,
            "Possibly contains spare lithium cells"
    );

    private final String param;
    private final String label;
    private final String rawText;
    private final String originZip;
    private final String destinationZip;
    private final Integer weightOz;
    private final String contentsDescription;

    ClerkSample(
            String param,
            String label,
            String rawText,
            String originZip,
            String destinationZip,
            Integer weightOz,
            String contentsDescription
    ) {
        this.param = param;
        this.label = label;
        this.rawText = rawText;
        this.originZip = originZip;
        this.destinationZip = destinationZip;
        this.weightOz = weightOz;
        this.contentsDescription = contentsDescription;
    }

    public static Optional<ClerkSample> fromParam(String candidate) {
        if (candidate == null || candidate.isBlank()) {
            return Optional.empty();
        }
        String normalized = candidate.trim().toLowerCase(Locale.ROOT);
        for (ClerkSample sample : values()) {
            if (sample.param.equals(normalized)) {
                return Optional.of(sample);
            }
        }
        return Optional.empty();
    }

    public String param() {
        return param;
    }

    public String label() {
        return label;
    }

    public ClerkIntakeForm toForm() {
        ClerkIntakeForm form = new ClerkIntakeForm();
        form.setRawIntakeText(rawText);
        form.setOriginZip(originZip);
        form.setDestinationZip(destinationZip);
        form.setWeightOz(weightOz);
        form.setContentsDescription(contentsDescription);
        return form;
    }
}
