package com.shiprule.shipment;

public record ShipmentNormalizeResponse(
        String status,
        NormalizedShipment shipment,
        String correlationId
) {
}
