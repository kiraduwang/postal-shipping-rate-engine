package com.shiprule.pricing;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class RateLookupJdbcRepository {

    private static final String SELECT_COLUMNS = """
            SELECT id,
                   service_code,
                   display_name,
                   base_rate_cents,
                   per_ounce_cents,
                   per_zone_cents,
                   max_weight_oz,
                   active,
                   requires_air_eligibility,
                   dimensional_enabled,
                   dimensional_divisor,
                   dimensional_threshold_cubic_in,
                   version
            FROM rate_rules
            """;

    private static final String FIND_BY_SERVICE_CODE_SQL = SELECT_COLUMNS + """
            WHERE service_code = ?
            """;

    private static final String FIND_BY_SERVICE_CODE_FOR_SHARE_SQL = SELECT_COLUMNS + """
            WHERE service_code = ?
            FOR SHARE
            """;

    private static final String FIND_ALL_ACTIVE_SQL = SELECT_COLUMNS + """
            WHERE active = TRUE
            ORDER BY service_code ASC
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
            rs.getBoolean("requires_air_eligibility"),
            rs.getBoolean("dimensional_enabled"),
            rs.getInt("dimensional_divisor"),
            rs.getInt("dimensional_threshold_cubic_in"),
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

    /**
     * Acquires a PostgreSQL FOR SHARE row lock on the selected rule during strict policy-checked
     * issuance so concurrent admin edits cannot commit an updated version mid-issuance.
     */
    public Optional<RateSnapshot> findByServiceCodeForShare(String serviceCode) {
        List<RateSnapshot> rows = jdbcTemplate.query(FIND_BY_SERVICE_CODE_FOR_SHARE_SQL, ROW_MAPPER, serviceCode);
        return rows.stream().findFirst();
    }

    public List<RateSnapshot> findAllActive() {
        return jdbcTemplate.query(FIND_ALL_ACTIVE_SQL, ROW_MAPPER);
    }
}
