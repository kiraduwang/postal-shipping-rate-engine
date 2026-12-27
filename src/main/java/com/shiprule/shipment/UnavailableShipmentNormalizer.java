package com.shiprule.shipment;

public class UnavailableShipmentNormalizer implements ShipmentNormalizer {

    private final String reason;

    public UnavailableShipmentNormalizer(String reason) {
        this.reason = reason;
    }

    @Override
    public NormalizedShipment normalize(String rawText) {
        throw new AiUnavailableException(reason);
    }
}
