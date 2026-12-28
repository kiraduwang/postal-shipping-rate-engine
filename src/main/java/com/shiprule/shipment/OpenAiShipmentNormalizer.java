package com.shiprule.shipment;

import com.shiprule.config.AiJsonDecoder;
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
    private final AiJsonDecoder jsonDecoder;

    public OpenAiShipmentNormalizer(ChatClient chatClient, AiJsonDecoder jsonDecoder) {
        this.chatClient = chatClient;
        this.jsonDecoder = jsonDecoder;
    }

    @Override
    public NormalizedShipment normalize(String rawText) {
        String content = chatClient.prompt()
                .system(SYSTEM_PROMPT)
                .user(rawText)
                .call()
                .content();
        return jsonDecoder.decode(content, NormalizedShipment.class, "shipment normalization");
    }
}
