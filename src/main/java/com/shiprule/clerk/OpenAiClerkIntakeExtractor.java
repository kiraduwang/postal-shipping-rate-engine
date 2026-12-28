package com.shiprule.clerk;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.client.ChatClient;

public class OpenAiClerkIntakeExtractor implements ClerkIntakeExtractor {

    private static final String SYSTEM_PROMPT = """
            You extract shipping counter intake fields from natural-language parcel descriptions.
            Respond ONLY with a valid JSON object matching these exact fields:
            {
              "originZip": string or null,
              "destinationZip": string or null,
              "weightOz": whole integer or null,
              "contentsDescription": string or null,
              "confidence": number between 0.0 and 1.0,
              "needsHumanReview": boolean
            }
            Rules:
            - Extract originZip and destinationZip as 5-digit US ZIP or ZIP+4 strings preserving leading zeros.
            - Extract weightOz as a whole integer number of ounces (convert whole pounds by multiplying by 16; return null if fractional or unclear).
            - Extract contentsDescription summarizing the declared parcel contents faithfully without omitting hazardous items.
            - Never invent missing ZIP codes or weights; return null for missing fields and set needsHumanReview=true.
            """;

    private final ChatClient chatClient;
    private final ObjectMapper strictObjectMapper;

    public OpenAiClerkIntakeExtractor(ChatClient chatClient, ObjectMapper objectMapper) {
        this.chatClient = chatClient;
        this.strictObjectMapper = objectMapper.copy()
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
    }

    @Override
    public ClerkExtraction extract(String rawIntakeText) {
        String content = chatClient.prompt()
                .system(SYSTEM_PROMPT)
                .user(rawIntakeText)
                .call()
                .content();
        if (content == null || content.isBlank()) {
            throw new IllegalStateException("AI provider returned an empty intake extraction response.");
        }
        String json = stripMarkdownFence(content.trim());
        try {
            return strictObjectMapper.readValue(json, ClerkExtraction.class);
        } catch (Exception ex) {
            // Do not include raw model output in exception messages to avoid leaking customer PII into logs.
            throw new IllegalStateException("AI intake extraction output did not conform to expected JSON contract.");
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
