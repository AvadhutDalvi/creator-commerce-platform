
-- =====================================================
-- V9: Creator Profile Categories
-- Supports multiple categories per creator.
-- =====================================================

CREATE TABLE creator_profile_categories (
    creator_profile_id UUID NOT NULL,
    category_id UUID NOT NULL,

    CONSTRAINT pk_creator_profile_categories
        PRIMARY KEY (creator_profile_id, category_id),

    CONSTRAINT fk_cpc_creator_profile
        FOREIGN KEY (creator_profile_id)
        REFERENCES creator_profiles(id),

    CONSTRAINT fk_cpc_category
        FOREIGN KEY (category_id)
        REFERENCES categories(id)
);

-- Efficiently find creators belonging to a category.
CREATE INDEX idx_creator_profile_categories_category
    ON creator_profile_categories (category_id);

-- Backfill existing primary categories.
-- Match either category name or slug, ignoring case
-- and surrounding whitespace.
INSERT INTO creator_profile_categories (
    creator_profile_id,
    category_id
)
SELECT
    cp.id,
    c.id
FROM creator_profiles cp
JOIN categories c
    ON LOWER(TRIM(cp.primary_category)) = LOWER(c.name)
    OR LOWER(TRIM(cp.primary_category)) = LOWER(c.slug)
WHERE cp.primary_category IS NOT NULL
  AND TRIM(cp.primary_category) <> ''
ON CONFLICT DO NOTHING;
