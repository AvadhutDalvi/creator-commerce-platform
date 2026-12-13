-- =====================================================
-- V11: Business Verification Foundation
-- Extends V2 verification_applications for business-profile
-- ownership, DRAFT applications, nullable submitted_at,
-- same-user/type resubmission links, and versioned checklists.
-- =====================================================


-- 1. CHECKLIST VERSIONS AND ITEMS
CREATE TABLE verification_checklist_versions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    version_number INTEGER NOT NULL
        CONSTRAINT chk_vcv_version_positive CHECK (version_number > 0),

    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT'
        CONSTRAINT chk_vcv_status CHECK (status IN ('DRAFT', 'ACTIVE', 'RETIRED')),

    title VARCHAR(150) NOT NULL
        CONSTRAINT chk_vcv_title_not_blank CHECK (LENGTH(TRIM(title)) > 0),

    description TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    activated_at TIMESTAMPTZ,
    retired_at TIMESTAMPTZ,

    CONSTRAINT uq_vcv_version_number UNIQUE (version_number),

    CONSTRAINT chk_vcv_status_timestamps CHECK (
        (status = 'DRAFT' AND activated_at IS NULL AND retired_at IS NULL)
        OR (status = 'ACTIVE' AND activated_at IS NOT NULL AND retired_at IS NULL)
        OR (
            status = 'RETIRED'
            AND activated_at IS NOT NULL
            AND retired_at IS NOT NULL
            AND retired_at >= activated_at
        )
    )
);

-- At most one checklist version may be ACTIVE at any time.
CREATE UNIQUE INDEX uq_vcv_single_active
    ON verification_checklist_versions ((1))
    WHERE status = 'ACTIVE';


CREATE TABLE verification_checklist_items (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    checklist_version_id UUID NOT NULL,

    document_type VARCHAR(60) NOT NULL
        CONSTRAINT chk_vci_document_type_not_blank CHECK (LENGTH(TRIM(document_type)) > 0),

    display_name VARCHAR(150) NOT NULL
        CONSTRAINT chk_vci_display_name_not_blank CHECK (LENGTH(TRIM(display_name)) > 0),

    description TEXT,

    is_required BOOLEAN NOT NULL DEFAULT TRUE,

    display_order INTEGER NOT NULL
        CONSTRAINT chk_vci_display_order_positive CHECK (display_order > 0),

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_vci_checklist_version
        FOREIGN KEY (checklist_version_id)
        REFERENCES verification_checklist_versions(id),

    CONSTRAINT uq_vci_version_document_type
        UNIQUE (checklist_version_id, document_type),

    CONSTRAINT uq_vci_version_display_order
        UNIQUE (checklist_version_id, display_order)
);

CREATE INDEX idx_vci_version_order
    ON verification_checklist_items (checklist_version_id, display_order);


-- Enforce checklist lifecycle transitions, non-empty activation,
-- and post-activation immutability.
CREATE OR REPLACE FUNCTION enforce_checklist_version_lifecycle()
RETURNS TRIGGER AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'DRAFT' THEN
            RAISE EXCEPTION
                'Checklist versions must be created in DRAFT status before activation'
                USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;

    IF TG_OP = 'DELETE' THEN
        IF OLD.status <> 'DRAFT' THEN
            RAISE EXCEPTION
                'Checklist version cannot be deleted after activation'
                USING ERRCODE = '23514';
        END IF;
        RETURN OLD;
    END IF;

    -- TG_OP = 'UPDATE'
    IF NEW.id IS DISTINCT FROM OLD.id THEN
        RAISE EXCEPTION
            'Checklist version id is immutable'
            USING ERRCODE = '23514';
    END IF;

    IF OLD.status = 'DRAFT' THEN
        IF NEW.status = 'DRAFT' THEN
            RETURN NEW;
        ELSIF NEW.status = 'ACTIVE' THEN
            IF NOT EXISTS (
                SELECT 1
                FROM verification_checklist_items
                WHERE checklist_version_id = NEW.id
            ) THEN
                RAISE EXCEPTION
                    'Checklist version % cannot become ACTIVE without at least one item',
                    NEW.id
                    USING ERRCODE = '23514';
            END IF;
            RETURN NEW;
        ELSE
            RAISE EXCEPTION
                'Checklist version in DRAFT status can only transition to ACTIVE'
                USING ERRCODE = '23514';
        END IF;
    END IF;

    -- Once ACTIVE or RETIRED, definition fields and activated_at are immutable.
    IF NEW.version_number IS DISTINCT FROM OLD.version_number
       OR NEW.title IS DISTINCT FROM OLD.title
       OR NEW.description IS DISTINCT FROM OLD.description
       OR NEW.created_at IS DISTINCT FROM OLD.created_at
       OR NEW.activated_at IS DISTINCT FROM OLD.activated_at THEN
        RAISE EXCEPTION
            'Checklist version metadata is immutable after activation'
            USING ERRCODE = '23514';
    END IF;

    IF OLD.status = 'ACTIVE' AND NEW.status = 'RETIRED' THEN
        RETURN NEW;
    END IF;

    IF OLD.status = 'ACTIVE' AND NEW.status = 'ACTIVE'
       AND NEW.retired_at IS NOT DISTINCT FROM OLD.retired_at THEN
        RETURN NEW;
    END IF;

    RAISE EXCEPTION
        'Invalid checklist version transition from % to %',
        OLD.status,
        NEW.status
        USING ERRCODE = '23514';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_vcv_lifecycle
    BEFORE INSERT OR UPDATE OR DELETE
    ON verification_checklist_versions
    FOR EACH ROW
    EXECUTE FUNCTION enforce_checklist_version_lifecycle();


