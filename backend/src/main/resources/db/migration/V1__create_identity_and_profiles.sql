
-- =====================================================
-- V1: Identity and Profiles
-- Source: docs/database/database-design.md
-- =====================================================

-- 1. USERS
CREATE TABLE users (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    full_name VARCHAR(150) NOT NULL,
    email VARCHAR(320) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,

    role VARCHAR(30) NOT NULL
        CHECK (role IN ('CREATOR', 'BUSINESS_OWNER', 'ADMIN')),

    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    email_verified BOOLEAN NOT NULL DEFAULT FALSE,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Case-insensitive email uniqueness
CREATE UNIQUE INDEX uq_users_email_lower
    ON users (LOWER(email));


-- 2. CREATOR PROFILES
CREATE TABLE creator_profiles (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    user_id UUID NOT NULL UNIQUE,
    username VARCHAR(60) NOT NULL,

    bio TEXT,
    profile_image_url TEXT,
    location VARCHAR(255),
    primary_category VARCHAR(100),

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_creator_profiles_user
        FOREIGN KEY (user_id) REFERENCES users(id)
);

-- Case-insensitive username uniqueness
CREATE UNIQUE INDEX uq_creator_profiles_username_lower
    ON creator_profiles (LOWER(username));


-- 3. BUSINESS PROFILES
CREATE TABLE business_profiles (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    user_id UUID NOT NULL UNIQUE,

    business_name VARCHAR(200) NOT NULL,
    description TEXT,
    website_url TEXT,
    logo_url TEXT,
    industry VARCHAR(100),
    location VARCHAR(255),

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_business_profiles_user
        FOREIGN KEY (user_id) REFERENCES users(id)
);


-- 4. CREATOR PLATFORM PROFILES
CREATE TABLE creator_platform_profiles (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    creator_profile_id UUID NOT NULL,

    platform VARCHAR(40) NOT NULL,
    platform_username VARCHAR(150) NOT NULL,
    profile_url TEXT NOT NULL,

    follower_count BIGINT
        CHECK (follower_count IS NULL OR follower_count >= 0),

    is_verified BOOLEAN NOT NULL DEFAULT FALSE,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_platform_profiles_creator
        FOREIGN KEY (creator_profile_id)
        REFERENCES creator_profiles(id)
);

-- Prevent duplicate accounts for the same creator,
-- platform and platform username (case-insensitive).
CREATE UNIQUE INDEX uq_creator_platform_username
    ON creator_platform_profiles (
        creator_profile_id,
        UPPER(platform),
        LOWER(platform_username)
    );



-- 5. CREATOR PORTFOLIO ITEMS
CREATE TABLE creator_portfolio_items (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    creator_profile_id UUID NOT NULL,

    title VARCHAR(200) NOT NULL,
    description TEXT,
    media_url TEXT,
    project_url TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_portfolio_items_creator
        FOREIGN KEY (creator_profile_id)
        REFERENCES creator_profiles(id)
);

CREATE INDEX idx_creator_portfolio_items_creator
    ON creator_portfolio_items (creator_profile_id);