package com.shiprule.clerk;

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
    @Max(value = 16000, message = "Weight exceeds supported bounds")
    private Integer weightOz;

    @Size(max = 1000, message = "Contents description must be at most 1000 characters")
    private String contentsDescription = "";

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

    public String getContentsDescription() {
        return contentsDescription;
    }

    public void setContentsDescription(String contentsDescription) {
        this.contentsDescription = contentsDescription == null ? "" : contentsDescription;
    }
}
