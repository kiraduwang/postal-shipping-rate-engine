package com.shiprule.shipment;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.client.ChatClient;

public class OpenAiShipmentNormalizer implements ShipmentNormalizer {

    private static final String SYSTEM_PROMPT = """
            You are a shipping address and customs parser.
            Respond ONLY with a valid JSON object matching these exact fields:
            {
              "recipientName": string,
              "streetAddress": string,
              "city": string,
              "state": string,
              "postalCode": string,
              "customsDescription": string,
              "confidence": number between 0.0 and 1.0,
              "needsHumanReview": boolean
            }
            Rules:
            - Do not invent missing address fields. Leave missing fields blank and set needsHumanReview=true.
            - Use standard 2-letter uppercase US state or territory abbreviations.
            - Preserve leading zeros in 5-digit ZIP or ZIP+4 postal codes.
            - Provide a conservative confidence score between 0.0 and 1.0.
            - Set needsHumanReview=true whenever the text is ambiguous, incomplete, or suspicious.
            """;

    private final ChatClient chatClient;
    private final ObjectMapper strictObjectMapper;

    public OpenAiShipmentNormalizer(ChatClient chatClient, ObjectMapper objectMapper) {
        this.chatClient = chatClient;
        this.strictObjectMapper = objectMapper.copy()
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
    }

    @Override
    public NormalizedShipment normalize(String rawText) {
        String content = chatClient.prompt()
                .system(SYSTEM_PROMPT)
                .user(rawText)
                .call()
                .content();
        if (content == null || content.isBlank()) {
            throw new IllegalStateException("AI provider returned an empty shipment normalization response.");
        }
        String json = stripMarkdownFence(content.trim());
        try {
            return strictObjectMapper.readValue(json, NormalizedShipment.class);
        } catch (Exception ex) {
            // Avoid echoing raw provider text into exception messages or logs to minimize PII exposure.
            throw new IllegalStateException("AI shipment normalization output did not conform to expected JSON contract.");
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