-- Checklist items may only be added, edited, or removed while their version is DRAFT.
-- FOR SHARE on the parent version serializes item edits against concurrent activation.
CREATE OR REPLACE FUNCTION enforce_checklist_item_draft_only()
RETURNS TRIGGER AS $$
DECLARE
    target_version_id UUID;
    version_status VARCHAR(20);
BEGIN
    IF TG_OP = 'UPDATE' AND NEW.checklist_version_id IS DISTINCT FROM OLD.checklist_version_id THEN
        RAISE EXCEPTION
            'Checklist item cannot be moved to another checklist version'
            USING ERRCODE = '23514';
    END IF;

    target_version_id := CASE
        WHEN TG_OP = 'DELETE' THEN OLD.checklist_version_id
        ELSE NEW.checklist_version_id
    END;

    SELECT status
    INTO version_status
    FROM verification_checklist_versions
    WHERE id = target_version_id
    FOR SHARE;

    IF version_status IS NOT NULL AND version_status <> 'DRAFT' THEN
        RAISE EXCEPTION
            'Checklist items cannot be modified when checklist version status is %',
            version_status
            USING ERRCODE = '23514';
    END IF;

    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_vci_draft_only
    BEFORE INSERT OR UPDATE OR DELETE
    ON verification_checklist_items
    FOR EACH ROW
    EXECUTE FUNCTION enforce_checklist_item_draft_only();


-- 2. COMPOSITE PARENT KEY ON BUSINESS PROFILES
ALTER TABLE business_profiles
    ADD CONSTRAINT uq_business_profiles_id_user UNIQUE (id, user_id);


-- 3. EXTEND VERIFICATION APPLICATIONS
ALTER TABLE verification_applications
    ADD COLUMN business_profile_id UUID,
    ADD COLUMN checklist_version_id UUID;

ALTER TABLE verification_applications
    ADD CONSTRAINT fk_va_checklist_version
        FOREIGN KEY (checklist_version_id)
        REFERENCES verification_checklist_versions(id);

-- Backfill business_profile_id for existing BUSINESS applications.
UPDATE verification_applications va
SET business_profile_id = bp.id
FROM business_profiles bp
WHERE va.account_type = 'BUSINESS'
  AND va.business_profile_id IS NULL
  AND bp.user_id = va.user_id;


-- 4. PREFLIGHT DATA INTEGRITY CHECKS (FAIL SAFELY ON INVALID LEGACY DATA)
DO $$
DECLARE
    missing_profile_count BIGINT;
    invalid_timestamp_count BIGINT;
    invalid_previous_count BIGINT;
    duplicate_active_business_count BIGINT;
    status_check_name TEXT;
