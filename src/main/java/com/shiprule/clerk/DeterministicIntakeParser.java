package com.shiprule.clerk;

import com.shiprule.config.DomainConstraints;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic, conservative fallback parser for counter intake strings when no external AI
 * provider is configured (and for dimension extraction). Uses full-expression scanning so partial
 * numeric substrings or unsupported measurement units can never silently produce wrong prices.
 */
@Component
public class DeterministicIntakeParser {

    private static final int MAX_CONTENTS_LENGTH = 1000;

    // Mutually bounded origin and destination clauses up to 200 chars without splitting mid-token.
    private static final Pattern ORIGIN_CLAUSE = Pattern.compile("(?i)\\bfrom\\b((?:(?!\\bto\\b)[^\\r\\n;]){0,200})");
    private static final Pattern DEST_CLAUSE = Pattern.compile("(?i)\\bto\\b((?:(?!\\bfrom\\b)[^\\r\\n;]){0,200})");

    // Reject ZIP tokens embedded in alphanumeric identifiers (e.g. A02108B).
    private static final Pattern ZIP_TOKEN = Pattern.compile("(?<![A-Za-z0-9\\-])([0-9]{5}(?:-[0-9]{4})?)(?![A-Za-z0-9\\-])");

    // Capture full numeric/range/sign/comma/fraction/decimal token span before weight units.
    private static final String NUM_SPAN =
            "(?:[+-]\\s*)?(?:[0-9]+(?:[.,][0-9]+)*|\\.[0-9]+)(?:\\s*(?:[./,\\-\u2013\u2014]|\\bto\\b)\\s*(?:[+-]\\s*)?(?:[0-9]+(?:[.,][0-9]+)*|\\.[0-9]+))*";

    private static final Pattern WEIGHT_SPAN = Pattern.compile(
            "(?i)(?<![A-Za-z0-9])(" + NUM_SPAN + ")\\s*(lbs?|pounds?|oz|ounces?)\\b"
    );

    private static final Pattern WHOLE_POSITIVE_DIGITS = Pattern.compile("^[0-9]{1,5}$");
    private static final Pattern FRACTION_OR_DECIMAL_HINT = Pattern.compile("[./,]");
    private static final Pattern RANGE_OR_SIGN_HINT = Pattern.compile("(?i)(?:^\\s*[+-]|[-\u2013\u2014]|\\bto\\b)");

    // Dimension expression capturing optional trailing unit token (including before sentence punctuation like "cm.")
    // while still preventing fractional third dimensions such as "24x18x12.5".
    private static final Pattern DIMENSIONS_PATTERN = Pattern.compile(
            "(?i)(?<![A-Za-z0-9.])([0-9]{1,3})\\s*[x×]\\s*([0-9]{1,3})\\s*[x×]\\s*([0-9]{1,3})(?![0-9]|\\.[0-9])(?:\\s*(\"|[a-z]+))?(?![A-Za-z0-9])"
    );
    private static final Set<String> ACCEPTED_INCH_UNITS = Set.of("in", "inch", "inches", "\"");
    private static final Set<String> UNSUPPORTED_DIM_UNITS = Set.of(
            "cm", "cms", "centimeter", "centimeters", "mm", "millimeter", "millimeters",
            "m", "meter", "meters", "ft", "foot", "feet", "yd", "yard", "yards"
    );

    private static final Pattern CONTENTS_AFTER_DELIMITER = Pattern.compile(
            "(?:\\s+[-\u2013\u2014]\\s+|(?i)\\bcontains\\s+)([^\\r\\n]+)"
    );

    public ParsedFields parse(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return new ParsedFields(null, null, null, WeightParseStatus.MISSING, null, null, null, false, null, false);
        }

        String originZip = extractUniqueZipFromAllClauses(ORIGIN_CLAUSE, rawText);
        String destZip = extractUniqueZipFromAllClauses(DEST_CLAUSE, rawText);
        WeightParseResult weightResult = parseWeight(rawText);
        DimensionParseResult dimResult = parseDimensions(rawText);

