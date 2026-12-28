package com.shiprule.pricing;

import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BillableWeightCalculatorTest {

    private final BillableWeightCalculator calculator = new BillableWeightCalculator();

    private final RateSnapshot dimEnabledRule = new RateSnapshot(
            1L, "GROUND_ADVANTAGE", "Ground Advantage",
            500, 25, 50, 1120, true, false, true, 166, 1728, 0L
    );

    private final RateSnapshot dimDisabledRule = new RateSnapshot(
            2L, "LEGACY", "Legacy",
            450, 20, 40, 256, true, true, false, 166, 1728, 0L
    );

    @Test
    void returnsActualWeightWhenDimensionsOmittedOrDisabled() {
        BillableWeight noDims = calculator.calculate(32, null, dimEnabledRule);
        assertThat(noDims.billableWeightOz()).isEqualTo(32);
        assertThat(noDims.dimensionalPricingApplied()).isFalse();
        assertThat(noDims.cubicInches()).isNull();

        BillableWeight disabled = calculator.calculate(32, new PackageDimensions(24, 18, 12), dimDisabledRule);
        assertThat(disabled.billableWeightOz()).isEqualTo(32);
        assertThat(disabled.cubicInches()).isEqualTo(5184L);
        assertThat(disabled.dimensionalPricingApplied()).isFalse();
    }

    @Test
    void evaluatesExactThresholdBoundaryAt1728And1729CubicInches() {
        // 12 x 12 x 12 = 1728 cu in (at threshold, not strictly above) -> actual weight
        BillableWeight atThreshold = calculator.calculate(16, new PackageDimensions(12, 12, 12), dimEnabledRule);
        assertThat(atThreshold.cubicInches()).isEqualTo(1728L);
        assertThat(atThreshold.dimensionalPricingApplied()).isFalse();
        assertThat(atThreshold.billableWeightOz()).isEqualTo(16);

        // 13 x 12 x 12 = 1872 cu in (> 1728) -> ceil(1872 / 166) = 12 lb = 192 oz
        BillableWeight aboveThreshold = calculator.calculate(16, new PackageDimensions(13, 12, 12), dimEnabledRule);
        assertThat(aboveThreshold.cubicInches()).isEqualTo(1872L);
        assertThat(aboveThreshold.dimensionalWeightOz()).isEqualTo(192);
        assertThat(aboveThreshold.billableWeightOz()).isEqualTo(192);
        assertThat(aboveThreshold.dimensionalPricingApplied()).isTrue();
    }

    @Test
    void computesOversized24x18x12BoxAt512OzAndKeepsHeavierActualWeight() {
        // 24 x 18 x 12 = 5184 cu in -> ceil(5184 / 166) = 32 lb = 512 oz
        BillableWeight oversized = calculator.calculate(32, new PackageDimensions(24, 18, 12), dimEnabledRule);
        assertThat(oversized.cubicInches()).isEqualTo(5184L);
        assertThat(oversized.dimensionalWeightOz()).isEqualTo(512);
        assertThat(oversized.billableWeightOz()).isEqualTo(512);
        assertThat(oversized.dimensionalPricingApplied()).isTrue();

        // Heavy 600 oz actual weight in same box -> bills at 600 oz actual, dimPricingApplied=false
        BillableWeight heavy = calculator.calculate(600, new PackageDimensions(24, 18, 12), dimEnabledRule);
        assertThat(heavy.dimensionalWeightOz()).isEqualTo(512);
        assertThat(heavy.billableWeightOz()).isEqualTo(600);
        assertThat(heavy.dimensionalPricingApplied()).isFalse();
    }

    @Test
    void doesNotOverRoundExactDivisorMultiples() {
        // 166 * 12 = 1992 cu in -> 12 x 166 (using divisor 100 on 2000 cu in = 20 lb exact = 320 oz)
        RateSnapshot exactRule = new RateSnapshot(
                1L, "TEST", "Test", 500, 25, 50, 1120, true, false, true, 100, 1000, 0L
        );
        BillableWeight exact = calculator.calculate(16, new PackageDimensions(20, 10, 10), exactRule);
        assertThat(exact.cubicInches()).isEqualTo(2000L);
        assertThat(exact.dimensionalWeightOz()).isEqualTo(320);
    }

    @Test
    void rejectsPartialOrOutOfBoundsDimensions() {
        assertThatThrownBy(() -> PackageDimensions.fromNullable(24, 18, null))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);

        assertThatThrownBy(() -> new PackageDimensions(0, 10, 10))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);

        assertThatThrownBy(() -> new PackageDimensions(109, 10, 10))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
    }
}
