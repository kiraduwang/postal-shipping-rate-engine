package com.shiprule.policy;

import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic keyword-based compliance screener for illustrative USPS-inspired postal restrictions.
 * ShipRule does not certify official USPS Publication 52 mailability; conservative flags route
 * uncertain or restricted shipments to surface-only confirmation or human review.
 */
@Component
public class PolicyScreener {

    private static final Pattern CLAUSE_SPLIT = Pattern.compile(
            "(?i)(?:[,;.\\r\\n]+|\\b(?:but|however|except|although|plus)\\b)"
    );

    // Strict local negation only (never spans arbitrary words or conjunctions that could suppress a real hazard).
    private static final Pattern NEGATION_PREFIX = Pattern.compile(
            "(?i)(?:\\b(?:no|without|zero|excluding|free\\s+of|does\\s+not\\s+contain|contains\\s+no)\\s+(?:any\\s+)?$|\\bnon-$)"
    );
    private static final Pattern NEGATION_SUFFIX = Pattern.compile(
            "(?i)^(?:\\s*-\\s*free\\b|\\s+free\\b|\\s+excluded\\b|\\s+removed\\b)"
    );
    private static final Pattern UNCERTAINTY_CONTEXT = Pattern.compile(
            "(?i)\\b(?:possibly|maybe|might|may\\s+contain|unknown|unsure|unclear|unverified|suspected|"
                    + "not\\s+sure|cannot\\s+confirm|not\\s+certain|"
                    + "decoration|decorative|printed|print|themed|pattern|replica|graphic|design)\\b"
    );

    private static final List<CategoryRule> RULES = List.of(
            new CategoryRule(
                    PolicyCategory.PROHIBITED_HAZMAT,
                    PolicySeverity.PROHIBITED,
                    "POLICY_PROHIBITED_HAZMAT",
                    Pattern.compile("(?i)\\b(?:gasoline|petrol|fireworks?|ammunition|ammo|explosives?|dynamite|bleach|mercury|acid|corrosive)\\b"),
                    "ShipRule conservative policy prohibits this hazardous material across all domestic services. Refuse or escalate for manual compliance review.",
                    "Ambiguous hazardous-material reference detected; route to manual review before accepting shipment."
            ),
            new CategoryRule(
                    PolicyCategory.LITHIUM_BATTERY,
                    PolicySeverity.SURFACE_ONLY,
                    "POLICY_LITHIUM_SURFACE_ONLY",
                    Pattern.compile("(?i)\\b(?:lithium(?:[-\\s]+ion|[-\\s]+metal)?(?:\\s+batter(?:y|ies))?|li[-\\s]?ion|power\\s*banks?|spare\\s+batter(?:y|ies)|loose\\s+batter(?:y|ies))\\b"),
                    "Air-eligible services (Priority Mail and Priority Mail Express) are restricted for lithium batteries under ShipRule policy. Use surface Ground Advantage with clerk confirmation.",
                    "Uncertain lithium battery reference detected; confirm contents or route to manual review."
            ),
            new CategoryRule(
                    PolicyCategory.FLAMMABLE_AEROSOL,
                    PolicySeverity.SURFACE_ONLY,
                    "POLICY_FLAMMABLE_SURFACE_ONLY",
                    Pattern.compile("(?i)\\b(?:aerosols?|spray\\s+paints?|lighter\\s+fluid|butane|propane|perfumes?|colognes?|acetone|nail\\s+polish\\s+remover|flammables?)\\b"),
                    "Flammable or aerosol items are restricted from air-eligible services under ShipRule policy. Use surface Ground Advantage with clerk confirmation.",
                    "Uncertain flammable/aerosol reference detected; confirm formulation or route to manual review."
            ),
            new CategoryRule(
                    PolicyCategory.PERISHABLE_OR_LIQUID,
                    PolicySeverity.ADVISORY,
                    "POLICY_SPECIAL_HANDLING_ADVISORY",
                    Pattern.compile("(?i)\\b(?:perishables?|live\\s+plants?|liquids?|fragile\\s+glass|glassware|fragile)\\b"),
                    "Advisory: Special handling recommended (leak-proof packaging or cushioning for liquids, perishables, or fragile items).",
                    "Advisory: Possible fragile/liquid/perishable reference detected; verify packaging before acceptance."
            )
    );

