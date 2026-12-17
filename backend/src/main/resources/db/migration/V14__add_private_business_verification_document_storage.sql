-- V14: Managed business PDFs and durable upload reservations.
-- V2 also stores creator and historical documents with arbitrary keys and formats.
ALTER TABLE verification_documents
    ADD COLUMN document_status VARCHAR(20) NOT NULL DEFAULT 'LEGACY',
    ADD COLUMN storage_provider VARCHAR(30),
    ADD COLUMN provider_asset_id VARCHAR(255),
    ADD COLUMN resource_type VARCHAR(20),
    ADD COLUMN delivery_type VARCHAR(30),
    ADD COLUMN content_sha256 VARCHAR(64),
    ADD COLUMN replaces_document_id UUID,
    ADD COLUMN replaced_at TIMESTAMPTZ,
    ADD COLUMN asset_deleted_at TIMESTAMPTZ,

    ADD CONSTRAINT uq_vd_scope UNIQUE (id, verification_application_id, document_type),
    ADD CONSTRAINT fk_vd_predecessor FOREIGN KEY (replaces_document_id, verification_application_id, document_type)
        REFERENCES verification_documents (id, verification_application_id, document_type),
    ADD CONSTRAINT chk_vd_not_self CHECK (replaces_document_id <> id),
    ADD CONSTRAINT chk_vd_metadata CHECK ((
        (document_status = 'LEGACY' AND storage_provider IS NULL AND provider_asset_id IS NULL
            AND resource_type IS NULL AND delivery_type IS NULL AND content_sha256 IS NULL
            AND replaces_document_id IS NULL AND replaced_at IS NULL AND asset_deleted_at IS NULL)
        OR
        (document_status IN ('ACTIVE', 'REPLACED')
            AND document_type IN ('BUSINESS_CERTIFICATE', 'GST_CERTIFICATE', 'UDYAM_CERTIFICATE')
            AND content_type = 'application/pdf' AND size_bytes BETWEEN 1 AND 5242880
            AND storage_provider = 'CLOUDINARY' AND resource_type = 'image' AND delivery_type = 'authenticated'
            AND provider_asset_id ~ '^[A-Za-z0-9_-]+$'
            AND object_key ~ '^[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*$' AND length(object_key) <= 255
            AND content_sha256 ~ '^[0-9a-f]{64}$'
            AND ((document_status = 'ACTIVE' AND replaced_at IS NULL AND asset_deleted_at IS NULL)
              OR (document_status = 'REPLACED' AND replaced_at IS NOT NULL AND replaced_at >= uploaded_at
                  AND (asset_deleted_at IS NULL OR asset_deleted_at >= replaced_at)))))
        IS TRUE);

CREATE UNIQUE INDEX uq_vd_active_type ON verification_documents (verification_application_id, document_type)
    WHERE document_status = 'ACTIVE';
CREATE UNIQUE INDEX uq_vd_successor ON verification_documents (replaces_document_id)
    WHERE replaces_document_id IS NOT NULL;
CREATE UNIQUE INDEX uq_vd_asset ON verification_documents (storage_provider, provider_asset_id)
    WHERE storage_provider IS NOT NULL;
CREATE UNIQUE INDEX uq_vd_object ON verification_documents (storage_provider, object_key)
    WHERE storage_provider IS NOT NULL;

