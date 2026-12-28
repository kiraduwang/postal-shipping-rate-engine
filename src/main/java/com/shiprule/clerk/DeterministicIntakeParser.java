package com.shiprule.clerk;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic, conservative fallback parser for explicitly labeled counter intake strings
 * when no external AI provider is configured. Rejects decimal, negative, or ambiguous multiple weights
 * and keeps origin/destination ZIP clauses strictly separated.
 */
@Component
public class DeterministicIntakeParser {

    // Keep origin and destination ZIP clauses mutually bounded so neither borrows the other's ZIP.
    private static final Pattern ORIGIN_CLAUSE = Pattern.compile("(?i)\\bfrom\\b((?:(?!\\bto\\b)[^\\r\\n]){0,60})");
    private static final Pattern DEST_CLAUSE = Pattern.compile("(?i)\\bto\\b((?:(?!\\bfrom\\b)[^\\r\\n]){0,100})");
    private static final Pattern ZIP_TOKEN = Pattern.compile("(?<![0-9\\-])([0-9]{5}(?:-[0-9]{4})?)(?![0-9\\-])");

    // Tokenize complete weight expressions including decimals, fractions (1/2, 1 / 2), and ranges (2-3, 2 - 3, 2–3) so ambiguous inputs are rejected.
    private static final Pattern WEIGHT_EXPRESSION = Pattern.compile(
            "(?i)(?<![\\w./\\-\u2013\u2014])([+-]?[0-9]+(?:\\s*[./\\-\u2013\u2014]\\s*[0-9]+)?)\\s*(?:lbs?|pounds?)(?:\\s+([+-]?[0-9]+(?:\\s*[./\\-\u2013\u2014]\\s*[0-9]+)?)\\s*(?:oz|ounces?))?\\b"
                    + "|(?<![\\w./\\-\u2013\u2014])([+-]?[0-9]+(?:\\s*[./\\-\u2013\u2014]\\s*[0-9]+)?)\\s*(?:oz|ounces?)\\b"
    );

    private static final Pattern CONTENTS_AFTER_DASH = Pattern.compile("(?:\\s+[-\u2013\u2014]\\s+|(?i)\\bcontains\\s+)(.+)$");

    public ParsedFields parse(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return new ParsedFields(null, null, null, null);
        }
        String originZip = extractZipFromClause(ORIGIN_CLAUSE, rawText);
        String destZip = extractZipFromClause(DEST_CLAUSE, rawText);
        Integer weightOz = parseWeightOz(rawText);
        String contents = matchFirstGroup(CONTENTS_AFTER_DASH, rawText);
        if (contents != null) {
            contents = contents.trim();
            if (contents.length() > 1000) {
                contents = contents.substring(0, 1000);
            }
        }
        return new ParsedFields(originZip, destZip, weightOz, contents);
    }

    private String extractZipFromClause(Pattern clausePattern, String text) {
        Matcher clauseMatcher = clausePattern.matcher(text);
        if (!clauseMatcher.find()) {
            return null;
        }
        String clause = clauseMatcher.group(1);
        Matcher zipMatcher = ZIP_TOKEN.matcher(clause);
        List<String> zips = new ArrayList<>();
        while (zipMatcher.find()) {
            zips.add(zipMatcher.group(1));
        }
        return zips.size() == 1 ? zips.get(0) : null;
    }

    private Integer parseWeightOz(String text) {
        Matcher matcher = WEIGHT_EXPRESSION.matcher(text);
        List<Integer> candidates = new ArrayList<>();
        while (matcher.find()) {
            String lbRaw = matcher.group(1);
            String compoundOzRaw = matcher.group(2);
            String soloOzRaw = matcher.group(3);

            if (lbRaw != null) {
                Integer lb = parsePositiveWholeInt(lbRaw);
                if (lb == null) {
                    return null; // Reject fractional or non-positive pounds
                }
                int ozPart = 0;
                if (compoundOzRaw != null) {
                    Integer parsedCompoundOz = parseNonNegativeWholeInt(compoundOzRaw);
                    if (parsedCompoundOz == null || parsedCompoundOz >= 16) {
                        return null;
                    }
                    ozPart = parsedCompoundOz;
                }
                try {
                    int totalOz = Math.addExact(Math.multiplyExact(lb, 16), ozPart);
                    if (totalOz <= 0 || totalOz > 16000) {
                        return null;
                    }
                    candidates.add(totalOz);
                } catch (ArithmeticException ex) {
                    return null;
                }
            } else if (soloOzRaw != null) {
                Integer oz = parsePositiveWholeInt(soloOzRaw);
                if (oz == null || oz > 16000) {
                    return null; // Reject fractional or non-positive ounces
                }
                candidates.add(oz);
            }
        }
        // Only accept when there is exactly one unambiguous weight expression in the intake text.
        return candidates.size() == 1 ? candidates.get(0) : null;
    }

    private Integer parsePositiveWholeInt(String token) {
        if (token == null || !token.matches("^[0-9]{1,5}$")) {
            return null;
        }
        int value = Integer.parseInt(token);
        return value > 0 ? value : null;
    }

    private Integer parseNonNegativeWholeInt(String token) {
        if (token == null || !token.matches("^[0-9]{1,5}$")) {
            return null;
        }
        return Integer.parseInt(token);
    }

    private String matchFirstGroup(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(1) : null;
    }

    public record ParsedFields(
            String originZip,
            String destinationZip,
            Integer weightOz,
            String contentsDescription
    ) {
    }
}
