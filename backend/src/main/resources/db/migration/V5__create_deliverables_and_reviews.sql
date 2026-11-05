
-- =====================================================
-- V5: Deliverables, Revisions, Disputes and Reviews
-- Source: docs/database/database-design.md
-- =====================================================

-- 1. DELIVERABLES
CREATE TABLE deliverables (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    collaboration_id UUID NOT NULL,

    title VARCHAR(200) NOT NULL,
    description TEXT,

    revision_limit INTEGER NOT NULL
        CHECK (revision_limit BETWEEN 0 AND 2),

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_deliverables_collaboration
        FOREIGN KEY (collaboration_id)
        REFERENCES collaborations(id),

    CONSTRAINT uq_deliverables_id_collaboration
        UNIQUE (id, collaboration_id)
);

-- Prevent a deliverable from being reassigned to another collaboration.
CREATE OR REPLACE FUNCTION prevent_deliverable_collaboration_change()
RETURNS TRIGGER AS $$
BEGIN
    IF NEW.collaboration_id IS DISTINCT FROM OLD.collaboration_id THEN
        RAISE EXCEPTION
            'A deliverable cannot be reassigned to another collaboration'
            USING ERRCODE = '23514';
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;


CREATE TRIGGER trg_prevent_deliverable_collaboration_change
    BEFORE UPDATE OF collaboration_id
    ON deliverables
    FOR EACH ROW
    EXECUTE FUNCTION prevent_deliverable_collaboration_change();

CREATE INDEX idx_deliverables_collaboration
    ON deliverables (collaboration_id);


-- 2. DELIVERABLE SUBMISSIONS
CREATE TABLE deliverable_submissions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    deliverable_id UUID NOT NULL,
    submitted_by_user_id UUID NOT NULL,

    version_number INTEGER NOT NULL
        CHECK (version_number >= 1),

    status VARCHAR(30) NOT NULL DEFAULT 'SUBMITTED'
        CHECK (
            status IN (
                'SUBMITTED',
                'REVISION_REQUESTED',
                'APPROVED',
                'AUTO_APPROVED'
            )
        ),

    submission_note TEXT,

    submitted_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    review_due_at TIMESTAMPTZ NOT NULL,
    grace_period_ends_at TIMESTAMPTZ NOT NULL,

    reviewed_at TIMESTAMPTZ,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_deliverable_submissions_deliverable
        FOREIGN KEY (deliverable_id)
        REFERENCES deliverables(id),

    CONSTRAINT fk_deliverable_submissions_user
        FOREIGN KEY (submitted_by_user_id)
        REFERENCES users(id),

    CONSTRAINT uq_deliverable_submissions_version
        UNIQUE (deliverable_id, version_number),

    CONSTRAINT chk_submission_grace_period
        CHECK (grace_period_ends_at >= review_due_at)
);

-- Prevent a submission from being reassigned to another deliverable.
CREATE OR REPLACE FUNCTION prevent_submission_deliverable_change()
RETURNS TRIGGER AS $$
BEGIN
    IF NEW.deliverable_id IS DISTINCT FROM OLD.deliverable_id THEN
        RAISE EXCEPTION
            'A submission cannot be reassigned to another deliverable'
            USING ERRCODE = '23514';
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;


CREATE TRIGGER trg_prevent_submission_deliverable_change
    BEFORE UPDATE OF deliverable_id
    ON deliverable_submissions
    FOR EACH ROW
    EXECUTE FUNCTION prevent_submission_deliverable_change();

CREATE INDEX idx_deliverable_submissions_version
    ON deliverable_submissions (deliverable_id, version_number DESC);

CREATE INDEX idx_deliverable_submissions_status_grace
    ON deliverable_submissions (status, grace_period_ends_at);


