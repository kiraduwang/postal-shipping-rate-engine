package com.shiprule.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiprule.clerk.ClerkIntakeExtractor;
import com.shiprule.clerk.OpenAiClerkIntakeExtractor;
import com.shiprule.clerk.UnavailableClerkIntakeExtractor;
import com.shiprule.shipment.OpenAiShipmentNormalizer;
import com.shiprule.shipment.ShipmentNormalizer;
import com.shiprule.shipment.UnavailableShipmentNormalizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

@Configuration
public class AiConfig {

    private static final Logger log = LoggerFactory.getLogger(AiConfig.class);

    @Bean
    public AiJsonDecoder aiJsonDecoder(ObjectMapper objectMapper) {
        return new AiJsonDecoder(objectMapper);
    }

    @Bean(name = "shipRuleChatClient")
    public ChatClient shipRuleChatClient(
            @Value("${shiprule.ai.enabled:false}") boolean aiEnabled,
            @Value("${shiprule.ai.openai.api-key:}") String apiKey,
            @Value("${shiprule.ai.openai.base-url:https://api.openai.com}") String baseUrl,
            @Value("${shiprule.ai.openai.model:gpt-4o-mini}") String model,
            @Value("${shiprule.ai.openai.connect-timeout-seconds:5}") long connectTimeoutSeconds,
            @Value("${shiprule.ai.openai.read-timeout-seconds:15}") long readTimeoutSeconds,
            @Value("${shiprule.ai.openai.max-tokens:600}") int maxTokens
    ) {
        if (!aiEnabled || apiKey == null || apiKey.isBlank()) {
            return null;
        }

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(connectTimeoutSeconds))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(readTimeoutSeconds));

        RestClient.Builder restClientBuilder = RestClient.builder()
                .requestFactory(requestFactory);

        OpenAiApi openAiApi = OpenAiApi.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .restClientBuilder(restClientBuilder)
                .build();

        OpenAiChatOptions options = OpenAiChatOptions.builder()
                .model(model)
                .temperature(0.0)
                .maxTokens(maxTokens)
                .build();

        // Disable Spring AI's default multi-minute retry template so failures route quickly to fallback/review.
        RetryTemplate noRetryTemplate = RetryTemplate.builder()
                .maxAttempts(1)
                .build();

        OpenAiChatModel chatModel = OpenAiChatModel.builder()
                .openAiApi(openAiApi)
                .defaultOptions(options)
                .retryTemplate(noRetryTemplate)
                .build();

        log.info("Configured OpenAI ChatClient with model '{}' (maxAttempts=1, maxTokens={}, readTimeout={}s).",
                model, maxTokens, readTimeoutSeconds);
        return ChatClient.builder(chatModel).build();
    }

    @Bean
    public ShipmentNormalizer shipmentNormalizer(
            @Qualifier("shipRuleChatClient") ObjectProvider<ChatClient> chatClientProvider,
            AiJsonDecoder aiJsonDecoder,
            @Value("${shiprule.ai.enabled:false}") boolean aiEnabled
    ) {
        if (!aiEnabled) {
            return new UnavailableShipmentNormalizer("AI shipment normalization is disabled by configuration.");
        }
        ChatClient chatClient = chatClientProvider.getIfAvailable();
        if (chatClient != null) {
            return new OpenAiShipmentNormalizer(chatClient, aiJsonDecoder);
        }
        String reason = "AI provider credentials are not configured.";
        log.info("ShipmentNormalizer running in offline fallback mode: {}", reason);
        return new UnavailableShipmentNormalizer(reason);
    }

    @Bean
    public ClerkIntakeExtractor clerkIntakeExtractor(
            @Qualifier("shipRuleChatClient") ObjectProvider<ChatClient> chatClientProvider,
            AiJsonDecoder aiJsonDecoder,
            @Value("${shiprule.ai.enabled:false}") boolean aiEnabled
    ) {
        if (!aiEnabled) {
            return new UnavailableClerkIntakeExtractor("AI intake extraction is disabled by configuration.");
        }
        ChatClient chatClient = chatClientProvider.getIfAvailable();
        if (chatClient != null) {
            return new OpenAiClerkIntakeExtractor(chatClient, aiJsonDecoder);
        }
        return new UnavailableClerkIntakeExtractor("AI provider credentials are not configured.");
    }
}
