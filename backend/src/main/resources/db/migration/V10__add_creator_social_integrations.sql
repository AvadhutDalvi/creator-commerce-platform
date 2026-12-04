
-- =====================================================
-- V10: Creator Social Integrations
-- Extends creator_platform_profiles and adds secure
-- credential storage plus single-use OAuth transactions.
--
-- IMPORTANT:
-- Existing social-profile rows are not presumed OAuth-verified.
-- Existing rows are set to DISCONNECTED and must be reconnected
-- before they can become CONNECTED.
-- =====================================================


-- 1. Extend existing social account records.
ALTER TABLE creator_platform_profiles
    ADD COLUMN category_id UUID,
    ADD COLUMN provider_account_id VARCHAR(255),
    ADD COLUMN connection_status VARCHAR(30) NOT NULL DEFAULT 'DISCONNECTED',
    ADD COLUMN ownership_verified_at TIMESTAMPTZ,
    ADD COLUMN last_synced_at TIMESTAMPTZ;


-- Backfill category only when the creator has exactly one category.
-- If a creator has zero or multiple categories, do not choose for them.
UPDATE creator_platform_profiles cpp
SET category_id = (
    SELECT cpc.category_id
    FROM creator_profile_categories cpc
    WHERE cpc.creator_profile_id = cpp.creator_profile_id
)
WHERE (
    SELECT COUNT(*)
    FROM creator_profile_categories cpc
    WHERE cpc.creator_profile_id = cpp.creator_profile_id
) = 1;


-- Fail safely if legacy social rows cannot be assigned a category
-- without making an arbitrary choice.
DO $$
DECLARE
    rows_missing_category BIGINT;
BEGIN
    SELECT COUNT(*)
    INTO rows_missing_category
    FROM creator_platform_profiles
    WHERE category_id IS NULL;

    IF rows_missing_category > 0 THEN
        RAISE EXCEPTION
            'V10 stopped: % creator_platform_profiles row(s) have no unambiguous category. Assign exactly one category to each affected creator or decide the category for each social account, then retry.',
            rows_missing_category;
    END IF;
END $$;


-- Every social account must belong to a category.
ALTER TABLE creator_platform_profiles
    ALTER COLUMN category_id SET NOT NULL;


-- Add category relationship and account-status integrity checks.
ALTER TABLE creator_platform_profiles
    ADD CONSTRAINT fk_cpp_category
        FOREIGN KEY (category_id)
        REFERENCES categories(id),

    ADD CONSTRAINT chk_cpp_connection_status
        CHECK (
            connection_status IN (
                'CONNECTED',
                'REAUTH_REQUIRED',
                'DISCONNECTED',
                'REVOKED'
            )
        ),

    ADD CONSTRAINT chk_cpp_connected_requires_verified_account
        CHECK (
            connection_status <> 'CONNECTED'
            OR (
                provider_account_id IS NOT NULL
                AND ownership_verified_at IS NOT NULL
            )
        ),

    ADD CONSTRAINT chk_cpp_provider_account_id_not_blank
        CHECK (
            provider_account_id IS NULL
            OR LENGTH(TRIM(provider_account_id)) > 0
        );


-- Support filtering social accounts by category.
CREATE INDEX idx_cpp_category
    ON creator_platform_profiles (category_id);


-- Provider IDs are stable and unique per provider, independent of
-- username changes or platform letter casing.
CREATE UNIQUE INDEX uq_cpp_platform_provider_account
    ON creator_platform_profiles (
        UPPER(platform),
        provider_account_id
    )
    WHERE provider_account_id IS NOT NULL;


-- Existing V1 username uniqueness index is retained.


-- 2. Store provider credentials separately from public profile data.
CREATE TABLE creator_platform_credentials (
    creator_platform_profile_id UUID PRIMARY KEY,

    access_token_ciphertext TEXT NOT NULL,
    refresh_token_ciphertext TEXT,
    token_expires_at TIMESTAMPTZ,

    granted_scopes TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],

    credential_status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE'
        CHECK (
            credential_status IN (
                'ACTIVE',
                'REFRESH_REQUIRED',
                'INVALID',
                'REVOKED'
            )
        ),

    last_refreshed_at TIMESTAMPTZ,
    key_version INTEGER NOT NULL CHECK (key_version > 0),

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_cpc_credentials_social_profile
        FOREIGN KEY (creator_platform_profile_id)
        REFERENCES creator_platform_profiles(id)
        ON DELETE CASCADE
);


-- 3. Store short-lived OAuth transaction state.
-- Only a SHA-256 lowercase hex state hash is stored; never raw state.
CREATE TABLE social_oauth_transactions (
    state_hash VARCHAR(64) PRIMARY KEY
        CHECK (state_hash ~ '^[0-9a-f]{64}$'),

    user_id UUID NOT NULL,
    category_id UUID NOT NULL,

    platform VARCHAR(40) NOT NULL
        CHECK (platform IN ('INSTAGRAM', 'YOUTUBE')),

    status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (
            status IN (
                'PENDING',
                'PROCESSING',
                'SUCCEEDED',
                'FAILED',
                'EXPIRED',
                'CANCELLED'
            )
        ),

    expires_at TIMESTAMPTZ NOT NULL,
    processing_started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,

    -- Nullable and provider-dependent; encrypt if persisted.
    pkce_verifier_ciphertext TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_sot_user
        FOREIGN KEY (user_id)
        REFERENCES users(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_sot_category
        FOREIGN KEY (category_id)
        REFERENCES categories(id),

    CONSTRAINT chk_sot_expiry_after_creation
        CHECK (expires_at > created_at),

    CONSTRAINT chk_sot_processing_has_start_time
        CHECK (
            status <> 'PROCESSING'
            OR processing_started_at IS NOT NULL
        ),

    CONSTRAINT chk_sot_completed_has_timestamp
        CHECK (
            status NOT IN (
                'SUCCEEDED',
                'FAILED',
                'EXPIRED',
                'CANCELLED'
            )
            OR completed_at IS NOT NULL
        ),

    CONSTRAINT chk_sot_pkce_verifier_not_blank
        CHECK (
            pkce_verifier_ciphertext IS NULL
            OR LENGTH(TRIM(pkce_verifier_ciphertext)) > 0
        )
);


-- Support retrieving a user's OAuth transactions by status and date.
CREATE INDEX idx_sot_user_status_created
    ON social_oauth_transactions (
        user_id,
        status,
        created_at DESC
    );


-- Support scheduled cleanup of expired OAuth transactions.
CREATE INDEX idx_sot_expiry
    ON social_oauth_transactions (expires_at);


-- =====================================================
-- APPLICATION / SERVICE RESPONSIBILITIES
-- =====================================================
-- * Encrypt token and PKCE-verifier values before persistence.
-- * Keep encryption keys outside PostgreSQL.
-- * Never return or log credentials.
-- * Consume OAuth state atomically and only once.
-- * Expire/clean old OAuth transaction rows through a scheduled job.
-- * Revoke provider tokens when supported during intentional disconnect.
-- * Set CONNECTED only after provider ownership is verified.
-- * Save credentials and mark the social account CONNECTED
--   within the same database transaction.
-- * Ensure CONNECTED accounts have a corresponding credential row
--   at the application/service level.
