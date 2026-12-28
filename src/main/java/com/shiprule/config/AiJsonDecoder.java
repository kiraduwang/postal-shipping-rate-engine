package com.shiprule.config;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.type.LogicalType;

/**
 * Strict, PII-safe JSON decoder shared by bounded Spring AI adapters.
 * Rejects duplicate keys, trailing tokens, float-to-int truncation, and scalar coercions.
 */
public final class AiJsonDecoder {

    private final ObjectMapper strictObjectMapper;

    public AiJsonDecoder(ObjectMapper objectMapper) {
        JsonMapper mapper = JsonMapper.builder()
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                .build();
        mapper.coercionConfigFor(LogicalType.Textual)
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
        mapper.coercionConfigFor(LogicalType.Integer)
                .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
        if (objectMapper != null && !objectMapper.getRegisteredModuleIds().isEmpty()) {
            mapper.findAndRegisterModules();
        }
        this.strictObjectMapper = mapper;
    }

    public <T> T decode(String rawContent, Class<T> targetType, String operationLabel) {
        if (rawContent == null || rawContent.isBlank()) {
            throw new IllegalStateException("AI provider returned an empty " + operationLabel + " response.");
        }
        String json = stripMarkdownFence(rawContent.trim());
        try {
            return strictObjectMapper.readValue(json, targetType);
        } catch (Exception ex) {
            // Never echo raw model output into exception messages or logs to avoid leaking customer PII.
            throw new IllegalStateException("AI " + operationLabel + " output did not conform to expected JSON contract.");
        }
    }

    private String stripMarkdownFence(String raw) {
        if (raw.startsWith("```")) {
            int firstNewline = raw.indexOf('\n');
            int lastFence = raw.lastIndexOf("```");
            if (firstNewline > 0 && lastFence > firstNewline) {
                return raw.substring(firstNewline + 1, lastFence).trim();
            }
        }
        return raw;
    }
}