        String contents = extractLastContents(rawText);
        boolean truncated = false;
        if (contents != null) {
            contents = contents.trim();
            if (contents.length() > MAX_CONTENTS_LENGTH) {
                contents = contents.substring(0, MAX_CONTENTS_LENGTH);
                truncated = true;
            }
        }

        return new ParsedFields(
                originZip,
                destZip,
                weightResult.weightOz(),
                weightResult.status(),
                dimResult.lengthIn(),
                dimResult.widthIn(),
                dimResult.heightIn(),
                dimResult.unsupportedUnitDetected(),
                contents,
                truncated
        );
    }

    public DimensionParseResult parseDimensions(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return new DimensionParseResult(null, null, null, false);
        }
        Matcher matcher = DIMENSIONS_PATTERN.matcher(rawText);
        List<int[]> matches = new ArrayList<>();
        boolean unsupportedUnit = false;

        while (matcher.find()) {
            String trailingUnit = matcher.group(4);
            if (trailingUnit != null) {
                String normalizedUnit = trailingUnit.toLowerCase(Locale.ROOT);
                if (UNSUPPORTED_DIM_UNITS.contains(normalizedUnit)) {
                    unsupportedUnit = true;
                    continue;
                }
                // If followed by a non-inch word that is not a normal sentence connector (e.g. "from", "to", "box"),
                // keep parsing valid bare "24x18x12 from ..." while strictly rejecting metric/imperial non-inch units.
                if (!ACCEPTED_INCH_UNITS.contains(normalizedUnit)
                        && !Set.of("from", "to", "box", "parcel", "package", "carton", "shipping", "with", "at", "for").contains(normalizedUnit)) {
                    unsupportedUnit = true;
                    continue;
                }
            }

            int l = Integer.parseInt(matcher.group(1));
            int w = Integer.parseInt(matcher.group(2));
            int h = Integer.parseInt(matcher.group(3));
            if (l >= 1 && l <= DomainConstraints.MAX_DIMENSION_IN
                    && w >= 1 && w <= DomainConstraints.MAX_DIMENSION_IN
                    && h >= 1 && h <= DomainConstraints.MAX_DIMENSION_IN) {
                matches.add(new int[]{l, w, h});
            }
        }
        if (unsupportedUnit || matches.size() != 1) {
            return new DimensionParseResult(null, null, null, unsupportedUnit);
        }
        int[] dims = matches.get(0);
        return new DimensionParseResult(dims[0], dims[1], dims[2], false);
    }

    private String extractUniqueZipFromAllClauses(Pattern clausePattern, String text) {
        Matcher clauseMatcher = clausePattern.matcher(text);
        Set<String> zips = new LinkedHashSet<>();
        while (clauseMatcher.find()) {
            String clause = clauseMatcher.group(1);
            Matcher zipMatcher = ZIP_TOKEN.matcher(clause);
            while (zipMatcher.find()) {
                zips.add(zipMatcher.group(1));
            }
        }
        return zips.size() == 1 ? zips.iterator().next() : null;
    }

    private WeightParseResult parseWeight(String text) {
        Matcher matcher = WEIGHT_SPAN.matcher(text);
        List<WeightToken> tokens = new ArrayList<>();
        while (matcher.find()) {
            tokens.add(new WeightToken(
                    matcher.start(),
                    matcher.end(),
                    matcher.group(1).trim(),
                    matcher.group(2).toLowerCase(Locale.ROOT)
            ));
        }
        if (tokens.isEmpty()) {
            return new WeightParseResult(null, WeightParseStatus.MISSING);
        }

        List<Integer> candidates = new ArrayList<>();
        int index = 0;
        while (index < tokens.size()) {
            WeightToken current = tokens.get(index);
            if (current.isPounds()) {
                WeightParseStatus lbStatus = classifyToken(current.rawNumber(), true);
                if (lbStatus != WeightParseStatus.VALID) {
                    return new WeightParseResult(null, lbStatus);
                }
                int lb = Integer.parseInt(current.rawNumber());
                int ozPart = 0;

                if (index + 1 < tokens.size()) {
                    WeightToken next = tokens.get(index + 1);
                    String between = text.substring(current.end(), next.start());
                    if (next.isOunces() && between.isBlank()) {
                        WeightParseStatus ozStatus = classifyToken(next.rawNumber(), false);
                        if (ozStatus != WeightParseStatus.VALID) {
                            return new WeightParseResult(null, ozStatus);
                        }
                        ozPart = Integer.parseInt(next.rawNumber());
                        if (ozPart >= 16) {
                            return new WeightParseResult(null, WeightParseStatus.INVALID);
                        }
                        index++;
                    }
                }

                try {
                    int totalOz = Math.addExact(Math.multiplyExact(lb, 16), ozPart);
                    if (totalOz <= 0 || totalOz > DomainConstraints.MAX_WEIGHT_OZ) {
                        return new WeightParseResult(null, WeightParseStatus.OUT_OF_RANGE);
                    }
                    candidates.add(totalOz);
                } catch (ArithmeticException ex) {
                    return new WeightParseResult(null, WeightParseStatus.OUT_OF_RANGE);
                }
            } else {
                WeightParseStatus ozStatus = classifyToken(current.rawNumber(), true);
                if (ozStatus != WeightParseStatus.VALID) {
                    return new WeightParseResult(null, ozStatus);
                }
                int oz = Integer.parseInt(current.rawNumber());
                if (oz > DomainConstraints.MAX_WEIGHT_OZ) {
                    return new WeightParseResult(null, WeightParseStatus.OUT_OF_RANGE);
                }
                candidates.add(oz);
            }
            index++;
        }

        if (candidates.size() != 1) {
            return new WeightParseResult(null, WeightParseStatus.AMBIGUOUS);
        }
        return new WeightParseResult(candidates.get(0), WeightParseStatus.VALID);
    }

    private WeightParseStatus classifyToken(String rawNumber, boolean mustBePositive) {
        if (rawNumber == null || rawNumber.isBlank()) {
            return WeightParseStatus.INVALID;
        }
        if (RANGE_OR_SIGN_HINT.matcher(rawNumber).find()) {
            return WeightParseStatus.AMBIGUOUS;
        }
        if (FRACTION_OR_DECIMAL_HINT.matcher(rawNumber).find()) {
            return WeightParseStatus.FRACTIONAL;
        }
        if (!WHOLE_POSITIVE_DIGITS.matcher(rawNumber).matches()) {
            return WeightParseStatus.INVALID;
        }
        int parsed = Integer.parseInt(rawNumber);
        if (mustBePositive && parsed <= 0) {
            return WeightParseStatus.OUT_OF_RANGE;
        }
        return WeightParseStatus.VALID;
    }

    private String extractLastContents(String text) {
        Matcher matcher = CONTENTS_AFTER_DELIMITER.matcher(text);
        String matched = null;
        while (matcher.find()) {
            matched = matcher.group(1);
        }
        return matched;
    }

    private record WeightToken(int start, int end, String rawNumber, String unit) {
        boolean isPounds() {
            return unit.startsWith("lb") || unit.startsWith("pound");
        }

        boolean isOunces() {
            return unit.startsWith("oz") || unit.startsWith("ounce");
        }
    }

    public enum WeightParseStatus {
        VALID,
        MISSING,
        AMBIGUOUS,
        FRACTIONAL,
        OUT_OF_RANGE,
        INVALID
    }

    public record WeightParseResult(Integer weightOz, WeightParseStatus status) {
    }

    public record DimensionParseResult(
            Integer lengthIn,
            Integer widthIn,
            Integer heightIn,
            boolean unsupportedUnitDetected
    ) {
        public boolean hasDimensions() {
            return lengthIn != null && widthIn != null && heightIn != null;
        }
    }

    public record ParsedFields(
            String originZip,
            String destinationZip,
            Integer weightOz,
            WeightParseStatus weightStatus,
            Integer lengthIn,
            Integer widthIn,
            Integer heightIn,
            boolean unsupportedDimensionUnit,
            String contentsDescription,
            boolean contentsTruncated
    ) {
    }
}
