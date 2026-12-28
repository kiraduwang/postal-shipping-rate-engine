package com.shiprule.clerk;

import com.shiprule.config.DomainConstraints;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public class ClerkIntakeForm {

    @Size(max = 4000, message = "Raw intake text must be at most 4000 characters")
    private String rawIntakeText = "";

    @Pattern(regexp = "^$|^[0-9]{5}(-[0-9]{4})?$", message = "Origin ZIP must match 5-digit ZIP or ZIP+4 format")
    private String originZip = "";

    @Pattern(regexp = "^$|^[0-9]{5}(-[0-9]{4})?$", message = "Destination ZIP must match 5-digit ZIP or ZIP+4 format")
    private String destinationZip = "";

    @Min(value = 1, message = "Weight must be at least 1 ounce")
    @Max(value = DomainConstraints.MAX_WEIGHT_OZ, message = "Weight exceeds supported bounds")
    private Integer weightOz;

    @Min(value = 1, message = "Length must be at least 1 inch")
    @Max(value = DomainConstraints.MAX_DIMENSION_IN, message = "Length exceeds maximum allowed dimension")
    private Integer lengthIn;

    @Min(value = 1, message = "Width must be at least 1 inch")
    @Max(value = DomainConstraints.MAX_DIMENSION_IN, message = "Width exceeds maximum allowed dimension")
    private Integer widthIn;

    @Min(value = 1, message = "Height must be at least 1 inch")
    @Max(value = DomainConstraints.MAX_DIMENSION_IN, message = "Height exceeds maximum allowed dimension")
    private Integer heightIn;

    @Size(max = 1000, message = "Contents description must be at most 1000 characters")
    private String contentsDescription = "";

    /**
     * Preserves verification requirement across Compare Rates Only refreshes when automated
     * extraction supplied pricing-critical fields.
     */
    private boolean pendingVerification;

    public String getRawIntakeText() {
        return rawIntakeText;
    }

    public void setRawIntakeText(String rawIntakeText) {
        this.rawIntakeText = rawIntakeText == null ? "" : rawIntakeText;
    }

    public String getOriginZip() {
        return originZip;
    }

    public void setOriginZip(String originZip) {
        this.originZip = originZip == null ? "" : originZip.trim();
    }

    public String getDestinationZip() {
        return destinationZip;
    }

    public void setDestinationZip(String destinationZip) {
        this.destinationZip = destinationZip == null ? "" : destinationZip.trim();
    }

    public Integer getWeightOz() {
        return weightOz;
    }

    public void setWeightOz(Integer weightOz) {
        this.weightOz = weightOz;
    }

    public Integer getLengthIn() {
        return lengthIn;
    }

    public void setLengthIn(Integer lengthIn) {
        this.lengthIn = lengthIn;
    }

    public Integer getWidthIn() {
        return widthIn;
    }

    public void setWidthIn(Integer widthIn) {
        this.widthIn = widthIn;
    }

    public Integer getHeightIn() {
        return heightIn;
    }

    public void setHeightIn(Integer heightIn) {
        this.heightIn = heightIn;
    }

    public String getContentsDescription() {
        return contentsDescription;
    }

    public void setContentsDescription(String contentsDescription) {
        this.contentsDescription = contentsDescription == null ? "" : contentsDescription;
    }

    public boolean isPendingVerification() {
        return pendingVerification;
    }

    public void setPendingVerification(boolean pendingVerification) {
        this.pendingVerification = pendingVerification;
    }
}
