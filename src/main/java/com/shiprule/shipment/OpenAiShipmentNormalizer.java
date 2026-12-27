package com.shiprule.shipment;

import org.springframework.ai.chat.client.ChatClient;

public class OpenAiShipmentNormalizer implements ShipmentNormalizer {

    private static final String SYSTEM_PROMPT = """
            You are a shipping address and customs parser.
            Extract structured fields from unstructured US shipment text.
            Rules:
            - Do not invent missing address fields. Leave missing fields blank and set needsHumanReview=true.
            - Use standard 2-letter uppercase US state or territory abbreviations.
            - Preserve leading zeros in 5-digit ZIP or ZIP+4 postal codes.
            - Provide a conservative confidence score between 0.0 and 1.0.
            - Set needsHumanReview=true whenever the text is ambiguous, incomplete, or suspicious.
            """;

    private final ChatClient chatClient;

    public OpenAiShipmentNormalizer(ChatClient chatClient) {
        this.chatClient = chatClient;
    }

    @Override
    public NormalizedShipment normalize(String rawText) {
        return chatClient.prompt()
                .system(SYSTEM_PROMPT)
                .user(rawText)
                .call()
                .entity(NormalizedShipment.class);
    }
}
