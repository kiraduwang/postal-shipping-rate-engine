package com.shiprule.clerk;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DeterministicIntakeParserTest {

    private final DeterministicIntakeParser parser = new DeterministicIntakeParser();

    @Test
    void parsesCompoundPoundsAndOuncesAccurately() {
        var parsed = parser.parse("2 lb 8 oz from Boston 02108 to Los Angeles 90001 - shirts");
        assertThat(parsed.originZip()).isEqualTo("02108");
        assertThat(parsed.destinationZip()).isEqualTo("90001");
        assertThat(parsed.weightOz()).isEqualTo(40);
        assertThat(parsed.contentsDescription()).isEqualTo("shirts");
    }

    @Test
    void rejectsFractionalRangedNegativeAndAmbiguousMultipleWeights() {
        assertThat(parser.parse("1.5 lb from 02108 to 90001").weightOz()).isNull();
        assertThat(parser.parse("1/2 lb from 02108 to 90001").weightOz()).isNull();
        assertThat(parser.parse("1 / 2 lb from 02108 to 90001").weightOz()).isNull();
        assertThat(parser.parse("1 1/2 lb from 02108 to 90001").weightOz()).isNull();
        assertThat(parser.parse("2-3 lb from 02108 to 90001").weightOz()).isNull();
        assertThat(parser.parse("2 - 3 lb from 02108 to 90001").weightOz()).isNull();
        assertThat(parser.parse("2\u20133 lb from 02108 to 90001").weightOz()).isNull();
        assertThat(parser.parse("-3 oz from 02108 to 90001").weightOz()).isNull();
        assertThat(parser.parse("2 lb box containing 4 oz bottle from 02108 to 90001").weightOz()).isNull();
        assertThat(parser.parse("2 lb or 3 lb from 02108 to 90001").weightOz()).isNull();
    }

    @Test
    void doesNotBorrowZipsAcrossOriginAndDestinationClauses() {
        var missingOrigin = parser.parse("2 lb from Boston to LA 90001");
        assertThat(missingOrigin.originZip()).isNull();
        assertThat(missingOrigin.destinationZip()).isEqualTo("90001");
        assertThat(missingOrigin.weightOz()).isEqualTo(32);

        var reversedMissingDest = parser.parse("to Boston from 02108");
        assertThat(reversedMissingDest.originZip()).isEqualTo("02108");
        assertThat(reversedMissingDest.destinationZip()).isNull();
    }
}
