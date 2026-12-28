package com.shiprule.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiprule.clerk.ClerkExtraction;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiJsonDecoderTest {

    private final AiJsonDecoder decoder = new AiJsonDecoder(new ObjectMapper());

    @Test
    void decodesValidStrictJsonAndStripsMarkdownFences() {
        String fenced = """
                ```json
                {
                  "originZip": "02108",
                  "destinationZip": "90001",
                  "weightOz": 32,
                  "contentsDescription": "Cotton shirts",
                  "confidence": 0.94,
                  "needsHumanReview": false
                }
                ```
                """;
        ClerkExtraction result = decoder.decode(fenced, ClerkExtraction.class, "intake extraction");
        assertThat(result.originZip()).isEqualTo("02108");
        assertThat(result.weightOz()).isEqualTo(32);
    }

    @Test
    void rejectsDuplicateKeysTrailingTokensCoercionsAndDoesNotLeakRawPii() {
        String pii = "Jane Doe 999 Secret Street";

        assertThatThrownBy(() -> decoder.decode(
                "{\"weightOz\":10,\"weightOz\":20,\"contentsDescription\":\"" + pii + "\"}",
                ClerkExtraction.class, "intake extraction"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining(pii);

        assertThatThrownBy(() -> decoder.decode(
                "{\"weightOz\":10,\"contentsDescription\":\"" + pii + "\"} {\"weightOz\":20}",
                ClerkExtraction.class, "intake extraction"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining(pii);

        assertThatThrownBy(() -> decoder.decode(
                "{\"weightOz\":16.5,\"originZip\":\"02108\"}",
                ClerkExtraction.class, "intake extraction"))
                .isInstanceOf(IllegalStateException.class);

        assertThatThrownBy(() -> decoder.decode(
                "{\"weightOz\":\"16\",\"originZip\":10001}",
                ClerkExtraction.class, "intake extraction"))
                .isInstanceOf(IllegalStateException.class);
    }
}
