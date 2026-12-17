-- Flyway runs this migration in one PostgreSQL transaction. Keep writers out
-- between the legacy check and index replacement. No history is rewritten.
LOCK TABLE verification_applications IN SHARE ROW EXCLUSIVE MODE;

DO $$
DECLARE
    conflict_count bigint;
    conflict_details text;
BEGIN
    WITH conflicts AS (
        SELECT business_profile_id,
               count(*) OVER (PARTITION BY business_profile_id) AS open_count,
               row_number() OVER (PARTITION BY business_profile_id ORDER BY created_at, id) AS position,
               id, status
        FROM verification_applications
        WHERE account_type = 'BUSINESS'
          AND status IN ('DRAFT', 'PENDING', 'NEEDS_CHANGES')
    ), profiles AS (
        SELECT business_profile_id, open_count,
               string_agg(format('%s [%s]', id, status), ', ' ORDER BY position) AS applications
        FROM conflicts
        WHERE open_count > 1 AND position <= 10
        GROUP BY business_profile_id, open_count
    )
    SELECT count(*),
           string_agg(format('Profile %s (%s open): %s', business_profile_id, open_count, applications),
                      E'\n' ORDER BY business_profile_id) FILTER (WHERE profile_number <= 10)
    INTO conflict_count, conflict_details
    FROM (SELECT profiles.*, row_number() OVER (ORDER BY business_profile_id) AS profile_number
          FROM profiles) ranked;

    IF conflict_count > 0 THEN
        RAISE EXCEPTION 'V12 stopped: conflicting open applications for % business profile(s)', conflict_count
            USING DETAIL = conflict_details,
                  HINT = 'Showing up to 10 profiles and 10 applications per profile. Resolve conflicts manually before retrying V12.';
    END IF;
END $$;

-- Keep the existing name for service conflict handling. V2 pending uniqueness is independent.
DROP INDEX uq_va_business_active_profile;

CREATE UNIQUE INDEX uq_va_business_active_profile
    ON verification_applications (business_profile_id)
    WHERE account_type = 'BUSINESS'
      AND status IN ('DRAFT', 'PENDING', 'NEEDS_CHANGES');
