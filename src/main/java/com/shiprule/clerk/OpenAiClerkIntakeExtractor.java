package com.shiprule.clerk;

import com.shiprule.config.AiJsonDecoder;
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
    private final AiJsonDecoder jsonDecoder;

    public OpenAiClerkIntakeExtractor(ChatClient chatClient, AiJsonDecoder jsonDecoder) {
        this.chatClient = chatClient;
        this.jsonDecoder = jsonDecoder;
    }

    @Override
    public ClerkExtraction extract(String rawIntakeText) {
        String content = chatClient.prompt()
                .system(SYSTEM_PROMPT)
                .user(rawIntakeText)
                .call()
                .content();
        return jsonDecoder.decode(content, ClerkExtraction.class, "intake extraction");
    }
}
