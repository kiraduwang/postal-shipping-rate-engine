-- Add transport eligibility metadata for deterministic postal restriction enforcement.
-- Conservative default TRUE ensures newly added services require air-eligible contents
-- unless explicitly marked surface-only eligible (such as GROUND_ADVANTAGE).

ALTER TABLE rate_rules
    ADD COLUMN requires_air_eligibility BOOLEAN NOT NULL DEFAULT TRUE;

UPDATE rate_rules
SET requires_air_eligibility = FALSE
WHERE service_code = 'GROUND_ADVANTAGE';

COMMENT ON COLUMN rate_rules.requires_air_eligibility IS
    'Whether illustrative shipment policy requires air-eligible contents (e.g., Priority Mail / Priority Mail Express).';
