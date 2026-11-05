
-- =====================================================
-- V4: Collaborations and Negotiations
-- Source: docs/database/database-design.md
-- =====================================================

-- 1. COLLABORATIONS
CREATE TABLE collaborations (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    application_id UUID NOT NULL UNIQUE,
    creator_profile_id UUID NOT NULL,
    business_profile_id UUID NOT NULL,

    status VARCHAR(30) NOT NULL DEFAULT 'NEGOTIATING'
        CHECK (
            status IN (
                'NEGOTIATING',
                'CONFIRMED',
                'IN_PROGRESS',
                'COMPLETED',
                'CANCELLED'
            )
        ),

    current_offer_version_id UUID,

    confirmed_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    reviews_reveal_at TIMESTAMPTZ,

    CONSTRAINT fk_collaborations_application_creator
        FOREIGN KEY (application_id, creator_profile_id)
        REFERENCES applications(id, creator_profile_id),

    CONSTRAINT fk_collaborations_business
        FOREIGN KEY (business_profile_id)
        REFERENCES business_profiles(id)
);

-- Ensure the collaboration's business owns the application's campaign.
CREATE OR REPLACE FUNCTION validate_collaboration_business()
RETURNS TRIGGER AS $$
DECLARE
    campaign_business_id UUID;
BEGIN
    SELECT c.business_profile_id
    INTO campaign_business_id
    FROM applications a
    JOIN campaigns c ON c.id = a.campaign_id
    WHERE a.id = NEW.application_id
    FOR UPDATE OF c;

    IF campaign_business_id IS NULL
       OR campaign_business_id <> NEW.business_profile_id THEN
        RAISE EXCEPTION
            'Business profile does not own the campaign associated with this application'
            USING ERRCODE = '23503';
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_validate_collaboration_business
    BEFORE INSERT OR UPDATE OF application_id, business_profile_id
    ON collaborations
    FOR EACH ROW
    EXECUTE FUNCTION validate_collaboration_business();

CREATE INDEX idx_collaborations_creator_status
    ON collaborations (creator_profile_id, status);

CREATE INDEX idx_collaborations_business_status
    ON collaborations (business_profile_id, status);


-- 2. OFFER VERSIONS
CREATE TABLE offer_versions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    collaboration_id UUID NOT NULL,

    version_number INTEGER NOT NULL
        CHECK (version_number > 0),

    parent_version_id UUID,

    created_by_user_id UUID NOT NULL,

    amount_minor BIGINT NOT NULL
        CHECK (amount_minor > 0),

    currency CHAR(3) NOT NULL,

    deliverables_snapshot JSONB NOT NULL,

    start_date DATE,
    due_date DATE,

    revision_limit INTEGER NOT NULL
        CHECK (revision_limit BETWEEN 0 AND 2),

    usage_rights TEXT,
    payment_terms TEXT,

    expires_at TIMESTAMPTZ NOT NULL
        DEFAULT (CURRENT_TIMESTAMP + INTERVAL '7 days'),

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_offer_versions_collaboration
        FOREIGN KEY (collaboration_id)
        REFERENCES collaborations(id),

    CONSTRAINT fk_offer_versions_parent
        FOREIGN KEY (collaboration_id, parent_version_id)
        REFERENCES offer_versions(collaboration_id, id),

    CONSTRAINT fk_offer_versions_created_by
        FOREIGN KEY (created_by_user_id)
        REFERENCES users(id),

    CONSTRAINT uq_offer_versions_collaboration_version
        UNIQUE (collaboration_id, version_number),

    CONSTRAINT uq_offer_versions_collaboration_id
        UNIQUE (collaboration_id, id)
);

-- Ensure the current offer belongs to the same collaboration.
ALTER TABLE collaborations
    ADD CONSTRAINT fk_collaborations_current_offer
    FOREIGN KEY (id, current_offer_version_id)
    REFERENCES offer_versions(collaboration_id, id);

CREATE INDEX idx_offer_versions_collaboration_version
    ON offer_versions (collaboration_id, version_number DESC);




-- 3. OFFER ACCEPTANCES
CREATE TABLE offer_acceptances (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    offer_version_id UUID NOT NULL,
    user_id UUID NOT NULL,

    accepted_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_offer_acceptances_offer_version
        FOREIGN KEY (offer_version_id)
        REFERENCES offer_versions(id),

    CONSTRAINT fk_offer_acceptances_user
        FOREIGN KEY (user_id)
        REFERENCES users(id),

    CONSTRAINT uq_offer_acceptances_version_user
        UNIQUE (offer_version_id, user_id)
);

CREATE INDEX idx_offer_acceptances_offer_version
    ON offer_acceptances (offer_version_id);
