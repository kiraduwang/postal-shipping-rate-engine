package com.shiprule.shipment;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ShipmentNormalizeRequest(
        @Schema(
                example = "Ship to Jane Doe, 123 Oak St Apt 4B, Boston MA 02108 - 2 cotton t-shirts gift",
                description = "Unstructured recipient address and customs text to normalize"
        )
        @NotBlank(message = "rawText is required")
        @Size(max = 4000, message = "rawText must be at most 4000 characters")
        String rawText
) {
}
