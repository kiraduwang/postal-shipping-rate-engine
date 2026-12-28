package com.shiprule.clerk;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class DeterministicIntakeParserTest {

    private final DeterministicIntakeParser parser = new DeterministicIntakeParser();

    @Test
    void parsesCompoundPoundsOuncesAndOptionalDimensionsAccurately() {
        var parsed = parser.parse("2 lb 8 oz box 24x18x12 in from Boston 02108 to Los Angeles 90001 - shirts");
        assertThat(parsed.originZip()).isEqualTo("02108");
        assertThat(parsed.destinationZip()).isEqualTo("90001");
        assertThat(parsed.weightOz()).isEqualTo(40);
        assertThat(parsed.weightStatus()).isEqualTo(DeterministicIntakeParser.WeightParseStatus.VALID);
        assertThat(parsed.lengthIn()).isEqualTo(24);
        assertThat(parsed.widthIn()).isEqualTo(18);
        assertThat(parsed.heightIn()).isEqualTo(12);
        assertThat(parsed.contentsDescription()).isEqualTo("shirts");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "1.5 lb from 02108 to 90001",
            "1/2 lb from 02108 to 90001",
            "1 / 2 lb from 02108 to 90001",
            "1 1/2 lb from 02108 to 90001",
            "2-3 lb from 02108 to 90001",
            "2 - 3 lb from 02108 to 90001",
            "2\u20133 lb from 02108 to 90001",
            "2 to 3 lb from 02108 to 90001",
            "-3 oz from 02108 to 90001",
            "- 2 lb from 02108 to 90001",
            "1,200 oz from 02108 to 90001",
            "1,5 lb from 02108 to 90001",
            "2 lb .5 oz from 02108 to 90001",
            "2 lb 1/2 oz from 02108 to 90001",
            "2 lb box containing 4 oz bottle from 02108 to 90001",
            "2 lb or 3 lb from 02108 to 90001"
    })
    void rejectsUnsupportedFractionalRangedNegativeAndAmbiguousWeights(String input) {
        var parsed = parser.parse(input);
        assertThat(parsed.weightOz()).isNull();
        assertThat(parsed.weightStatus()).isNotEqualTo(DeterministicIntakeParser.WeightParseStatus.VALID);
    }

    @Test
    void doesNotBorrowZipsAcrossClausesOrAcceptAlphanumericEmbeddedTokens() {
        var missingOrigin = parser.parse("2 lb from Boston to LA 90001");
        assertThat(missingOrigin.originZip()).isNull();
        assertThat(missingOrigin.destinationZip()).isEqualTo("90001");
        assertThat(missingOrigin.weightOz()).isEqualTo(32);

        var reversedMissingDest = parser.parse("to Boston from 02108");
        assertThat(reversedMissingDest.originZip()).isEqualTo("02108");
        assertThat(reversedMissingDest.destinationZip()).isNull();

        var embeddedAlpha = parser.parse("from A02108B to 90001");
        assertThat(embeddedAlpha.originZip()).isNull();
        assertThat(embeddedAlpha.destinationZip()).isEqualTo("90001");
    }

    @Test
    void rejectsUnsupportedMetricOrNonInchDimensionUnitsWhileAcceptingInches() {
        var cmBox = parser.parse("2 lb box 24 x 18 x 12 cm from 02108 to 90001 - shirts");
        assertThat(cmBox.lengthIn()).isNull();
        assertThat(cmBox.unsupportedDimensionUnit()).isTrue();

        var cmWithPeriod = parser.parse("2 lb box 24 x 18 x 12 cm. From 02108 to 90001 - shirts");
        assertThat(cmWithPeriod.lengthIn()).isNull();
        assertThat(cmWithPeriod.unsupportedDimensionUnit()).isTrue();

        var decimalDim = parser.parse("2 lb box 24x18x12.5 in from 02108 to 90001");
        assertThat(decimalDim.lengthIn()).isNull();

        var mmBox = parser.parse("2 lb box 24x18x12 mm from 02108 to 90001");
        assertThat(mmBox.lengthIn()).isNull();
        assertThat(mmBox.unsupportedDimensionUnit()).isTrue();

        var bareDims = parser.parse("2 lb 24x18x12 from 02108 to 90001 - foam pillows");
        assertThat(bareDims.lengthIn()).isEqualTo(24);
        assertThat(bareDims.widthIn()).isEqualTo(18);
        assertThat(bareDims.heightIn()).isEqualTo(12);
        assertThat(bareDims.unsupportedDimensionUnit()).isFalse();
    }
}
