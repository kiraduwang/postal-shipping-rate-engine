package com.shiprule.pricing;

import io.swagger.v3.oas.annotations.media.Schema;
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

        @Schema(example = "16", description = "Package weight in whole ounces")
        @NotNull(message = "weightOz is required")
        @Positive(message = "weightOz must be at least 1 ounce")
        Integer weightOz,

        @Schema(example = "10001", description = "5-digit US ZIP or ZIP+4 origin code")
        @NotBlank(message = "originZip is required")
        @Pattern(regexp = "^[0-9]{5}(-[0-9]{4})?$", message = "originZip must match 5-digit ZIP or ZIP+4 format")
        String originZip,

        @Schema(example = "90001", description = "5-digit US ZIP or ZIP+4 destination code")
        @NotBlank(message = "destinationZip is required")
        @Pattern(regexp = "^[0-9]{5}(-[0-9]{4})?$", message = "destinationZip must match 5-digit ZIP or ZIP+4 format")
        String destinationZip
) {
}
