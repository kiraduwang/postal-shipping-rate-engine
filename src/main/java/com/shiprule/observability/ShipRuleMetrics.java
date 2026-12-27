package com.shiprule.observability;

import com.shiprule.error.ErrorCode;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

@Component
public class ShipRuleMetrics {

    private final MeterRegistry meterRegistry;

    public ShipRuleMetrics(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    public void recordQuoteIssued(String serviceCode) {
        Counter.builder("shiprule.quotes.issued")
                .description("Number of shipping quotes successfully issued")
                .tag("service", sanitizeTag(serviceCode))
                .register(meterRegistry)
                .increment();
    }

    public void recordQuoteRejected(ErrorCode errorCode) {
        Counter.builder("shiprule.quotes.rejected")
                .description("Number of shipping quote requests rejected by domain rules")
                .tag("reason", errorCode.name())
                .register(meterRegistry)
                .increment();
    }

    public void recordManualReviewQueued(String reasonCategory) {
        Counter.builder("shiprule.ai.manual_review")
                .description("Number of shipment normalizations routed to manual review")
                .tag("reason", sanitizeTag(reasonCategory))
                .register(meterRegistry)
                .increment();
    }

    public void recordAuditPublishFailure() {
        Counter.builder("shiprule.audit.publish.failures")
                .description("Number of Kafka audit outbox publish failures")
                .register(meterRegistry)
                .increment();
    }

    public void registerOutboxPendingGauge(Supplier<Number> pendingCountSupplier) {
        Gauge.builder("shiprule.audit.outbox.pending", pendingCountSupplier, s -> s.get().doubleValue())
                .description("Current count of pending audit outbox events")
                .strongReference(true)
                .register(meterRegistry);
    }

    public void registerOutboxFailedGauge(Supplier<Number> failedCountSupplier) {
        Gauge.builder("shiprule.audit.outbox.failed", failedCountSupplier, s -> s.get().doubleValue())
                .description("Current count of terminally failed audit outbox events")
                .strongReference(true)
                .register(meterRegistry);
    }

    private String sanitizeTag(String value) {
        if (value == null || value.isBlank()) {
            return "UNKNOWN";
        }
        return value.trim().toUpperCase();
    }
}
