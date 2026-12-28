package com.shiprule.clerk;

import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Component;
import org.springframework.web.util.WebUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Component
public class ClerkSessionPreviewStore {

    private static final String SESSION_ATTR = "shiprule.clerk.previews";
    private static final int MAX_PREVIEWS_PER_SESSION = 10;
    private static final Duration PREVIEW_TTL = Duration.ofMinutes(15);

    public ClerkPreviewSnapshot store(
            HttpSession session,
            String rawIntakeText,
            String originZip,
            String destinationZip,
            Integer weightOz,
            Integer postalZone,
            String contentsDescription,
            boolean requiresClerkVerification,
            Double aiConfidence,
            ClerkIntakeService.AiStatus aiStatus,
            Map<String, Long> previewedRuleVersions,
            Map<String, Long> previewedTotalsCents
    ) {
        String token = UUID.randomUUID().toString();
        Instant expiresAt = Instant.now().plus(PREVIEW_TTL);
        ClerkPreviewSnapshot snapshot = new ClerkPreviewSnapshot(
                token,
                rawIntakeText,
                originZip,
                destinationZip,
                weightOz,
                postalZone,
                contentsDescription,
                requiresClerkVerification,
                aiConfidence,
                aiStatus,
                previewedRuleVersions,
                previewedTotalsCents,
                expiresAt
        );

        Object mutex = WebUtils.getSessionMutex(session);
        synchronized (mutex) {
            Map<String, ClerkPreviewSnapshot> previews = getOrCreateMap(session);
            evictExpired(previews, Instant.now());
            while (previews.size() >= MAX_PREVIEWS_PER_SESSION) {
                Iterator<String> it = previews.keySet().iterator();
                if (it.hasNext()) {
                    it.next();
                    it.remove();
                } else {
                    break;
                }
            }
            previews.put(token, snapshot);
            session.setAttribute(SESSION_ATTR, previews);
        }
        return snapshot;
    }

    public Optional<ClerkPreviewSnapshot> consume(HttpSession session, String token) {
        if (session == null || token == null || token.isBlank()) {
            return Optional.empty();
        }
        Object mutex = WebUtils.getSessionMutex(session);
        synchronized (mutex) {
            Map<String, ClerkPreviewSnapshot> previews = getOrCreateMap(session);
            Instant now = Instant.now();
            evictExpired(previews, now);
            ClerkPreviewSnapshot removed = previews.remove(token.trim());
            session.setAttribute(SESSION_ATTR, previews);
            if (removed == null || removed.isExpired(now)) {
                return Optional.empty();
            }
            return Optional.of(removed);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, ClerkPreviewSnapshot> getOrCreateMap(HttpSession session) {
        Object existing = session.getAttribute(SESSION_ATTR);
        if (existing instanceof Map<?, ?> map) {
            return (Map<String, ClerkPreviewSnapshot>) map;
        }
        return new LinkedHashMap<>();
    }

    private void evictExpired(Map<String, ClerkPreviewSnapshot> previews, Instant now) {
        previews.entrySet().removeIf(entry -> entry.getValue() == null || entry.getValue().isExpired(now));
    }
}
