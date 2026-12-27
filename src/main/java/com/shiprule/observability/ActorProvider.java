package com.shiprule.observability;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

@Component
public class ActorProvider {

    public static final int MAX_ACTOR_LENGTH = 255;

    private final boolean devMode;

    public ActorProvider(@Value("${shiprule.dev-mode:false}") boolean devMode) {
        this.devMode = devMode;
    }

    public String currentActor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null
                && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken)
                && authentication.getName() != null
                && !authentication.getName().isBlank()) {
            return normalizeActor(authentication.getName().trim());
        }
        return devMode ? "dev-operator" : "system";
    }

    private String normalizeActor(String rawName) {
        if (rawName.length() <= MAX_ACTOR_LENGTH) {
            return rawName;
        }
        // Preserve collision resistance when an external IdP supplies a principal longer than 255 chars.
        String hash = shortSha256(rawName);
        return rawName.substring(0, MAX_ACTOR_LENGTH - hash.length() - 1) + "#" + hash;
    }

    private String shortSha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 8);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
