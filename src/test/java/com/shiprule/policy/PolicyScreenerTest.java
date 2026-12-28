package com.shiprule.policy;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PolicyScreenerTest {

    private final PolicyScreener screener = new PolicyScreener();

    @Test
    void clearsHarmlessStandardShipment() {
        PolicyScreeningResult result = screener.screen("Two cotton t-shirts", "Cotton apparel");
        assertThat(result.findings()).isEmpty();
        assertThat(result.prohibited()).isFalse();
        assertThat(result.surfaceOnly()).isFalse();
        assertThat(result.requiresConfirmation()).isFalse();
        assertThat(result.requiresManualReview()).isFalse();
    }

    @Test
    void flagsLithiumBatteriesAndPowerBanksAsSurfaceOnly() {
        PolicyScreeningResult lithium = screener.screen("Spare lithium-ion battery", "");
        assertThat(lithium.surfaceOnly()).isTrue();
        assertThat(lithium.requiresConfirmation()).isTrue();
        assertThat(lithium.prohibited()).isFalse();
        assertThat(lithium.findings()).extracting(PolicyFinding::category)
                .containsExactly(PolicyCategory.LITHIUM_BATTERY);

        PolicyScreeningResult powerBank = screener.screen("", "Li-ion power bank");
        assertThat(powerBank.surfaceOnly()).isTrue();
        assertThat(powerBank.findings()).extracting(PolicyFinding::category)
                .containsExactly(PolicyCategory.LITHIUM_BATTERY);
    }

    @Test
    void retainsCombinedSurfaceOnlyAndAdvisoryFindings() {
        PolicyScreeningResult result = screener.screen("Perfume and fragile glass", "");
        assertThat(result.surfaceOnly()).isTrue();
        assertThat(result.requiresConfirmation()).isTrue();
        assertThat(result.findings()).extracting(PolicyFinding::category)
                .containsExactlyInAnyOrder(PolicyCategory.FLAMMABLE_AEROSOL, PolicyCategory.PERISHABLE_OR_LIQUID);
    }

    @Test
    void retainsBothProhibitedAndSurfaceFindingsWithProhibitedPrecedence() {
        PolicyScreeningResult result = screener.screen("Gasoline and spare battery", "");
        assertThat(result.prohibited()).isTrue();
        assertThat(result.surfaceOnly()).isTrue();
        assertThat(result.requiresConfirmation()).isFalse();
        assertThat(result.findings()).extracting(PolicyFinding::category)
                .containsExactly(PolicyCategory.PROHIBITED_HAZMAT, PolicyCategory.LITHIUM_BATTERY);
    }

    @Test
    void respectsLocalNegationWithoutSuppressingHazardsAcrossClausesOrLines() {
        assertThat(screener.screen("No lithium batteries included", "").findings()).isEmpty();
        assertThat(screener.screen("Lithium-free toy", "").findings()).isEmpty();

        PolicyScreeningResult mixedBut = screener.screen("No perfume, but contains butane", "");
        assertThat(mixedBut.surfaceOnly()).isTrue();
        assertThat(mixedBut.findings()).extracting(PolicyFinding::category)
                .containsExactly(PolicyCategory.FLAMMABLE_AEROSOL);

        PolicyScreeningResult mixedPlus = screener.screen("No perfume plus butane", "");
        assertThat(mixedPlus.surfaceOnly()).isTrue();
        assertThat(mixedPlus.findings()).extracting(PolicyFinding::category)
                .containsExactly(PolicyCategory.FLAMMABLE_AEROSOL);

        PolicyScreeningResult noBoxGasoline = screener.screen("No box with gasoline", "");
        assertThat(noBoxGasoline.prohibited()).isTrue();

        PolicyScreeningResult multilineGasoline = screener.screen("No perfume\nContains gasoline", "");
        assertThat(multilineGasoline.prohibited()).isTrue();
    }

    @Test
    void routesAmbiguousOrDecorativeHazardReferencesToManualReview() {
        PolicyScreeningResult possiblyLithium = screener.screen("Possibly contains lithium", "");
        assertThat(possiblyLithium.requiresManualReview()).isTrue();
        assertThat(possiblyLithium.findings()).extracting(PolicyFinding::severity)
                .containsExactly(PolicySeverity.REVIEW_REQUIRED);

        PolicyScreeningResult notSureFireworks = screener.screen("Not sure about fireworks", "");
        assertThat(notSureFireworks.requiresManualReview()).isTrue();
        assertThat(notSureFireworks.findings()).extracting(PolicyFinding::severity)
                .containsExactly(PolicySeverity.REVIEW_REQUIRED);

        PolicyScreeningResult uncertainNegation = screener.screen("Not sure if gasoline-free", "");
        assertThat(uncertainNegation.requiresManualReview()).isTrue();
        assertThat(uncertainNegation.findings()).extracting(PolicyFinding::severity)
                .containsExactly(PolicySeverity.REVIEW_REQUIRED);

        PolicyScreeningResult printedFireworks = screener.screen("Fireworks decoration printed on shirt", "");
        assertThat(printedFireworks.requiresManualReview()).isTrue();
        assertThat(printedFireworks.prohibited()).isFalse();
        assertThat(printedFireworks.findings()).extracting(PolicyFinding::severity)
                .containsExactly(PolicySeverity.REVIEW_REQUIRED);
    }

    @Test
    void screensRawAndStructuredTextIndependentlySoSanitizedOutputCannotHideRawHazard() {
        PolicyScreeningResult result = screener.screen(
                "Gift box with spare lithium battery",
                "Cotton shirts"
        );
        assertThat(result.surfaceOnly()).isTrue();
        assertThat(result.findings()).extracting(PolicyFinding::category)
                .containsExactly(PolicyCategory.LITHIUM_BATTERY);
    }
}
