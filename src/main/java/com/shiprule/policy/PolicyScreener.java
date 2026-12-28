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

    public static final String POLICY_VERSION = "2.0";

    private static final Pattern CLAUSE_SPLIT = Pattern.compile(
            "(?i)(?:[,;.\\r\\n]+|\\b(?:but|however|except|although|plus)\\b)"
    );

    // Direct local negation immediately preceding the hazard term.
    private static final Pattern NEGATION_PREFIX = Pattern.compile(
            "(?i)(?:\\b(?:no|without|zero|excluding|free\\s+of|does\\s+not\\s+contain|contains\\s+no)\\s+(?:any\\s+)?$|\\bnon-$)"
    );

    // Negated exclusion before a negation prefix (e.g. "not free of gasoline", "isn't free of gasoline", "cannot be without lithium").
    private static final Pattern NEGATED_EXCLUSION_PREFIX = Pattern.compile(
            "(?i)\\b(?:not|never|hardly|scarcely|no|isn['’]t|aren['’]t|wasn['’]t|weren['’]t|can['’]t|cannot|doesn['’]t|don['’]t|is\\s+not|are\\s+not|cannot\\s+be|not\\s+verified)\\s+(?:be\\s+)?(?:free\\s+of|without|excluding|exempt\\s+from|non-)\\s*(?:any\\s+)?$"
    );

    // "not <hazard>-free" or "isn't <hazard>-free" where negation directly precedes the hazard and "-free" follows it.
    private static final Pattern NOT_BEFORE_TERM = Pattern.compile(
            "(?i)\\b(?:not|never|hardly|scarcely|isn['’]t|aren['’]t|wasn['’]t|weren['’]t|can['’]t|cannot|is\\s+not|are\\s+not|cannot\\s+be|not\\s+verified)\\s+(?:be\\s+)?(?:any\\s+)?$"
    );

    // Coordinated negation within one simple list phrase (e.g. "no gasoline or fireworks").
    private static final Pattern COORDINATED_NEGATION_PREFIX = Pattern.compile(
            "(?i)\\b(?:no|without|zero|excluding|does\\s+not\\s+contain|contains\\s+no)\\s+[a-z0-9\\s-]{1,40}\\s+(?:or|nor)\\s+(?:any\\s+)?$"
    );

    // Unambiguous suffix negation (hyphenated "-free", "excluded", "removed").
    // Bare "free" without hyphen (e.g. "gasoline free sample") is intentionally NOT treated as clean negation.
    private static final Pattern NEGATION_SUFFIX = Pattern.compile(
            "(?i)^(?:\\s*-\\s*free\\b|\\s+excluded\\b|\\s+removed\\b)"
    );

    // Ambiguous bare "free" immediately after a hazard term (e.g. "gasoline free sample").
    private static final Pattern AMBIGUOUS_FREE_SUFFIX = Pattern.compile(
            "(?i)^\\s+free\\b"
    );

    // General uncertainty terms in the local clause window.
    private static final Pattern UNCERTAINTY_CONTEXT = Pattern.compile(
            "(?i)\\b(?:possibly|maybe|might|may\\s+contain|unknown|unsure|unclear|unverified|suspected|"
                    + "not\\s+sure|cannot\\s+confirm|not\\s+certain)\\b"
    );

    // Decorative modifiers apply only when directly modifying the hazard noun phrase (never across "and"/"with").
    private static final Pattern DECORATIVE_PREFIX = Pattern.compile(
            "(?i)\\b(?:decoration|decorative|printed|print|themed|pattern|replica|graphic|design)(?:\\s+|-)$"
    );
    private static final Pattern DECORATIVE_SUFFIX = Pattern.compile(
            "(?i)^(?:\\s+|-)(?:decoration|decorative|printed|print|themed|pattern|replica|graphic|design)\\b"
    );

    private static final List<CategoryRule> RULES = List.of(
            new CategoryRule(
                    PolicyCategory.PROHIBITED_HAZMAT,
                    PolicySeverity.PROHIBITED,
                    "POLICY_PROHIBITED_HAZMAT",
                    Pattern.compile("(?i)\\b(?:gasoline|petrol|fireworks?|ammunitions?|ammo|explosives?|dynamite|bleach(?:es)?|mercury|acids?|corrosives?)\\b"),
                    "ShipRule illustrative policy prohibits this hazardous material across all domestic services. Refuse or escalate for manual compliance review.",
                    "Ambiguous hazardous-material reference detected; route to manual review before accepting shipment."
            ),
            new CategoryRule(
                    PolicyCategory.LITHIUM_BATTERY,
                    PolicySeverity.SURFACE_ONLY,
                    "POLICY_LITHIUM_SURFACE_ONLY",
                    Pattern.compile("(?i)\\b(?:lithium(?:[-\\s]+ion|[-\\s]+metal)?(?:[-\\s]+batter(?:y|ies))?|li[-\\s]?ion|power[-\\s]*banks?|spare[-\\s]+batter(?:y|ies)|loose[-\\s]+batter(?:y|ies)|vapes?|e[-\\s]?cigarettes?)\\b"),
                    "Air-eligible services are restricted for lithium-battery contents under ShipRule illustrative policy. Use a surface-eligible service with clerk confirmation.",
                    "Uncertain lithium-battery reference detected; confirm contents or route to manual review."
            ),
            new CategoryRule(
                    PolicyCategory.FLAMMABLE_AEROSOL,
                    PolicySeverity.SURFACE_ONLY,
                    "POLICY_FLAMMABLE_SURFACE_ONLY",
                    Pattern.compile("(?i)\\b(?:aerosols?|spray[-\\s]+paints?|lighter[-\\s]+fluid|butane|propane|perfumes?|colognes?|acetone|nail[-\\s]+polish[-\\s]+remover|flammables?|dry[-\\s]+ice)\\b"),
                    "Air-eligible services are restricted for flammable, aerosol, or dry-ice items under ShipRule illustrative policy. Use a surface-eligible service with clerk confirmation.",
                    "Uncertain flammable or aerosol reference detected; confirm formulation or route to manual review."
            ),
            new CategoryRule(
                    PolicyCategory.PERISHABLE_OR_LIQUID,
                    PolicySeverity.ADVISORY,
                    "POLICY_SPECIAL_HANDLING_ADVISORY",
                    Pattern.compile("(?i)\\b(?:perishables?|live[-\\s]+plants?|liquids?|fragile[-\\s]+glass|glassware|fragile)\\b"),
                    "Advisory: Special handling recommended (leak-proof packaging or cushioning for liquids, perishables, or fragile items).",
                    "Advisory: Possible fragile, liquid, or perishable reference detected; verify packaging before acceptance."
            )
    );

    public PolicyScreeningResult screen(String rawIntakeText, String structuredContents) {
        boolean hasText = (rawIntakeText != null && !rawIntakeText.isBlank())
                || (structuredContents != null && !structuredContents.isBlank());
        if (!hasText) {
            return PolicyScreeningResult.notScreened();
        }

        Map<PolicyCategory, PolicyFinding> strongestByCategory = new LinkedHashMap<>();
        screenSingleText(rawIntakeText, strongestByCategory);
        screenSingleText(structuredContents, strongestByCategory);

        List<PolicyFinding> sorted = new ArrayList<>(strongestByCategory.values());
        sorted.sort(Comparator.comparingInt((PolicyFinding f) -> f.severity().rank()).reversed()
                .thenComparing(f -> f.category().name()));
        return PolicyScreeningResult.fromFindings(true, sorted);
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

            String prefix = clause.substring(Math.max(0, start - 64), start);
            String immediatePrefix = clause.substring(Math.max(0, start - 20), start);
            String suffix = clause.substring(end, Math.min(clause.length(), end + 24));
            String window = clause.substring(Math.max(0, start - 36), Math.min(clause.length(), end + 36));

            boolean negatedExclusion = NEGATED_EXCLUSION_PREFIX.matcher(prefix).find();
            boolean prefixNegated = !negatedExclusion
                    && (NEGATION_PREFIX.matcher(prefix).find() || COORDINATED_NEGATION_PREFIX.matcher(prefix).find());
            boolean suffixNegated = NEGATION_SUFFIX.matcher(suffix).find();
            boolean notPlusSuffixNegated = suffixNegated && NOT_BEFORE_TERM.matcher(prefix).find();
            boolean doubleNegated = negatedExclusion || (prefixNegated && suffixNegated) || notPlusSuffixNegated;
            boolean ambiguousFree = !suffixNegated && AMBIGUOUS_FREE_SUFFIX.matcher(suffix).find();
            boolean decorative = DECORATIVE_PREFIX.matcher(immediatePrefix).find()
                    || DECORATIVE_SUFFIX.matcher(suffix).find();

            boolean uncertain = UNCERTAINTY_CONTEXT.matcher(window).find()
                    || doubleNegated
                    || ambiguousFree
                    || decorative;

            boolean cleanlyNegated = (prefixNegated || suffixNegated) && !doubleNegated && !uncertain;
            if (cleanlyNegated) {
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
