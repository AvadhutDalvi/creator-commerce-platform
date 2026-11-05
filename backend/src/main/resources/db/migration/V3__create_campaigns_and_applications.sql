
-- =====================================================
-- V3: Campaigns and Applications
-- Source: docs/database/database-design.md
-- =====================================================

-- 1. CAMPAIGNS
CREATE TABLE campaigns (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    business_profile_id UUID NOT NULL,

    title VARCHAR(200) NOT NULL,
    description TEXT NOT NULL,
    category VARCHAR(100) NOT NULL,

    budget_minor BIGINT NOT NULL
        CHECK (budget_minor > 0),

    currency CHAR(3) NOT NULL,

    max_creators INTEGER NOT NULL
        CHECK (max_creators > 0),

   start_date DATE NOT NULL,
   end_date DATE NOT NULL,

    status VARCHAR(30) NOT NULL DEFAULT 'DRAFT'
        CHECK (
            status IN (
                'DRAFT',
                'SUBMITTED_FOR_REVIEW',
                'PUBLISHED',
                'NEEDS_CHANGES',
                'PAUSED',
                'CLOSED'
            )
        ),

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_at TIMESTAMPTZ,

    CONSTRAINT fk_campaigns_business_profile
        FOREIGN KEY (business_profile_id)
        REFERENCES business_profiles(id),

    CONSTRAINT uq_campaigns_id_business
        UNIQUE (id, business_profile_id),

    CONSTRAINT chk_campaigns_date_range
        CHECK (end_date >= start_date)
);

CREATE INDEX idx_campaigns_status_created
    ON campaigns (status, created_at DESC);

CREATE INDEX idx_campaigns_business_profile
    ON campaigns (business_profile_id);


-- 2. APPLICATIONS
CREATE TABLE applications (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    campaign_id UUID NOT NULL,
    creator_profile_id UUID NOT NULL,

    proposed_amount_minor BIGINT NOT NULL
        CHECK (proposed_amount_minor > 0),

    currency CHAR(3) NOT NULL,

    proposal_message TEXT,

    status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (
            status IN (
                'PENDING',
                'ACCEPTED',
                'REJECTED',
                'WITHDRAWN'
            )
        ),

    applied_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_applications_campaign
        FOREIGN KEY (campaign_id)
        REFERENCES campaigns(id),

    CONSTRAINT fk_applications_creator
        FOREIGN KEY (creator_profile_id)
        REFERENCES creator_profiles(id),

    CONSTRAINT uq_applications_campaign_creator
        UNIQUE (campaign_id, creator_profile_id),

    CONSTRAINT uq_applications_id_creator
        UNIQUE (id, creator_profile_id)
);

CREATE INDEX idx_applications_campaign_status_applied
    ON applications (campaign_id, status, applied_at);

CREATE INDEX idx_applications_creator_applied
    ON applications (creator_profile_id, applied_at DESC);
