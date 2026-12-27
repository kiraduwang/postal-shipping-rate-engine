package com.shiprule.pricing;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class RateLookupJdbcRepository {

    private static final String FIND_BY_SERVICE_CODE_SQL = """
            SELECT id,
                   service_code,
                   display_name,
                   base_rate_cents,
                   per_ounce_cents,
                   per_zone_cents,
                   max_weight_oz,
                   active,
                   version
            FROM rate_rules
            WHERE service_code = ?
            """;

    private static final RowMapper<RateSnapshot> ROW_MAPPER = (rs, rowNum) -> new RateSnapshot(
            rs.getLong("id"),
            rs.getString("service_code"),
            rs.getString("display_name"),
            rs.getInt("base_rate_cents"),
            rs.getInt("per_ounce_cents"),
            rs.getInt("per_zone_cents"),
            rs.getInt("max_weight_oz"),
            rs.getBoolean("active"),
            rs.getLong("version")
    );

    private final JdbcTemplate jdbcTemplate;

    public RateLookupJdbcRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<RateSnapshot> findByServiceCode(String serviceCode) {
        List<RateSnapshot> rows = jdbcTemplate.query(FIND_BY_SERVICE_CODE_SQL, ROW_MAPPER, serviceCode);
        return rows.stream().findFirst();
    }
}
