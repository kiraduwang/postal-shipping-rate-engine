package com.shiprule.shipment;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/shipments")
@Tag(name = "Shipment Normalization", description = "Bounded Spring AI normalization with deterministic validation and manual review fallback")
public class ShipmentController {

    private final ShipmentNormalizationService normalizationService;

    public ShipmentController(ShipmentNormalizationService normalizationService) {
        this.normalizationService = normalizationService;
    }

    @PostMapping("/normalize")
    @Operation(
            summary = "Normalize unstructured shipment and customs text",
            description = "Extracts structured shipment fields when AI is enabled and passes deterministic validation; otherwise persists to the manual review queue and returns 202 Accepted."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Shipment normalized with high confidence and validated",
                    content = @Content(schema = @Schema(implementation = ShipmentNormalizeResponse.class))),
            @ApiResponse(responseCode = "202", description = "Routed to manual review queue (low confidence, validation failure, or AI unavailable)",
                    content = @Content(schema = @Schema(implementation = ManualReviewQueuedResponse.class))),
            @ApiResponse(responseCode = "400", description = "Blank or oversized request text",
                    content = @Content(schema = @Schema(implementation = ProblemDetail.class))),
            @ApiResponse(responseCode = "503", description = "Database unavailable while persisting manual review fallback",
                    content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    })
    public ResponseEntity<?> normalize(@Valid @RequestBody ShipmentNormalizeRequest request) {
        ShipmentNormalizationService.NormalizationOutcome outcome = normalizationService.normalize(request);
        if (outcome instanceof ShipmentNormalizationService.NormalizationOutcome.Normalized normalized) {
            return ResponseEntity.ok(normalized.response());
        }
        ShipmentNormalizationService.NormalizationOutcome.QueuedForReview queued =
                (ShipmentNormalizationService.NormalizationOutcome.QueuedForReview) outcome;
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(queued.response());
    }
}