CREATE TABLE verification_document_upload_operations (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    verification_application_id UUID NOT NULL REFERENCES verification_applications(id),
    document_type VARCHAR(60) NOT NULL
        CHECK (document_type IN ('BUSINESS_CERTIFICATE', 'GST_CERTIFICATE', 'UDYAM_CERTIFICATE')),
    idempotency_key UUID NOT NULL,
    request_fingerprint VARCHAR(64) NOT NULL CHECK (request_fingerprint ~ '^[0-9a-f]{64}$'),
    file_name VARCHAR(255) NOT NULL,
    size_bytes BIGINT NOT NULL CHECK (size_bytes BETWEEN 1 AND 5242880),
    content_sha256 VARCHAR(64) NOT NULL CHECK (content_sha256 ~ '^[0-9a-f]{64}$'),
    storage_provider VARCHAR(30) NOT NULL CHECK (storage_provider = 'CLOUDINARY'),
    object_key VARCHAR(255) NOT NULL UNIQUE CHECK (object_key ~ '^[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*$'),
    provider_asset_id VARCHAR(255) UNIQUE CHECK (provider_asset_id ~ '^[A-Za-z0-9_-]+$'),
    replaces_document_id UUID,
    verification_document_id UUID UNIQUE,
    status VARCHAR(32) NOT NULL DEFAULT 'RESERVED'
        CHECK (status IN ('RESERVED', 'UPLOADING', 'RECONCILIATION_REQUIRED', 'COMPLETED',
                          'FAILED', 'CLEANUP_PENDING', 'CLEANED_UP')),
    attempt_count INTEGER NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    failure_category VARCHAR(40) CHECK (failure_category ~ '^[A-Z][A-Z0-9_]*$'),
    failure_code VARCHAR(64) CHECK (failure_code ~ '^[A-Z][A-Z0-9_]*$'),
    next_attempt_at TIMESTAMPTZ,
    locked_until TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMPTZ,

    CONSTRAINT uq_vduo_request UNIQUE (verification_application_id, idempotency_key),
    CONSTRAINT fk_vduo_target FOREIGN KEY (replaces_document_id, verification_application_id, document_type)
        REFERENCES verification_documents (id, verification_application_id, document_type),
    CONSTRAINT fk_vduo_result FOREIGN KEY (verification_document_id, verification_application_id, document_type)
        REFERENCES verification_documents (id, verification_application_id, document_type),
    CONSTRAINT chk_vduo_state CHECK (
        (status = 'COMPLETED') = (verification_document_id IS NOT NULL)
        AND (status IN ('COMPLETED', 'FAILED', 'CLEANED_UP')) = (completed_at IS NOT NULL)
        AND (status NOT IN ('COMPLETED', 'CLEANUP_PENDING', 'CLEANED_UP') OR provider_asset_id IS NOT NULL)
        AND (status NOT IN ('RESERVED', 'FAILED') OR provider_asset_id IS NULL)
        AND (failure_category IS NULL) = (failure_code IS NULL)
        AND (status NOT IN ('FAILED', 'RECONCILIATION_REQUIRED', 'CLEANUP_PENDING') OR failure_code IS NOT NULL)
        AND (completed_at IS NULL OR (locked_until IS NULL AND next_attempt_at IS NULL))
    )
);

CREATE UNIQUE INDEX uq_vduo_inflight ON verification_document_upload_operations
    (verification_application_id, document_type)
    WHERE status IN ('RESERVED', 'UPLOADING', 'RECONCILIATION_REQUIRED', 'CLEANUP_PENDING');
CREATE INDEX idx_vduo_recovery ON verification_document_upload_operations (next_attempt_at, locked_until, id)
    WHERE completed_at IS NULL;
CREATE INDEX idx_vduo_target ON verification_document_upload_operations (replaces_document_id)
    WHERE replaces_document_id IS NOT NULL;

-- Lock the parent only for short persistence writes. Recovery must remain possible
-- after the application leaves DRAFT.
CREATE FUNCTION require_business_document_draft(app UUID, code VARCHAR) RETURNS VOID
LANGUAGE plpgsql AS $$
BEGIN
    PERFORM 1 FROM verification_applications a
        JOIN verification_checklist_items i ON i.checklist_version_id = a.checklist_version_id
        WHERE a.id = app AND a.account_type = 'BUSINESS' AND a.status = 'DRAFT'
          AND i.document_type = code FOR UPDATE OF a;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Expected a business draft with a matching pinned checklist item' USING ERRCODE = '23514';
    END IF;
END $$;

CREATE FUNCTION guard_verification_document() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        IF OLD.document_status <> 'LEGACY' THEN
            RAISE EXCEPTION 'Managed document history cannot be deleted' USING ERRCODE = '23514';
        END IF;
        RETURN OLD;
    END IF;

    IF NEW.document_status = 'LEGACY' AND (TG_OP = 'INSERT' OR OLD.document_status = 'LEGACY') THEN
        IF EXISTS (SELECT 1 FROM verification_applications WHERE id = NEW.verification_application_id
                   AND account_type = 'BUSINESS' AND status = 'DRAFT') THEN
            RAISE EXCEPTION 'Business drafts require managed metadata' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;

    IF TG_OP = 'INSERT' THEN
        PERFORM require_business_document_draft(NEW.verification_application_id, NEW.document_type);
        IF NEW.document_status <> 'ACTIVE' OR EXISTS (
            SELECT 1 FROM verification_documents WHERE verification_application_id = NEW.verification_application_id
                AND document_type = NEW.document_type AND document_status = 'LEGACY'
        ) THEN
            RAISE EXCEPTION 'Invalid initial document state or unresolved legacy evidence' USING ERRCODE = '23514';
        END IF;
        IF NEW.replaces_document_id IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM verification_documents WHERE id = NEW.replaces_document_id AND document_status = 'REPLACED'
        ) THEN
            RAISE EXCEPTION 'Predecessor must already be marked replaced' USING ERRCODE = '23514';
        END IF;
    ELSIF OLD.document_status = 'ACTIVE' AND NEW.document_status = 'REPLACED'
        AND NEW.asset_deleted_at IS NULL
        AND (to_jsonb(NEW) - 'document_status' - 'replaced_at') = (to_jsonb(OLD) - 'document_status' - 'replaced_at') THEN
        PERFORM require_business_document_draft(OLD.verification_application_id, OLD.document_type);
    ELSIF OLD.document_status = 'REPLACED' AND OLD.asset_deleted_at IS NULL AND NEW.asset_deleted_at IS NOT NULL
        AND (to_jsonb(NEW) - 'asset_deleted_at') = (to_jsonb(OLD) - 'asset_deleted_at') THEN
        RETURN NEW;
    ELSE
        RAISE EXCEPTION 'Immutable document metadata or invalid state change' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_guard_verification_document BEFORE INSERT OR UPDATE OR DELETE ON verification_documents
    FOR EACH ROW EXECUTE FUNCTION guard_verification_document();

