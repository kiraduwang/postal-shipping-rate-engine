package com.shiprule.clerk;

import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import com.shiprule.pricing.PackageDimensions;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Component;
import org.springframework.web.util.WebUtils;

import java.io.Serializable;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Session-scoped preview store with atomic reservation lifecycle:
 * AVAILABLE -> RESERVED (under session mutex) -> CONSUMED (complete) or AVAILABLE (release on recoverable error).
 * Never evicts RESERVED entries in any pass.
 */
@Component
public class ClerkSessionPreviewStore {

    private static final String SESSION_ATTR = "shiprule.clerk.previews.v2";
    private static final int MAX_PREVIEWS_PER_SESSION = 12;
    private static final Duration PREVIEW_TTL = Duration.ofMinutes(15);

    private final Clock clock;

    public ClerkSessionPreviewStore(Clock clock) {
        this.clock = clock;
    }

    public ClerkPreviewSnapshot store(
            HttpSession session,
            ClerkIntakeService.ClerkAnalysisResult analysis,
            PackageDimensions dimensions,
            Integer postalZone,
            Map<String, ClerkPreviewSnapshot.PreviewedRate> previewedRates,
            String activeSample
    ) {
        Instant now = Instant.now(clock);
        String token = UUID.randomUUID().toString();
        ClerkPreviewSnapshot snapshot = new ClerkPreviewSnapshot(
                token,
                analysis.form().getRawIntakeText(),
                analysis.form().getOriginZip(),
                analysis.form().getDestinationZip(),
                analysis.form().getWeightOz(),
                dimensions,
                postalZone,
                analysis.form().getContentsDescription(),
                analysis.requiresClerkVerification(),
                analysis.aiConfidence(),
                analysis.aiStatus(),
                analysis.aiBannerMessage(),
                analysis.screening(),
                analysis.comparison(),
                analysis.missingFields(),
                analysis.comparisonError(),
                analysis.extractionNotes(),
                analysis.suggestManualReview(),
                previewedRates,
                activeSample,
                now.plus(PREVIEW_TTL)
        );

        Object mutex = WebUtils.getSessionMutex(session);
        synchronized (mutex) {
            Map<String, StoredEntry> entries = getOrCreateMap(session);
            evictExpiredUnreserved(entries, now);
            while (entries.size() >= MAX_PREVIEWS_PER_SESSION) {
                if (!evictOldestUnreserved(entries)) {
                    throw new DomainException(
                            ErrorCode.STALE_VERSION,
                            "Too many concurrent in-flight counter actions in this session. Wait a moment and retry."
                    );
                }
            }
            entries.put(token, new StoredEntry(snapshot, null));
            session.setAttribute(SESSION_ATTR, entries);
        }
        return snapshot;
    }

    public Optional<PreviewReservation> reserve(HttpSession session, String token) {
        if (session == null || token == null || token.isBlank()) {
            return Optional.empty();
        }
        String trimmed = token.trim();
        Object mutex = WebUtils.getSessionMutex(session);
        synchronized (mutex) {
            Map<String, StoredEntry> entries = getOrCreateMap(session);
            Instant now = Instant.now(clock);
            evictExpiredUnreserved(entries, now);

            StoredEntry entry = entries.get(trimmed);
            if (entry == null || entry.snapshot().isExpired(now) || entry.reservationId() != null) {
                session.setAttribute(SESSION_ATTR, entries);
                return Optional.empty();
            }

            String reservationId = UUID.randomUUID().toString();
            entries.put(trimmed, new StoredEntry(entry.snapshot(), reservationId));
            session.setAttribute(SESSION_ATTR, entries);
            return Optional.of(new PreviewReservation(trimmed, reservationId, entry.snapshot()));
        }
    }

    public void release(HttpSession session, PreviewReservation reservation) {
        if (session == null || reservation == null) {
            return;
        }
        Object mutex = WebUtils.getSessionMutex(session);
        synchronized (mutex) {
            Map<String, StoredEntry> entries = getOrCreateMap(session);
            Instant now = Instant.now(clock);
            StoredEntry entry = entries.get(reservation.token());
            if (entry != null && reservation.reservationId().equals(entry.reservationId())) {
                if (entry.snapshot().isExpired(now)) {
                    entries.remove(reservation.token());
                } else {
                    entries.put(reservation.token(), new StoredEntry(entry.snapshot(), null));
                }
                session.setAttribute(SESSION_ATTR, entries);
            }
        }
    }

    public void complete(HttpSession session, PreviewReservation reservation) {
        if (session == null || reservation == null) {
            return;
        }
        Object mutex = WebUtils.getSessionMutex(session);
        synchronized (mutex) {
            Map<String, StoredEntry> entries = getOrCreateMap(session);
            StoredEntry entry = entries.get(reservation.token());
            if (entry != null && reservation.reservationId().equals(entry.reservationId())) {
                entries.remove(reservation.token());
                session.setAttribute(SESSION_ATTR, entries);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, StoredEntry> getOrCreateMap(HttpSession session) {
        Object existing = session.getAttribute(SESSION_ATTR);
        if (existing instanceof Map<?, ?> map) {
            return (Map<String, StoredEntry>) map;
        }
        return new LinkedHashMap<>();
    }

    private void evictExpiredUnreserved(Map<String, StoredEntry> entries, Instant now) {
        entries.entrySet().removeIf(e -> e.getValue() == null
                || e.getValue().snapshot() == null
                || (e.getValue().reservationId() == null && e.getValue().snapshot().isExpired(now)));
    }

    private boolean evictOldestUnreserved(Map<String, StoredEntry> entries) {
        // First pass: evict oldest unreserved sample preset.
        for (Iterator<Map.Entry<String, StoredEntry>> it = entries.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, StoredEntry> entry = it.next();
            if (entry.getValue().reservationId() == null && entry.getValue().snapshot().samplePreset()) {
                it.remove();
                return true;
            }
        }
        // Second pass: evict oldest unreserved real preview (never touch RESERVED entries).
        for (Iterator<Map.Entry<String, StoredEntry>> it = entries.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, StoredEntry> entry = it.next();
            if (entry.getValue().reservationId() == null) {
                it.remove();
                return true;
            }
        }
        return false;
    }

    public record PreviewReservation(
            String token,
            String reservationId,
            ClerkPreviewSnapshot snapshot
    ) {
    }

    private record StoredEntry(
            ClerkPreviewSnapshot snapshot,
            String reservationId
    ) implements Serializable {
    }
}
