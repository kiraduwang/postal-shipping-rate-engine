package com.shiprule.audit.payload;

public record OutboxReplayRequestedPayload(
        String replayedEventId,
        String replayedEventType,
        String replayedAggregateId,
        String requestedBy,
        String replayReason,
        int replayCount,
        String previousFailureSummary
) {
}
