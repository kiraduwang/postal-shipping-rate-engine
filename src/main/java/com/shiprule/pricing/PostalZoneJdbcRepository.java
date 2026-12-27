package com.shiprule.pricing;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class PostalZoneJdbcRepository {

    private static final String FIND_ZONE_SQL = """
            SELECT postal_zone
            FROM postal_zones
            WHERE origin_zip3 = ?
              AND destination_zip3 = ?
            """;

    private final JdbcTemplate jdbcTemplate;

    public PostalZoneJdbcRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<Integer> findZone(String originZip3, String destinationZip3) {
        List<Integer> rows = jdbcTemplate.query(
                FIND_ZONE_SQL,
                (rs, rowNum) -> rs.getInt("postal_zone"),
                originZip3,
                destinationZip3
        );
        return rows.stream().findFirst();
    }
}
