package com.shiprule.pricing;

import com.shiprule.error.DomainException;
import com.shiprule.error.ErrorCode;
import org.springframework.stereotype.Service;

import java.util.regex.Pattern;

@Service
public class PostalZoneService {

    private static final Pattern ZIP_PATTERN = Pattern.compile("^[0-9]{5}(-[0-9]{4})?$");

    private final PostalZoneJdbcRepository postalZoneJdbcRepository;

    public PostalZoneService(PostalZoneJdbcRepository postalZoneJdbcRepository) {
        this.postalZoneJdbcRepository = postalZoneJdbcRepository;
    }

    public int resolveZone(String originZip, String destinationZip) {
        String originZip3 = extractZip3(originZip, "originZip");
        String destinationZip3 = extractZip3(destinationZip, "destinationZip");
        return postalZoneJdbcRepository.findZone(originZip3, destinationZip3)
                .orElseThrow(() -> new DomainException(
                        ErrorCode.UNSUPPORTED_ROUTE,
                        "No illustrative postal zone route configured for ZIP3 corridor "
                                + originZip3 + " -> " + destinationZip3 + "."
                ));
    }

    public String extractZip3(String zip, String fieldName) {
        if (zip == null || !ZIP_PATTERN.matcher(zip.trim()).matches()) {
            throw new DomainException(
                    ErrorCode.INVALID_REQUEST,
                    fieldName + " must match 5-digit ZIP or ZIP+4 format."
            );
        }
        return zip.trim().substring(0, 3);
    }
}
