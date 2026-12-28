package com.shiprule.pricing;

import com.shiprule.audit.AuditEventPublisher;
import com.shiprule.audit.AuditEventType;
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
import java.util.Map;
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
        RateCalculator rateCalculator = new RateCalculator();
        ServiceEligibilityEvaluator eligibilityEvaluator = new ServiceEligibilityEvaluator();
        ShipRuleMetrics metrics = new ShipRuleMetrics(new SimpleMeterRegistry());
        pricingService = new PricingService(
                rateLookupJdbcRepository,
                postalZoneService,
                rateCalculator,
                eligibilityEvaluator,
                auditEventPublisher,
                metrics
        );
    }

    @Test
    void calculatesItemizedQuotePreservingLeadingZeroZipAndEmitsAuditSnapshot() {
        RateSnapshot rule = new RateSnapshot(
                1L, "GROUND_ADVANTAGE", "Ground Advantage",
                500, 25, 50, 1120, true, false, 3L
        );
        when(rateLookupJdbcRepository.findByServiceCode("GROUND_ADVANTAGE")).thenReturn(Optional.of(rule));
        when(postalZoneJdbcRepository.findZone("021", "900")).thenReturn(Optional.of(8));

        QuoteRequest request = new QuoteRequest("ground_advantage", 16, "02108-1234", "90001");
        QuoteResponse response = pricingService.calculateQuote(request);

        // base=500, weight=16*25=400, zone=(8-1)*50=350, total=1250
        assertThat(response.quoteId()).isNotNull();
        assertThat(response.serviceCode()).isEqualTo("GROUND_ADVANTAGE");
        assertThat(response.weightOz()).isEqualTo(16);
        assertThat(response.postalZone()).isEqualTo(8);
        assertThat(response.baseRateCents()).isEqualTo(500L);
        assertThat(response.weightChargeCents()).isEqualTo(400L);
        assertThat(response.zoneSurchargeCents()).isEqualTo(350L);
        assertThat(response.totalCents()).isEqualTo(1250L);
        assertThat(response.currency()).isEqualTo("USD");
        assertThat(response.ruleVersion()).isEqualTo(3L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(auditEventPublisher).enqueue(
                eq(AuditEventType.QUOTE_ISSUED),
                eq(response.quoteId().toString()),
                payloadCaptor.capture()
        );
        Map<String, Object> auditPayload = payloadCaptor.getValue();
        assertThat(auditPayload)
                .containsEntry("serviceCode", "GROUND_ADVANTAGE")
                .containsEntry("ruleVersion", 3L)
                .containsEntry("perOunceCents", 25)
                .containsEntry("perZoneCents", 50)
                .containsEntry("originZip3", "021")
                .containsEntry("destinationZip3", "900")
                .containsEntry("totalCents", 1250L);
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
    void rejectsUnknownServiceWithServiceNotFound() {
        when(rateLookupJdbcRepository.findByServiceCode("UNKNOWN_SERVICE")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> pricingService.calculateQuote(
                new QuoteRequest("UNKNOWN_SERVICE", 8, "10001", "90001")))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(ErrorCode.SERVICE_NOT_FOUND);

        verify(auditEventPublisher, never()).enqueue(any(), any(), any());
    }

    @Test
    void rejectsInactiveServiceWithServiceInactive() {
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

        verify(auditEventPublisher, never()).enqueue(any(), any(), any());
    }

    @Test
    void rejectsOverweightPackageWithWeightLimitExceeded() {
        RateSnapshot rule = new RateSnapshot(
                1L, "GROUND_ADVANTAGE", "Ground Advantage",
                500, 25, 50, 70, true, false, 0L
        );
        when(rateLookupJdbcRepository.findByServiceCode("GROUND_ADVANTAGE")).thenReturn(Optional.of(rule));

        assertThatThrownBy(() -> pricingService.calculateQuote(
                new QuoteRequest("GROUND_ADVANTAGE", 71, "10001", "90001")))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(ErrorCode.WEIGHT_LIMIT_EXCEEDED);
    }

    @Test
    void rejectsUncoveredRouteWithUnsupportedRoute() {
        RateSnapshot rule = new RateSnapshot(
                1L, "GROUND_ADVANTAGE", "Ground Advantage",
                500, 25, 50, 1120, true, false, 0L
        );
        when(rateLookupJdbcRepository.findByServiceCode("GROUND_ADVANTAGE")).thenReturn(Optional.of(rule));
        when(postalZoneJdbcRepository.findZone("995", "968")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> pricingService.calculateQuote(
                new QuoteRequest("GROUND_ADVANTAGE", 10, "99501", "96801")))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(ErrorCode.UNSUPPORTED_ROUTE);
    }

    @Test
    void comparesAllActiveRatesWithSingleLookupsIsolatesOverweightAndEmitsZeroAuditEvents() {
        when(postalZoneJdbcRepository.findZone("021", "900")).thenReturn(Optional.of(8));
        when(rateLookupJdbcRepository.findAllActive()).thenReturn(List.of(
                new RateSnapshot(1L, "GROUND_ADVANTAGE", "Ground Advantage", 500, 25, 50, 1120, true, false, 0L),
                new RateSnapshot(2L, "PRIORITY_MAIL", "Priority Mail", 950, 45, 110, 1120, true, true, 0L),
                new RateSnapshot(3L, "PRIORITY_MAIL_EXPRESS", "Priority Mail Express", 2850, 95, 225, 16, true, true, 0L)
        ));

        PolicyScreeningResult lithiumScreening = new PolicyScreener().screen("spare lithium-ion battery", "");
        RateComparisonResult result = pricingService.compareRates("02108", "90001", 32, lithiumScreening);

        assertThat(result.postalZone()).isEqualTo(8);
        assertThat(result.options()).hasSize(3);

        // Ground Advantage: 500 + 32*25 (800) + 7*50 (350) = 1650, CONFIRMATION_REQUIRED
        RateComparisonOption ground = result.options().get(0);
        assertThat(ground.serviceCode()).isEqualTo("GROUND_ADVANTAGE");
        assertThat(ground.status()).isEqualTo(EligibilityStatus.CONFIRMATION_REQUIRED);
        assertThat(ground.breakdown().totalCents()).isEqualTo(1650L);

        // Priority Mail: 950 + 32*45 (1440) + 7*110 (770) = 3160, RESTRICTED
        RateComparisonOption priority = result.options().get(1);
        assertThat(priority.serviceCode()).isEqualTo("PRIORITY_MAIL");
        assertThat(priority.status()).isEqualTo(EligibilityStatus.RESTRICTED);
        assertThat(priority.breakdown().totalCents()).isEqualTo(3160L);

        // Priority Mail Express: overweight (32 > 16), INELIGIBLE with null breakdown
        RateComparisonOption express = result.options().get(2);
        assertThat(express.serviceCode()).isEqualTo("PRIORITY_MAIL_EXPRESS");
        assertThat(express.status()).isEqualTo(EligibilityStatus.INELIGIBLE);
        assertThat(express.breakdown()).isNull();

        verify(postalZoneJdbcRepository, times(1)).findZone("021", "900");
        verify(rateLookupJdbcRepository, times(1)).findAllActive();
        verify(auditEventPublisher, never()).enqueue(any(), any(), any());
    }
}
