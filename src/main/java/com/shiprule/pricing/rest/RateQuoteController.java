package com.shiprule.pricing.rest;

import com.shiprule.pricing.PricingService;
import com.shiprule.pricing.QuoteRequest;
import com.shiprule.pricing.QuoteResponse;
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
@Tag(name = "Shipping Rates", description = "Zone-aware shipping rate quotes shared with the legacy SOAP interface")
public class RateQuoteController {

    private final PricingService pricingService;

    public RateQuoteController(PricingService pricingService) {
        this.pricingService = pricingService;
    }

    @PostMapping("/quote")
    @Operation(
            summary = "Calculate an itemized shipping rate quote",
            description = "Computes an explainable quote using active database rate rules and ZIP3 postal zones, and records a durable audit snapshot."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Quote calculated successfully"),
            @ApiResponse(responseCode = "400", description = "Malformed request or invalid ZIP/weight",
                    content = @Content(schema = @Schema(implementation = ProblemDetail.class))),
            @ApiResponse(responseCode = "404", description = "Unknown shipping service code",
                    content = @Content(schema = @Schema(implementation = ProblemDetail.class))),
            @ApiResponse(responseCode = "422", description = "Inactive service, weight limit exceeded, or unsupported ZIP3 route",
                    content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    })
    public ResponseEntity<QuoteResponse> quote(@Valid @RequestBody QuoteRequest request) {
        return ResponseEntity.ok(pricingService.calculateQuote(request));
    }
}
