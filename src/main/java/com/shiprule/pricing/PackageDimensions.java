package com.shiprule.pricing;

import com.shiprule.config.DomainConstraints;
import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;

import java.io.Serializable;

/**
 * Validated whole-inch package dimensions for optional dimensional-weight calculation.
 */
public record PackageDimensions(
        int lengthIn,
        int widthIn,
        int heightIn
) implements Serializable {

    public PackageDimensions {
        if (lengthIn < 1 || lengthIn > DomainConstraints.MAX_DIMENSION_IN
                || widthIn < 1 || widthIn > DomainConstraints.MAX_DIMENSION_IN
                || heightIn < 1 || heightIn > DomainConstraints.MAX_DIMENSION_IN) {
            throw new DomainException(
                    ErrorCode.INVALID_REQUEST,
                    "Package dimensions (lengthIn, widthIn, heightIn) must each be whole inches between 1 and "
                            + DomainConstraints.MAX_DIMENSION_IN + "."
            );
        }
    }

    public static PackageDimensions fromNullable(Integer lengthIn, Integer widthIn, Integer heightIn) {
        boolean anyPresent = lengthIn != null || widthIn != null || heightIn != null;
        if (!anyPresent) {
            return null;
        }
        if (lengthIn == null || widthIn == null || heightIn == null) {
            throw new DomainException(
                    ErrorCode.INVALID_REQUEST,
                    "All three package dimensions (lengthIn, widthIn, heightIn) must be supplied together."
            );
        }
        return new PackageDimensions(lengthIn, widthIn, heightIn);
    }

    public long cubicInches() {
        return Math.multiplyExact(Math.multiplyExact((long) lengthIn, (long) widthIn), (long) heightIn);
    }
}
