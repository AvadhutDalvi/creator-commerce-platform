
-- =====================================================
-- V2: Verification Module
-- Source: docs/database/database-design.md
-- =====================================================

-- 1. VERIFICATION APPLICATIONS
CREATE TABLE verification_applications (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    user_id UUID NOT NULL,
    account_type VARCHAR(20) NOT NULL
        CHECK (account_type IN ('CREATOR', 'BUSINESS')),

    previous_application_id UUID,

    status VARCHAR(30) NOT NULL DEFAULT 'PENDING'
        CHECK (
            status IN (
                'PENDING',
                'APPROVED',
                'REJECTED',
                'NEEDS_CHANGES'
            )
        ),

    submitted_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    reviewed_at TIMESTAMPTZ,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_verification_applications_user
        FOREIGN KEY (user_id)
        REFERENCES users(id),

    CONSTRAINT fk_verification_applications_previous
        FOREIGN KEY (previous_application_id)
        REFERENCES verification_applications(id)
);

-- Only one pending verification application per user.
CREATE UNIQUE INDEX uq_verification_applications_pending_user
    ON verification_applications (user_id)
    WHERE status = 'PENDING';

CREATE INDEX idx_verification_applications_user_created
    ON verification_applications (user_id, created_at DESC);


-- 2. VERIFICATION DOCUMENTS
CREATE TABLE verification_documents (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    verification_application_id UUID NOT NULL,

    document_type VARCHAR(60) NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    object_key TEXT NOT NULL,
    content_type VARCHAR(150) NOT NULL,
    size_bytes BIGINT NOT NULL
        CHECK (size_bytes > 0),

    uploaded_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_verification_documents_application
        FOREIGN KEY (verification_application_id)
        REFERENCES verification_applications(id)
);

CREATE INDEX idx_verification_documents_application
    ON verification_documents (verification_application_id);


-- 3. VERIFICATION DECISIONS
CREATE TABLE verification_decisions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    verification_application_id UUID NOT NULL,
    reviewed_by_user_id UUID NOT NULL,

    decision VARCHAR(30) NOT NULL
        CHECK (
            decision IN (
                'APPROVED',
                'REJECTED',
                'NEEDS_CHANGES'
            )
        ),

    remarks TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_verification_decisions_application
        FOREIGN KEY (verification_application_id)
        REFERENCES verification_applications(id),

    CONSTRAINT fk_verification_decisions_reviewer
        FOREIGN KEY (reviewed_by_user_id)
        REFERENCES users(id)
);

CREATE INDEX idx_verification_decisions_application_created
    ON verification_decisions (
        verification_application_id,
        created_at
    );
