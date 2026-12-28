package com.shiprule.pricing;

import com.shiprule.audit.AuditEventPublisher;
import com.shiprule.audit.AuditEventType;
import com.shiprule.audit.payload.QuoteIssuedPayload;
import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import com.shiprule.observability.ShipRuleMetrics;
import com.shiprule.policy.PolicyScreener;
import com.shiprule.policy.PolicyScreeningResult;
import com.shiprule.policy.ServiceEligibilityEvaluator;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PricingServiceTest {

    @Mock
    private RateLookupJdbcRepository rateLookupJdbcRepository;

    @Mock
    private PostalZoneJdbcRepository postalZoneJdbcRepository;

    @Mock
    private AuditEventPublisher auditEventPublisher;

    private PricingService pricingService;

    @BeforeEach
    void setUp() {
        PostalZoneService postalZoneService = new PostalZoneService(postalZoneJdbcRepository);
        BillableWeightCalculator billableWeightCalculator = new BillableWeightCalculator();
        RateCalculator rateCalculator = new RateCalculator();
        ServiceEligibilityEvaluator eligibilityEvaluator = new ServiceEligibilityEvaluator();
        ShipRuleMetrics metrics = new ShipRuleMetrics(new SimpleMeterRegistry());
        pricingService = new PricingService(
                rateLookupJdbcRepository,
                postalZoneService,
                billableWeightCalculator,
                rateCalculator,
                eligibilityEvaluator,
                auditEventPublisher,
                metrics
        );
    }

    @Test
    void calculatesItemizedQuotePreservingLeadingZeroZipAndEmitsTypedAuditSnapshot() {
        RateSnapshot rule = new RateSnapshot(
                1L, "GROUND_ADVANTAGE", "Ground Advantage",
                500, 25, 50, 1120, true, false, true, 166, 1728, 3L
        );
        when(rateLookupJdbcRepository.findByServiceCode("GROUND_ADVANTAGE")).thenReturn(Optional.of(rule));
        when(postalZoneJdbcRepository.findZone("021", "900")).thenReturn(Optional.of(8));

        QuoteRequest request = new QuoteRequest("ground_advantage", 16, "02108-1234", "90001");
        QuoteResponse response = pricingService.calculateQuote(request);

        assertThat(response.quoteId()).isNotNull();
        assertThat(response.serviceCode()).isEqualTo("GROUND_ADVANTAGE");
        assertThat(response.weightOz()).isEqualTo(16);
        assertThat(response.billableWeightOz()).isEqualTo(16);
        assertThat(response.dimensionalPricingApplied()).isFalse();
        assertThat(response.postalZone()).isEqualTo(8);
        assertThat(response.baseRateCents()).isEqualTo(500L);
        assertThat(response.weightChargeCents()).isEqualTo(400L);
        assertThat(response.zoneSurchargeCents()).isEqualTo(350L);
        assertThat(response.totalCents()).isEqualTo(1250L);
        assertThat(response.currency()).isEqualTo("USD");
        assertThat(response.ruleVersion()).isEqualTo(3L);

        ArgumentCaptor<QuoteIssuedPayload> payloadCaptor = ArgumentCaptor.forClass(QuoteIssuedPayload.class);
        verify(auditEventPublisher).enqueue(
                eq(AuditEventType.QUOTE_ISSUED),
                eq(response.quoteId().toString()),
                payloadCaptor.capture()
        );
        QuoteIssuedPayload auditPayload = payloadCaptor.getValue();
        assertThat(auditPayload.serviceCode()).isEqualTo("GROUND_ADVANTAGE");
        assertThat(auditPayload.ruleVersion()).isEqualTo(3L);
        assertThat(auditPayload.perOunceCents()).isEqualTo(25);
        assertThat(auditPayload.perZoneCents()).isEqualTo(50);
        assertThat(auditPayload.originZip3()).isEqualTo("021");
        assertThat(auditPayload.destinationZip3()).isEqualTo("900");
        assertThat(auditPayload.totalCents()).isEqualTo(1250L);
        assertThat(auditPayload.policyScreened()).isFalse();
    }

    @Test
    void calculatesDimensionalWeightQuoteForOversizedBox() {
        RateSnapshot rule = new RateSnapshot(
                1L, "GROUND_ADVANTAGE", "Ground Advantage",
                500, 25, 50, 1120, true, false, true, 166, 1728, 0L
        );
        when(rateLookupJdbcRepository.findByServiceCode("GROUND_ADVANTAGE")).thenReturn(Optional.of(rule));
        when(postalZoneJdbcRepository.findZone("021", "900")).thenReturn(Optional.of(8));

        // 24x18x12 = 5184 cu in -> ceil(5184/166) = 32 lb = 512 oz billable
        // 500 + 512*25 (12800) + 7*50 (350) = 13650
        QuoteResponse response = pricingService.calculateQuote(
                new QuoteRequest("GROUND_ADVANTAGE", 32, "02108", "90001", 24, 18, 12)
        );
        assertThat(response.weightOz()).isEqualTo(32);
        assertThat(response.billableWeightOz()).isEqualTo(512);
        assertThat(response.dimensionalWeightOz()).isEqualTo(512);
        assertThat(response.dimensionalPricingApplied()).isTrue();
        assertThat(response.totalCents()).isEqualTo(13650L);
    }

    @Test
    void appliesZeroZoneSurchargeForZoneOne() {
        RateSnapshot rule = new RateSnapshot(
                1L, "PRIORITY_MAIL", "Priority Mail",
                950, 45, 110, 1120, true, true, 1L
        );
        when(rateLookupJdbcRepository.findByServiceCode("PRIORITY_MAIL")).thenReturn(Optional.of(rule));
        when(postalZoneJdbcRepository.findZone("100", "100")).thenReturn(Optional.of(1));

        QuoteResponse response = pricingService.calculateQuote(
                new QuoteRequest("PRIORITY_MAIL", 10, "10001", "10019")
        );

        assertThat(response.postalZone()).isEqualTo(1);
        assertThat(response.zoneSurchargeCents()).isEqualTo(0L);
        assertThat(response.totalCents()).isEqualTo(1400L);
    }

    @Test
    void rejectsUnknownInactiveOverweightAndUncoveredRoutes() {
        when(postalZoneJdbcRepository.findZone("100", "900")).thenReturn(Optional.of(8));
        when(rateLookupJdbcRepository.findByServiceCode("UNKNOWN_SERVICE")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> pricingService.calculateQuote(
                new QuoteRequest("UNKNOWN_SERVICE", 8, "10001", "90001")))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(ErrorCode.SERVICE_NOT_FOUND);

        RateSnapshot inactive = new RateSnapshot(
                4L, "FIRST_CLASS_PACKAGE_LEGACY", "Retired",
                450, 20, 40, 256, false, true, 0L
        );
        when(rateLookupJdbcRepository.findByServiceCode("FIRST_CLASS_PACKAGE_LEGACY"))
                .thenReturn(Optional.of(inactive));
        assertThatThrownBy(() -> pricingService.calculateQuote(
                new QuoteRequest("FIRST_CLASS_PACKAGE_LEGACY", 8, "10001", "90001")))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(ErrorCode.SERVICE_INACTIVE);

        RateSnapshot lightRule = new RateSnapshot(
                1L, "GROUND_ADVANTAGE", "Ground Advantage",
                500, 25, 50, 70, true, false, 0L
        );
        when(rateLookupJdbcRepository.findByServiceCode("GROUND_ADVANTAGE")).thenReturn(Optional.of(lightRule));
        assertThatThrownBy(() -> pricingService.calculateQuote(
                new QuoteRequest("GROUND_ADVANTAGE", 71, "10001", "90001")))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(ErrorCode.WEIGHT_LIMIT_EXCEEDED);

        when(postalZoneJdbcRepository.findZone("995", "968")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> pricingService.calculateQuote(
                new QuoteRequest("GROUND_ADVANTAGE", 10, "99501", "96801")))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(ErrorCode.UNSUPPORTED_ROUTE);

        verify(auditEventPublisher, never()).enqueue(any(), any(), any());
    }

    @Test
    void comparesAllActiveRatesWithSingleLookupsIsolatesOverweightAndEmitsZeroAuditEvents() {
        when(postalZoneJdbcRepository.findZone("021", "900")).thenReturn(Optional.of(8));
        when(rateLookupJdbcRepository.findAllActive()).thenReturn(List.of(
                new RateSnapshot(1L, "GROUND_ADVANTAGE", "Ground Advantage", 500, 25, 50, 1120, true, false, true, 166, 1728, 0L),
                new RateSnapshot(2L, "PRIORITY_MAIL", "Priority Mail", 950, 45, 110, 1120, true, true, true, 166, 1728, 0L),
                new RateSnapshot(3L, "PRIORITY_MAIL_EXPRESS", "Priority Mail Express", 2850, 95, 225, 16, true, true, true, 166, 1728, 0L)
        ));

        PolicyScreeningResult lithiumScreening = new PolicyScreener().screen("spare lithium-ion battery", "");
        RateComparisonResult result = pricingService.compareRates("02108", "90001", 32, null, lithiumScreening);

        assertThat(result.postalZone()).isEqualTo(8);
        assertThat(result.options()).hasSize(3);

        RateComparisonOption ground = result.options().get(0);
        assertThat(ground.serviceCode()).isEqualTo("GROUND_ADVANTAGE");
        assertThat(ground.status()).isEqualTo(EligibilityStatus.CONFIRMATION_REQUIRED);
        assertThat(ground.breakdown().totalCents()).isEqualTo(1650L);

        RateComparisonOption priority = result.options().get(1);
        assertThat(priority.serviceCode()).isEqualTo("PRIORITY_MAIL");
        assertThat(priority.status()).isEqualTo(EligibilityStatus.RESTRICTED);
        assertThat(priority.breakdown().totalCents()).isEqualTo(3160L);

        // Overweight service retains BOTH weight and policy restriction reasons
        RateComparisonOption express = result.options().get(2);
        assertThat(express.serviceCode()).isEqualTo("PRIORITY_MAIL_EXPRESS");
        assertThat(express.status()).isEqualTo(EligibilityStatus.INELIGIBLE);
        assertThat(express.breakdown()).isNull();
        assertThat(express.reasons()).hasSize(2);

        verify(postalZoneJdbcRepository, times(1)).findZone("021", "900");
        verify(rateLookupJdbcRepository, times(1)).findAllActive();
        verify(auditEventPublisher, never()).enqueue(any(), any(), any());
    }
}