-- 3. DELIVERABLE FILES
CREATE TABLE deliverable_files (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    submission_id UUID NOT NULL,

    object_key TEXT NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    content_type VARCHAR(150) NOT NULL,

    size_bytes BIGINT NOT NULL
        CHECK (size_bytes > 0),

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_deliverable_files_submission
        FOREIGN KEY (submission_id)
        REFERENCES deliverable_submissions(id)
);

CREATE INDEX idx_deliverable_files_submission
    ON deliverable_files (submission_id);


-- 4. REVISION REQUESTS
CREATE TABLE revision_requests (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    submission_id UUID NOT NULL UNIQUE,
    requested_by_user_id UUID NOT NULL,

    feedback TEXT NOT NULL,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_revision_requests_submission
        FOREIGN KEY (submission_id)
        REFERENCES deliverable_submissions(id),

    CONSTRAINT fk_revision_requests_user
        FOREIGN KEY (requested_by_user_id)
        REFERENCES users(id)
);



-- 5. DISPUTES
CREATE TABLE disputes (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    collaboration_id UUID NOT NULL,
    deliverable_submission_id UUID NOT NULL,
    raised_by_user_id UUID NOT NULL,

    reason VARCHAR(150) NOT NULL,
    description TEXT NOT NULL,

    status VARCHAR(20) NOT NULL DEFAULT 'OPEN'
        CHECK (status IN ('OPEN', 'CLOSED')),

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    closed_at TIMESTAMPTZ,

    CONSTRAINT fk_disputes_collaboration
        FOREIGN KEY (collaboration_id)
        REFERENCES collaborations(id),

    CONSTRAINT fk_disputes_submission
        FOREIGN KEY (deliverable_submission_id)
        REFERENCES deliverable_submissions(id),

    CONSTRAINT fk_disputes_raised_by
        FOREIGN KEY (raised_by_user_id)
        REFERENCES users(id)
);

-- Validate that the submission belongs to the specified collaboration.
CREATE OR REPLACE FUNCTION validate_dispute_submission()
RETURNS TRIGGER AS $$
DECLARE
    submission_collaboration_id UUID;
BEGIN
    SELECT d.collaboration_id
    INTO submission_collaboration_id
    FROM deliverable_submissions ds
    JOIN deliverables d
        ON d.id = ds.deliverable_id
    WHERE ds.id = NEW.deliverable_submission_id
    FOR UPDATE OF d;

    IF submission_collaboration_id IS NULL
       OR submission_collaboration_id <> NEW.collaboration_id THEN
        RAISE EXCEPTION
            'Submission does not belong to the specified collaboration'
            USING ERRCODE = '23503';
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;


CREATE TRIGGER trg_validate_dispute_submission
    BEFORE INSERT OR UPDATE OF collaboration_id, deliverable_submission_id
    ON disputes
    FOR EACH ROW
    EXECUTE FUNCTION validate_dispute_submission();

CREATE INDEX idx_disputes_collaboration_status
    ON disputes (collaboration_id, status);

-- 6. REVIEWS
CREATE TABLE reviews (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    collaboration_id UUID NOT NULL,
    reviewer_user_id UUID NOT NULL,
    reviewee_user_id UUID NOT NULL,

    rating SMALLINT NOT NULL
        CHECK (rating BETWEEN 1 AND 5),

    comment TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_reviews_collaboration
        FOREIGN KEY (collaboration_id)
        REFERENCES collaborations(id),

    CONSTRAINT fk_reviews_reviewer
        FOREIGN KEY (reviewer_user_id)
        REFERENCES users(id),

    CONSTRAINT fk_reviews_reviewee
        FOREIGN KEY (reviewee_user_id)
        REFERENCES users(id),

    CONSTRAINT uq_reviews_collaboration_reviewer
        UNIQUE (collaboration_id, reviewer_user_id),

    CONSTRAINT chk_reviews_different_users
        CHECK (reviewer_user_id <> reviewee_user_id)
);

CREATE INDEX idx_reviews_reviewee_created
    ON reviews (reviewee_user_id, created_at DESC);
