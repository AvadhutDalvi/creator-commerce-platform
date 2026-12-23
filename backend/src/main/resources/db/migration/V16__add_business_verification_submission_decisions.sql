-- No backfill. A missing snapshot cannot be reconstructed from application history.
ALTER TABLE verification_decisions
    ADD COLUMN submission_id UUID,
    ADD CONSTRAINT fk_vd_submission FOREIGN KEY (submission_id, verification_application_id)
        REFERENCES verification_submissions(id, verification_application_id),
    ADD CONSTRAINT uq_vd_submission UNIQUE (submission_id),
    ADD CONSTRAINT chk_vd_managed CHECK (submission_id IS NULL OR (
        decision IN ('APPROVED', 'REJECTED')
        AND (remarks IS NULL OR char_length(remarks) <= 1000)
        AND (decision <> 'REJECTED' OR (remarks IS NOT NULL AND remarks ~ '[^[:space:]]'))
    ));

CREATE FUNCTION guard_submission_decision() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'INSERT' AND OLD.submission_id IS NOT NULL THEN
        RAISE EXCEPTION 'Immutable submission decision' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;

    -- Serialize with V15 snapshot creation and competing reviewers.
    PERFORM 1 FROM verification_applications WHERE id = NEW.verification_application_id FOR UPDATE;
    IF NEW.submission_id IS NULL THEN
        IF EXISTS (SELECT 1 FROM verification_submissions WHERE verification_application_id = NEW.verification_application_id)
           OR EXISTS (SELECT 1 FROM verification_applications WHERE id = NEW.verification_application_id
                      AND account_type = 'BUSINESS' AND status = 'DRAFT') THEN
            RAISE EXCEPTION 'Missing submission attribution' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;

    IF TG_OP <> 'INSERT' OR NOT EXISTS (
        SELECT 1 FROM verification_applications a
        JOIN verification_submissions s ON s.verification_application_id = a.id
        WHERE a.id = NEW.verification_application_id AND a.account_type = 'BUSINESS'
          AND a.status = 'PENDING' AND a.reviewed_at IS NULL
          AND s.id = NEW.submission_id AND s.finalized
          AND s.submitted_by_user_id = a.user_id AND s.submitted_at = a.submitted_at
          AND s.checklist_version_id = a.checklist_version_id
    ) OR EXISTS (
        SELECT 1 FROM verification_decisions WHERE verification_application_id = NEW.verification_application_id
          AND submission_id IS DISTINCT FROM NEW.submission_id
    ) THEN
        RAISE EXCEPTION 'Ineligible submission' USING ERRCODE = '23514';
    END IF;

    PERFORM 1 FROM users WHERE id = NEW.reviewed_by_user_id AND is_active AND role = 'ADMIN' FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Ineligible reviewer' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_submission_decision_guard BEFORE INSERT OR UPDATE OR DELETE ON verification_decisions
    FOR EACH ROW EXECUTE FUNCTION guard_submission_decision();

-- Check both the initial transition and subsequent application edits at commit.
CREATE FUNCTION check_submission_decision() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE
    app UUID;
BEGIN
    IF TG_TABLE_NAME = 'verification_decisions' THEN
        app := NEW.verification_application_id;
    ELSE
        app := NEW.id;
    END IF;
    IF EXISTS (
        SELECT 1 FROM verification_decisions d
        JOIN verification_submissions s ON s.id = d.submission_id
        JOIN verification_applications a ON a.id = d.verification_application_id
        WHERE a.id = app AND (
            a.status <> d.decision OR a.reviewed_at IS DISTINCT FROM d.created_at
            OR a.account_type <> 'BUSINESS' OR a.user_id <> s.submitted_by_user_id
            OR a.submitted_at IS DISTINCT FROM s.submitted_at
            OR a.checklist_version_id IS DISTINCT FROM s.checklist_version_id
        )
    ) THEN
        RAISE EXCEPTION 'Inconsistent submission decision' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END $$;

CREATE CONSTRAINT TRIGGER trg_decision_consistency AFTER INSERT ON verification_decisions
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.submission_id IS NOT NULL)
    EXECUTE FUNCTION check_submission_decision();

CREATE CONSTRAINT TRIGGER trg_review_consistency AFTER UPDATE ON verification_applications
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (OLD.account_type = 'BUSINESS')
    EXECUTE FUNCTION check_submission_decision();
