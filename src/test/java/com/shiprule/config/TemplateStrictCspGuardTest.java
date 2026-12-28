package com.shiprule.config;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Enforces strict CSP hygiene across all Thymeleaf templates at build time:
 * zero inline style attributes, zero inline script blocks, zero inline event handlers.
 */
class TemplateStrictCspGuardTest {

    private static final Pattern INLINE_STYLE = Pattern.compile("(?i)\\bstyle\\s*=");
    private static final Pattern INLINE_EVENT = Pattern.compile("(?i)\\bon[a-z]+\\s*=");
    private static final Pattern INLINE_SCRIPT_BODY = Pattern.compile("(?is)<script(?![^>]*\\b(?:th:)?src=)[^>]*>.*?</script>");

    @Test
    void allTemplatesContainZeroInlineStylesScriptsOrEventHandlers() throws IOException {
        Path templatesRoot = Path.of("src/main/resources/templates");
        assertThat(Files.isDirectory(templatesRoot)).isTrue();

        List<Path> htmlFiles;
        try (Stream<Path> walk = Files.walk(templatesRoot)) {
            htmlFiles = walk.filter(p -> p.toString().endsWith(".html")).toList();
        }
        assertThat(htmlFiles).isNotEmpty();

        for (Path file : htmlFiles) {
            String content = Files.readString(file);
            assertThat(INLINE_STYLE.matcher(content).find())
                    .as("Template %s must not contain inline style= attributes (breaks strict CSP)", file)
                    .isFalse();
            assertThat(INLINE_EVENT.matcher(content).find())
                    .as("Template %s must not contain inline on*= event handlers (breaks strict CSP)", file)
                    .isFalse();
            assertThat(INLINE_SCRIPT_BODY.matcher(content).find())
                    .as("Template %s must not contain inline <script> blocks (breaks strict CSP)", file)
                    .isFalse();
        }
    }
}
