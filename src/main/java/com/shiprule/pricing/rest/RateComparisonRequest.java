package com.shiprule.pricing.rest;

import com.shiprule.config.DomainConstraints;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record RateComparisonRequest(
        @Schema(example = "02108", description = "5-digit US ZIP or ZIP+4 origin code")
        @NotBlank(message = "originZip is required")
        @Pattern(regexp = "^[0-9]{5}(-[0-9]{4})?$", message = "originZip must match 5-digit ZIP or ZIP+4 format")
        String originZip,

        @Schema(example = "90001", description = "5-digit US ZIP or ZIP+4 destination code")
        @NotBlank(message = "destinationZip is required")
        @Pattern(regexp = "^[0-9]{5}(-[0-9]{4})?$", message = "destinationZip must match 5-digit ZIP or ZIP+4 format")
        String destinationZip,

        @Schema(example = "32", description = "Actual package weight in whole ounces")
        @NotNull(message = "weightOz is required")
        @Positive(message = "weightOz must be at least 1 ounce")
        @Max(value = DomainConstraints.MAX_WEIGHT_OZ, message = "weightOz exceeds supported bounds")
        Integer weightOz,

        @Schema(example = "24", description = "Optional package length in whole inches")
        @Min(value = 1, message = "lengthIn must be at least 1 inch")
        @Max(value = DomainConstraints.MAX_DIMENSION_IN, message = "lengthIn exceeds maximum allowed dimension")
        Integer lengthIn,

        @Schema(example = "18", description = "Optional package width in whole inches")
        @Min(value = 1, message = "widthIn must be at least 1 inch")
        @Max(value = DomainConstraints.MAX_DIMENSION_IN, message = "widthIn exceeds maximum allowed dimension")
        Integer widthIn,

        @Schema(example = "12", description = "Optional package height in whole inches")
        @Min(value = 1, message = "heightIn must be at least 1 inch")
        @Max(value = DomainConstraints.MAX_DIMENSION_IN, message = "heightIn exceeds maximum allowed dimension")
        Integer heightIn,

        @Schema(example = "Two cotton t-shirts and a spare lithium-ion battery",
                description = "Optional declared contents for deterministic policy screening (no AI call, no audit write)")
        @Size(max = 1000, message = "contentsDescription must be at most 1000 characters")
        String contentsDescription
) {
}
