package com.shiprule.pricing;

import com.shiprule.config.DomainConstraints;
import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import org.springframework.stereotype.Service;

@Service
public class PostalZoneService {

    private final PostalZoneJdbcRepository postalZoneJdbcRepository;

    public PostalZoneService(PostalZoneJdbcRepository postalZoneJdbcRepository) {
        this.postalZoneJdbcRepository = postalZoneJdbcRepository;
    }

    public ResolvedPostalRoute resolveRoute(String originZip, String destinationZip) {
        String originZip3 = extractZip3(originZip, "originZip");
        String destinationZip3 = extractZip3(destinationZip, "destinationZip");
        int zone = postalZoneJdbcRepository.findZone(originZip3, destinationZip3)
                .orElseThrow(() -> new DomainException(
                        ErrorCode.UNSUPPORTED_ROUTE,
                        "No illustrative postal zone route configured for ZIP3 corridor "
                                + originZip3 + " -> " + destinationZip3 + "."
                ));
        return new ResolvedPostalRoute(originZip3, destinationZip3, zone);
    }

    public int resolveZone(String originZip, String destinationZip) {
        return resolveRoute(originZip, destinationZip).postalZone();
    }

    public String extractZip3(String zip, String fieldName) {
        if (!DomainConstraints.isValidZip(zip)) {
            throw new DomainException(
                    ErrorCode.INVALID_REQUEST,
                    fieldName + " must match 5-digit ZIP or ZIP+4 format."
            );
        }
        return zip.trim().substring(0, 3);
    }

    public record ResolvedPostalRoute(String originZip3, String destinationZip3, int postalZone) {
    }
}
