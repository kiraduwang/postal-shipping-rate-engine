package com.shiprule.audit.outbox;

import java.time.Instant;

public record OutboxSummary(
        long pendingCount,
        long processingCount,
        long publishedCount,
        long failedCount,
        Instant oldestPendingCreatedAt,
        Long oldestPendingAgeSeconds
) {
}
