package com.shiprule.policy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class PolicyScreenerTest {

    private final PolicyScreener screener = new PolicyScreener();

    @Test
    void distinguishesNotScreenedFromClear() {
        PolicyScreeningResult empty = screener.screen("", "   ");
        assertThat(empty.status()).isEqualTo(ScreeningStatus.NOT_SCREENED);
        assertThat(empty.screened()).isFalse();
        assertThat(empty.findings()).isEmpty();

        PolicyScreeningResult clear = screener.screen("Two cotton t-shirts", "Cotton apparel");
        assertThat(clear.status()).isEqualTo(ScreeningStatus.CLEAR);
        assertThat(clear.screened()).isTrue();
        assertThat(clear.findings()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Spare lithium-ion battery",
            "Li-ion power bank",
            "power-bank",
            "loose-batteries",
            "vape cartridge",
            "e-cigarette kit"
    })
    void flagsLithiumAndHyphenatedBatteryVariantsAsSurfaceOnly(String input) {
        PolicyScreeningResult result = screener.screen(input, "");
        assertThat(result.status()).isEqualTo(ScreeningStatus.SURFACE_ONLY);
        assertThat(result.surfaceOnly()).isTrue();
        assertThat(result.requiresConfirmation()).isTrue();
        assertThat(result.findings()).extracting(PolicyFinding::category)
                .contains(PolicyCategory.LITHIUM_BATTERY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"spray-paint", "aerosol can", "dry-ice pack", "perfume bottle"})
    void flagsHyphenatedFlammableAndAerosolItemsAsSurfaceOnly(String input) {
        PolicyScreeningResult result = screener.screen(input, "");
        assertThat(result.status()).isEqualTo(ScreeningStatus.SURFACE_ONLY);
        assertThat(result.findings()).extracting(PolicyFinding::category)
                .contains(PolicyCategory.FLAMMABLE_AEROSOL);
    }

    @Test
    void retainsCombinedFindingsAndStrictPrecedence() {
        PolicyScreeningResult surfaceAndAdvisory = screener.screen("Perfume and fragile glass", "");
        assertThat(surfaceAndAdvisory.status()).isEqualTo(ScreeningStatus.SURFACE_ONLY);
        assertThat(surfaceAndAdvisory.findings()).extracting(PolicyFinding::category)
                .containsExactlyInAnyOrder(PolicyCategory.FLAMMABLE_AEROSOL, PolicyCategory.PERISHABLE_OR_LIQUID);

        PolicyScreeningResult prohibitedAndSurface = screener.screen("Gasoline and spare battery", "");
        assertThat(prohibitedAndSurface.status()).isEqualTo(ScreeningStatus.PROHIBITED);
        assertThat(prohibitedAndSurface.prohibited()).isTrue();
        assertThat(prohibitedAndSurface.requiresConfirmation()).isFalse();
        assertThat(prohibitedAndSurface.findings()).extracting(PolicyFinding::category)
                .containsExactly(PolicyCategory.PROHIBITED_HAZMAT, PolicyCategory.LITHIUM_BATTERY);
    }

    @Test
    void handlesNegationCoordinatedListsDoubleNegationAndAmbiguousFreeCorrectly() {
        assertThat(screener.screen("No lithium batteries included", "").status()).isEqualTo(ScreeningStatus.CLEAR);
        assertThat(screener.screen("Lithium-free toy", "").status()).isEqualTo(ScreeningStatus.CLEAR);
        assertThat(screener.screen("Gasoline-free cleaning product", "").status()).isEqualTo(ScreeningStatus.CLEAR);
        assertThat(screener.screen("No gasoline or fireworks", "").status()).isEqualTo(ScreeningStatus.CLEAR);

        // Ambiguous phrases and double-negations must route to manual review rather than clearing silently (B1)
        assertThat(screener.screen("gasoline free sample", "").status()).isEqualTo(ScreeningStatus.REVIEW_REQUIRED);
        assertThat(screener.screen("no gasoline-free alternatives", "").status()).isEqualTo(ScreeningStatus.REVIEW_REQUIRED);
        assertThat(screener.screen("not gasoline-free", "").status()).isEqualTo(ScreeningStatus.REVIEW_REQUIRED);
        assertThat(screener.screen("not free of gasoline", "").status()).isEqualTo(ScreeningStatus.REVIEW_REQUIRED);
        assertThat(screener.screen("isn't free of gasoline", "").status()).isEqualTo(ScreeningStatus.REVIEW_REQUIRED);
        assertThat(screener.screen("aren't gasoline-free", "").status()).isEqualTo(ScreeningStatus.REVIEW_REQUIRED);
        assertThat(screener.screen("Not sure if gasoline-free", "").status()).isEqualTo(ScreeningStatus.REVIEW_REQUIRED);

        // Plural prohibited nouns and exception clauses remain PROHIBITED
        assertThat(screener.screen("corrosives", "").status()).isEqualTo(ScreeningStatus.PROHIBITED);
        assertThat(screener.screen("No fireworks except gasoline", "").status()).isEqualTo(ScreeningStatus.PROHIBITED);

        // Negation must never leak across clauses/lines or unrelated nouns
        assertThat(screener.screen("No perfume, but contains butane", "").status()).isEqualTo(ScreeningStatus.SURFACE_ONLY);
        assertThat(screener.screen("No perfume plus butane", "").status()).isEqualTo(ScreeningStatus.SURFACE_ONLY);
        assertThat(screener.screen("No box with gasoline", "").status()).isEqualTo(ScreeningStatus.PROHIBITED);
        assertThat(screener.screen("No perfume\nContains gasoline", "").status()).isEqualTo(ScreeningStatus.PROHIBITED);
    }

    @Test
    void scopesDecorativeModifiersNarrowlySoUnrelatedWordsCannotDowngradeProhibitedHazmat() {
        PolicyScreeningResult decorativeFireworks = screener.screen("Fireworks decoration on shirt", "");
        assertThat(decorativeFireworks.status()).isEqualTo(ScreeningStatus.REVIEW_REQUIRED);

        PolicyScreeningResult unrelatedPrinted = screener.screen("printed manual and gasoline", "");
        assertThat(unrelatedPrinted.status()).isEqualTo(ScreeningStatus.PROHIBITED);
        assertThat(unrelatedPrinted.prohibited()).isTrue();
    }

    @Test
    void screensRawAndStructuredTextIndependentlySoSanitizedOutputCannotHideRawHazard() {
        PolicyScreeningResult result = screener.screen("Gift box with spare lithium battery", "Cotton shirts");
        assertThat(result.status()).isEqualTo(ScreeningStatus.SURFACE_ONLY);
        assertThat(result.findings()).extracting(PolicyFinding::category)
                .containsExactly(PolicyCategory.LITHIUM_BATTERY);
    }
}
