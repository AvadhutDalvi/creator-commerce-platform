ALTER TABLE applications
    ALTER COLUMN proposed_amount_minor DROP NOT NULL,
    ALTER COLUMN currency DROP NOT NULL;

ALTER TABLE applications
    ADD CONSTRAINT chk_applications_compensation_pair
    CHECK (
        (proposed_amount_minor IS NULL AND currency IS NULL)
        OR
        (proposed_amount_minor IS NOT NULL AND currency IS NOT NULL)
    );
