-- V6: Dimensional weight pricing metadata on rate_rules.
-- Illustrative USPS-inspired demonstration defaults: divisor 166, threshold 1,728 cubic inches (1 cu ft).

ALTER TABLE rate_rules
    ADD COLUMN dimensional_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN dimensional_divisor INTEGER NOT NULL DEFAULT 166,
    ADD COLUMN dimensional_threshold_cubic_in INTEGER NOT NULL DEFAULT 1728;

ALTER TABLE rate_rules
    ADD CONSTRAINT chk_dimensional_divisor CHECK (dimensional_divisor > 0),
    ADD CONSTRAINT chk_dimensional_threshold CHECK (dimensional_threshold_cubic_in >= 0);

UPDATE rate_rules
SET dimensional_enabled = TRUE
WHERE service_code IN ('GROUND_ADVANTAGE', 'PRIORITY_MAIL', 'PRIORITY_MAIL_EXPRESS');
