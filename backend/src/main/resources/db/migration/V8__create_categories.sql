
-- =====================================================
-- V8: Category Master
-- Shared categories for creators, social accounts
-- and campaigns.
-- =====================================================

CREATE TABLE categories (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    name VARCHAR(100) NOT NULL,
    slug VARCHAR(100) NOT NULL UNIQUE,

    is_active BOOLEAN NOT NULL DEFAULT TRUE,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Ensure category names are case-insensitively unique.
CREATE UNIQUE INDEX uq_categories_name_lower
    ON categories (LOWER(name));

-- Initial marketplace categories.
INSERT INTO categories (name, slug)
VALUES
    ('Technology', 'technology'),
    ('Education', 'education'),
    ('Gaming', 'gaming'),
    ('Entertainment', 'entertainment'),
    ('Lifestyle', 'lifestyle'),
    ('Fashion & Beauty', 'fashion-beauty'),
    ('Food', 'food'),
    ('Travel', 'travel'),
    ('Fitness & Health', 'fitness-health'),
    ('Finance', 'finance'),
    ('Sports', 'sports'),
    ('Photography', 'photography');