-- A replacement can flush the predecessor first, but both changes must commit together.
CREATE FUNCTION require_document_successor() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM verification_documents WHERE replaces_document_id = NEW.id) THEN
        RAISE EXCEPTION 'Replacement requires a successor' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE CONSTRAINT TRIGGER trg_document_successor AFTER UPDATE ON verification_documents
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW
    WHEN (OLD.document_status = 'ACTIVE' AND NEW.document_status = 'REPLACED')
    EXECUTE FUNCTION require_document_successor();

CREATE FUNCTION guard_upload_operation() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        PERFORM require_business_document_draft(NEW.verification_application_id, NEW.document_type);
        IF NEW.status <> 'RESERVED' OR EXISTS (
            SELECT 1 FROM verification_documents WHERE verification_application_id = NEW.verification_application_id
              AND document_type = NEW.document_type AND document_status = 'LEGACY'
        ) OR NEW.replaces_document_id IS DISTINCT FROM (
            SELECT id FROM verification_documents WHERE verification_application_id = NEW.verification_application_id
              AND document_type = NEW.document_type AND document_status = 'ACTIVE'
        ) THEN
            RAISE EXCEPTION 'Invalid reservation or stale replacement target' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;

    IF OLD.completed_at IS NOT NULL OR NEW.attempt_count < OLD.attempt_count
        OR (OLD.provider_asset_id IS NOT NULL AND NEW.provider_asset_id IS DISTINCT FROM OLD.provider_asset_id)
        OR ROW(NEW.id, NEW.verification_application_id, NEW.document_type, NEW.idempotency_key,
               NEW.request_fingerprint, NEW.file_name, NEW.size_bytes, NEW.content_sha256,
               NEW.storage_provider, NEW.object_key, NEW.replaces_document_id, NEW.created_at)
           IS DISTINCT FROM
           ROW(OLD.id, OLD.verification_application_id, OLD.document_type, OLD.idempotency_key,
               OLD.request_fingerprint, OLD.file_name, OLD.size_bytes, OLD.content_sha256,
               OLD.storage_provider, OLD.object_key, OLD.replaces_document_id, OLD.created_at)
        OR NOT (NEW.status = OLD.status
          OR (OLD.status = 'RESERVED' AND NEW.status IN ('UPLOADING', 'FAILED'))
          OR (OLD.status IN ('UPLOADING', 'RECONCILIATION_REQUIRED')
              AND NEW.status IN ('RECONCILIATION_REQUIRED', 'COMPLETED', 'FAILED', 'CLEANUP_PENDING'))
          OR (OLD.status = 'CLEANUP_PENDING' AND NEW.status = 'CLEANED_UP')) THEN
        RAISE EXCEPTION 'Invalid upload operation transition' USING ERRCODE = '23514';
    END IF;
    IF NEW.status = 'COMPLETED' AND NOT EXISTS (
        SELECT 1 FROM verification_documents d WHERE d.id = NEW.verification_document_id
          AND d.document_status = 'ACTIVE' AND d.provider_asset_id = NEW.provider_asset_id
          AND d.object_key = NEW.object_key AND d.content_sha256 = NEW.content_sha256
          AND d.size_bytes = NEW.size_bytes AND d.file_name = NEW.file_name
          AND d.replaces_document_id IS NOT DISTINCT FROM NEW.replaces_document_id
    ) THEN
        RAISE EXCEPTION 'Upload result does not match the reservation' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_guard_upload_operation BEFORE INSERT OR UPDATE ON verification_document_upload_operations
    FOR EACH ROW EXECUTE FUNCTION guard_upload_operation();