    public PolicyScreeningResult screen(String rawIntakeText, String structuredContents) {
        Map<PolicyCategory, PolicyFinding> strongestByCategory = new LinkedHashMap<>();
        screenSingleText(rawIntakeText, strongestByCategory);
        screenSingleText(structuredContents, strongestByCategory);

        List<PolicyFinding> sorted = new ArrayList<>(strongestByCategory.values());
        sorted.sort(Comparator.comparingInt((PolicyFinding f) -> f.severity().rank()).reversed()
                .thenComparing(f -> f.category().name()));
        return PolicyScreeningResult.fromFindings(sorted);
    }

    private void screenSingleText(String text, Map<PolicyCategory, PolicyFinding> strongestByCategory) {
        if (text == null || text.isBlank()) {
            return;
        }
        String normalized = normalizeText(text);
        String[] clauses = CLAUSE_SPLIT.split(normalized);

        for (String clause : clauses) {
            String trimmedClause = clause.trim();
            if (trimmedClause.isEmpty()) {
                continue;
            }
            for (CategoryRule rule : RULES) {
                evaluateRuleOnClause(trimmedClause, rule, strongestByCategory);
            }
        }
    }

    private void evaluateRuleOnClause(
            String clause,
            CategoryRule rule,
            Map<PolicyCategory, PolicyFinding> strongestByCategory
    ) {
        Matcher matcher = rule.pattern().matcher(clause);
        while (matcher.find()) {
            int start = matcher.start();
            int end = matcher.end();

            String prefix = clause.substring(Math.max(0, start - 32), start);
            String suffix = clause.substring(end, Math.min(clause.length(), end + 24));
            String window = clause.substring(Math.max(0, start - 36), Math.min(clause.length(), end + 36));

            boolean uncertain = UNCERTAINTY_CONTEXT.matcher(window).find();
            boolean negated = NEGATION_PREFIX.matcher(prefix).find() || NEGATION_SUFFIX.matcher(suffix).find();
            // Uncertainty always wins over negation (e.g., "not sure if gasoline-free" requires manual review).
            if (negated && !uncertain) {
                continue;
            }
            PolicySeverity severity = uncertain && rule.defaultSeverity() != PolicySeverity.ADVISORY
                    ? PolicySeverity.REVIEW_REQUIRED
                    : rule.defaultSeverity();
            String ruleCode = severity == PolicySeverity.REVIEW_REQUIRED
                    ? rule.ruleCode() + "_REVIEW"
                    : rule.ruleCode();
            String message = severity == PolicySeverity.REVIEW_REQUIRED
                    ? rule.uncertainMessage()
                    : rule.defaultMessage();

            PolicyFinding candidate = new PolicyFinding(rule.category(), severity, ruleCode, message);
            strongestByCategory.merge(rule.category(), candidate, (existing, incoming) ->
                    incoming.severity().rank() > existing.severity().rank() ? incoming : existing
            );
        }
    }

    private String normalizeText(String input) {
        String nfkc = Normalizer.normalize(input, Normalizer.Form.NFKC);
        // Preserve newline boundaries so CLAUSE_SPLIT isolates separate lines cleanly.
        return nfkc
                .replace('\u2010', '-')
                .replace('\u2011', '-')
                .replace('\u2012', '-')
                .replace('\u2013', '-')
                .replace('\u2014', ' ')
                .replaceAll("[\\t\\x0B\\f ]+", " ")
                .toLowerCase(Locale.ROOT)
                .trim();
    }

    private record CategoryRule(
            PolicyCategory category,
            PolicySeverity defaultSeverity,
            String ruleCode,
            Pattern pattern,
            String defaultMessage,
            String uncertainMessage
    ) {
    }
}