BEGIN
    SELECT COUNT(*)
    INTO missing_profile_count
    FROM verification_applications
    WHERE account_type = 'BUSINESS'
      AND business_profile_id IS NULL;

    IF missing_profile_count > 0 THEN
        RAISE EXCEPTION
            'V11 stopped: % BUSINESS verification_applications row(s) have no matching business_profiles row.',
            missing_profile_count;
    END IF;

    SELECT COUNT(*)
    INTO invalid_timestamp_count
    FROM verification_applications
    WHERE (status = 'DRAFT' AND (submitted_at IS NOT NULL OR reviewed_at IS NOT NULL))
       OR (status <> 'DRAFT' AND submitted_at IS NULL);

    IF invalid_timestamp_count > 0 THEN
        RAISE EXCEPTION
            'V11 stopped: % verification_applications row(s) violate status/submitted_at rules.',
            invalid_timestamp_count;
    END IF;

    SELECT COUNT(*)
    INTO invalid_previous_count
    FROM verification_applications child
    LEFT JOIN verification_applications parent
        ON parent.id = child.previous_application_id
    WHERE child.previous_application_id IS NOT NULL
      AND (
          child.previous_application_id = child.id
          OR parent.id IS NULL
          OR child.user_id <> parent.user_id
          OR child.account_type <> parent.account_type
      );

    IF invalid_previous_count > 0 THEN
        RAISE EXCEPTION
            'V11 stopped: % verification_applications row(s) have invalid, cross-user, or cross-type previous_application_id links.',
            invalid_previous_count;
    END IF;

    SELECT COUNT(*)
    INTO duplicate_active_business_count
    FROM (
        SELECT business_profile_id
        FROM verification_applications
        WHERE account_type = 'BUSINESS'
          AND status IN ('DRAFT', 'PENDING')
        GROUP BY business_profile_id
        HAVING COUNT(*) > 1
    ) duplicates;

    IF duplicate_active_business_count > 0 THEN
        RAISE EXCEPTION
            'V11 stopped: % business profile(s) already have multiple active (DRAFT/PENDING) verification applications.',
            duplicate_active_business_count;
    END IF;

    -- Locate and drop V2's inline status CHECK constraint safely.
    SELECT c.conname
    INTO status_check_name
    FROM pg_constraint c
    JOIN pg_class t ON t.oid = c.conrelid
    JOIN pg_namespace n ON n.oid = t.relnamespace
    WHERE n.nspname = current_schema()
      AND t.relname = 'verification_applications'
      AND c.contype = 'c'
      AND pg_get_constraintdef(c.oid) ~* '\mstatus\M'
      AND pg_get_constraintdef(c.oid) ~* '\mPENDING\M'
      AND pg_get_constraintdef(c.oid) ~* '\mAPPROVED\M'
      AND pg_get_constraintdef(c.oid) ~* '\mREJECTED\M'
      AND pg_get_constraintdef(c.oid) ~* '\mNEEDS_CHANGES\M'
    LIMIT 1;

    IF status_check_name IS NULL THEN
        RAISE EXCEPTION
            'V11 stopped: Could not locate existing status CHECK constraint on %.verification_applications.',
            current_schema();
    END IF;

    EXECUTE format(
        'ALTER TABLE verification_applications DROP CONSTRAINT %I',
        status_check_name
    );
END $$;


-- 5. APPLY NEW CONSTRAINTS AND INDEXES ON VERIFICATION APPLICATIONS
ALTER TABLE verification_applications
    ALTER COLUMN submitted_at DROP NOT NULL,
    ALTER COLUMN submitted_at DROP DEFAULT;

ALTER TABLE verification_applications
    ADD CONSTRAINT uq_va_id_user_type
        UNIQUE (id, user_id, account_type),

    ADD CONSTRAINT chk_va_status
        CHECK (
            status IN (
                'DRAFT',
                'PENDING',
                'APPROVED',
                'REJECTED',
                'NEEDS_CHANGES'
            )
        ),

    ADD CONSTRAINT chk_va_draft_business_only
        CHECK (
            status <> 'DRAFT'
            OR account_type = 'BUSINESS'
        ),

    ADD CONSTRAINT chk_va_status_timestamps
        CHECK (
            (status = 'DRAFT' AND submitted_at IS NULL AND reviewed_at IS NULL)
            OR (status <> 'DRAFT' AND submitted_at IS NOT NULL)
        ),

    ADD CONSTRAINT chk_va_account_type_business_profile
        CHECK (
            (account_type = 'BUSINESS' AND business_profile_id IS NOT NULL)
            OR (account_type = 'CREATOR' AND business_profile_id IS NULL)
        ),

    ADD CONSTRAINT fk_va_business_profile_owner
        FOREIGN KEY (business_profile_id, user_id)
        REFERENCES business_profiles(id, user_id),

    ADD CONSTRAINT chk_va_previous_not_self
        CHECK (
            previous_application_id IS NULL
            OR previous_application_id <> id
        );

ALTER TABLE verification_applications
    DROP CONSTRAINT fk_verification_applications_previous,
    ADD CONSTRAINT fk_va_previous_same_user_type
        FOREIGN KEY (previous_application_id, user_id, account_type)
        REFERENCES verification_applications(id, user_id, account_type);

-- Preserve V2's uq_verification_applications_pending_user for creator pending-only uniqueness.
-- Add a separate BUSINESS-only partial unique index covering DRAFT and PENDING.
CREATE UNIQUE INDEX uq_va_business_active_profile
    ON verification_applications (business_profile_id)
    WHERE account_type = 'BUSINESS'
      AND status IN ('DRAFT', 'PENDING');

CREATE INDEX idx_va_business_profile_created
    ON verification_applications (business_profile_id, created_at DESC)
    WHERE business_profile_id IS NOT NULL;

CREATE INDEX idx_va_previous_application
    ON verification_applications (previous_application_id)
    WHERE previous_application_id IS NOT NULL;
