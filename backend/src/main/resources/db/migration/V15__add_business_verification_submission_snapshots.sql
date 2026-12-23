-- Only new submissions participate. Existing pending applications are left intact.
CREATE TABLE verification_submissions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    verification_application_id UUID NOT NULL REFERENCES verification_applications(id),
    submission_number INTEGER NOT NULL CHECK (submission_number > 0),
    submitted_by_user_id UUID NOT NULL REFERENCES users(id),
    checklist_version_id UUID NOT NULL REFERENCES verification_checklist_versions(id),
    submitted_at TIMESTAMPTZ NOT NULL,
    finalized BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT uq_vs_round UNIQUE (verification_application_id, submission_number),
    CONSTRAINT uq_vs_scope UNIQUE (id, verification_application_id)
);

CREATE TABLE verification_submission_documents (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    submission_id UUID NOT NULL,
    verification_application_id UUID NOT NULL,
    verification_document_id UUID NOT NULL,
    document_type VARCHAR(60) NOT NULL,
    CONSTRAINT uq_vsd_type UNIQUE (submission_id, document_type),
    CONSTRAINT fk_vsd_submission FOREIGN KEY (submission_id, verification_application_id)
        REFERENCES verification_submissions(id, verification_application_id),
    CONSTRAINT fk_vsd_document FOREIGN KEY (verification_document_id, verification_application_id, document_type)
        REFERENCES verification_documents(id, verification_application_id, document_type)
);
CREATE INDEX idx_vsd_document ON verification_submission_documents(verification_document_id);
CREATE INDEX idx_vduo_unfinished_application ON verification_document_upload_operations(verification_application_id)
    WHERE completed_at IS NULL;

-- Only round one is available until a separate correction workflow is introduced.
CREATE FUNCTION guard_business_submission() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        PERFORM 1 FROM verification_applications a
        JOIN verification_checklist_versions v ON v.id = a.checklist_version_id
        WHERE a.id = NEW.verification_application_id AND a.account_type = 'BUSINESS'
          AND a.status = 'DRAFT' AND a.user_id = NEW.submitted_by_user_id
          AND a.checklist_version_id = NEW.checklist_version_id AND v.status IN ('ACTIVE','RETIRED')
        FOR UPDATE OF a;
        IF NOT FOUND OR NEW.finalized OR NEW.submission_number <> 1 THEN
            RAISE EXCEPTION 'Invalid business submission scope' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;
    IF TG_OP = 'UPDATE' AND NOT OLD.finalized AND NEW.finalized
        AND (to_jsonb(NEW) - 'finalized') = (to_jsonb(OLD) - 'finalized') THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'Immutable submission' USING ERRCODE = '23514';
END $$;

CREATE TRIGGER trg_submission_guard BEFORE INSERT OR UPDATE OR DELETE ON verification_submissions
    FOR EACH ROW EXECUTE FUNCTION guard_business_submission();

CREATE FUNCTION guard_submission_evidence() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        PERFORM 1 FROM verification_submissions
        WHERE id = NEW.submission_id AND NOT finalized FOR UPDATE;
        IF FOUND THEN
            RETURN NEW;
        END IF;
    END IF;
    RAISE EXCEPTION 'Immutable submission evidence' USING ERRCODE = '23514';
END $$;

CREATE TRIGGER trg_submission_evidence_guard BEFORE INSERT OR UPDATE OR DELETE ON verification_submission_documents
    FOR EACH ROW EXECUTE FUNCTION guard_submission_evidence();

-- Validate the final transaction state, independent of ORM flush ordering.
CREATE FUNCTION check_business_submission() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE
    app UUID := NEW.verification_application_id;
    pin UUID := NEW.checklist_version_id;
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM verification_submissions s
        JOIN verification_applications a ON a.id = s.verification_application_id
        WHERE s.id = NEW.id AND s.finalized AND a.status = 'PENDING' AND a.account_type = 'BUSINESS'
          AND a.user_id = s.submitted_by_user_id AND a.checklist_version_id = pin
          AND a.submitted_at = s.submitted_at AND a.reviewed_at IS NULL
    ) OR EXISTS (
        SELECT 1 FROM verification_document_upload_operations
        WHERE verification_application_id = app AND completed_at IS NULL
    ) THEN
        RAISE EXCEPTION 'Incomplete submission transition' USING ERRCODE = '23514';
    END IF;

    -- Exact set equality includes optional active evidence and excludes historical rows.
    IF NOT EXISTS (
        SELECT 1 FROM verification_checklist_items WHERE checklist_version_id = pin AND is_required
    ) OR EXISTS (
        SELECT 1 FROM verification_checklist_items i
        WHERE i.checklist_version_id = pin AND i.is_required AND NOT EXISTS (
            SELECT 1 FROM verification_submission_documents e
            WHERE e.submission_id = NEW.id AND e.document_type = i.document_type
        )
    ) OR EXISTS (
        SELECT 1 FROM (
            SELECT d.id FROM verification_documents d
            JOIN verification_checklist_items i ON i.checklist_version_id = pin AND i.document_type = d.document_type
            WHERE d.verification_application_id = app AND d.document_status = 'ACTIVE' AND d.asset_deleted_at IS NULL
        ) eligible FULL JOIN (
            SELECT verification_document_id AS id FROM verification_submission_documents WHERE submission_id = NEW.id
        ) captured USING (id)
        WHERE eligible.id IS NULL OR captured.id IS NULL
    ) THEN
        RAISE EXCEPTION 'Incomplete or invalid submission evidence' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE CONSTRAINT TRIGGER trg_complete_submission AFTER INSERT ON verification_submissions
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_business_submission();
