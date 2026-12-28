package com.shiprule.pricing;

import com.shiprule.config.DomainConstraints;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record QuoteRequest(
        @Schema(example = "GROUND_ADVANTAGE", description = "Shipping service code")
        @NotBlank(message = "serviceCode is required")
        @Size(max = 64, message = "serviceCode must be at most 64 characters")
        String serviceCode,

        @Schema(example = "16", description = "Actual package weight in whole ounces")
        @NotNull(message = "weightOz is required")
        @Positive(message = "weightOz must be at least 1 ounce")
        Integer weightOz,

        @Schema(example = "02108", description = "5-digit US ZIP or ZIP+4 origin code")
        @NotBlank(message = "originZip is required")
        @Pattern(regexp = "^[0-9]{5}(-[0-9]{4})?$", message = "originZip must match 5-digit ZIP or ZIP+4 format")
        String originZip,

        @Schema(example = "90001", description = "5-digit US ZIP or ZIP+4 destination code")
        @NotBlank(message = "destinationZip is required")
        @Pattern(regexp = "^[0-9]{5}(-[0-9]{4})?$", message = "destinationZip must match 5-digit ZIP or ZIP+4 format")
        String destinationZip,

        @Schema(example = "24", description = "Optional package length in whole inches (supply all three dimensions together)")
        @Min(value = 1, message = "lengthIn must be at least 1 inch")
        @Max(value = DomainConstraints.MAX_DIMENSION_IN, message = "lengthIn exceeds maximum allowed dimension")
        Integer lengthIn,

        @Schema(example = "18", description = "Optional package width in whole inches (supply all three dimensions together)")
        @Min(value = 1, message = "widthIn must be at least 1 inch")
        @Max(value = DomainConstraints.MAX_DIMENSION_IN, message = "widthIn exceeds maximum allowed dimension")
        Integer widthIn,

        @Schema(example = "12", description = "Optional package height in whole inches (supply all three dimensions together)")
        @Min(value = 1, message = "heightIn must be at least 1 inch")
        @Max(value = DomainConstraints.MAX_DIMENSION_IN, message = "heightIn exceeds maximum allowed dimension")
        Integer heightIn
) {
    public QuoteRequest(String serviceCode, Integer weightOz, String originZip, String destinationZip) {
        this(serviceCode, weightOz, originZip, destinationZip, null, null, null);
    }
}
