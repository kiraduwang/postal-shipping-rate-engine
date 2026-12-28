package com.shiprule.pricing.rest;

import com.shiprule.policy.PolicyScreener;
import com.shiprule.policy.PolicyScreeningResult;
import com.shiprule.pricing.PackageDimensions;
import com.shiprule.pricing.PricingService;
import com.shiprule.pricing.RateComparisonResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/rates")
@Tag(name = "Shipping Rates", description = "Zone-aware shipping rate quotes and side-effect-free comparisons")
public class RateComparisonController {

    private final PricingService pricingService;
    private final PolicyScreener policyScreener;

    public RateComparisonController(PricingService pricingService, PolicyScreener policyScreener) {
        this.pricingService = pricingService;
        this.policyScreener = policyScreener;
    }

    @PostMapping("/compare")
    @Operation(
            summary = "Compare all active shipping services side-by-side",
            description = "Side-effect-free comparison across active domestic services with optional dimensional-weight calculation and deterministic policy screening. Never invokes AI or emits quote audit events."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Rates compared successfully"),
            @ApiResponse(responseCode = "400", description = "Malformed request, invalid ZIP/weight, or partial dimensions",
                    content = @Content(schema = @Schema(implementation = ProblemDetail.class))),
            @ApiResponse(responseCode = "422", description = "Unsupported ZIP3 corridor or arithmetic overflow",
                    content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    })
    public ResponseEntity<RateComparisonResponse> compare(@Valid @RequestBody RateComparisonRequest request) {
        PackageDimensions dimensions = PackageDimensions.fromNullable(
                request.lengthIn(), request.widthIn(), request.heightIn()
        );
        PolicyScreeningResult screening = policyScreener.screen(null, request.contentsDescription());
        RateComparisonResult comparison = pricingService.compareRates(
                request.originZip(),
                request.destinationZip(),
                request.weightOz(),
                dimensions,
                screening
        );
        return ResponseEntity.ok(RateComparisonResponse.from(comparison, screening));
    }
}
