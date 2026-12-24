-- Hold the catalog stable throughout matching and constraint installation.
LOCK TABLE campaigns IN ACCESS EXCLUSIVE MODE;
LOCK TABLE categories IN SHARE ROW EXCLUSIVE MODE;

ALTER TABLE campaigns
    ADD COLUMN category_id UUID,
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0,
    ADD CONSTRAINT chk_campaigns_version_nonnegative CHECK (version >= 0);

-- A name and slug can match the same ID. Never break a tie between different IDs.
DO $$
DECLARE
    invalid_count BIGINT;
BEGIN
    WITH matches AS (
        SELECT c.id, array_agg(DISTINCT k.id) AS ids
        FROM campaigns c
        JOIN categories k ON lower(regexp_replace(c.category, '^[[:space:]]+|[[:space:]]+$', '', 'g')) IN (
            lower(regexp_replace(k.name, '^[[:space:]]+|[[:space:]]+$', '', 'g')),
            lower(regexp_replace(k.slug, '^[[:space:]]+|[[:space:]]+$', '', 'g')))
        GROUP BY c.id
    )
    UPDATE campaigns c SET category_id = m.ids[1]
    FROM matches m WHERE c.id = m.id AND cardinality(m.ids) = 1;

    SELECT count(*) INTO invalid_count FROM campaigns WHERE category_id IS NULL;
    IF invalid_count > 0 THEN
        RAISE EXCEPTION 'V17 stopped: % campaign categories have no unique catalog match', invalid_count
            USING HINT = 'Review unmatched or ambiguous legacy categories before retrying.';
    END IF;
END $$;

ALTER TABLE campaigns
    ALTER COLUMN category_id SET NOT NULL,
    ADD CONSTRAINT fk_campaigns_category FOREIGN KEY (category_id) REFERENCES categories(id);

CREATE INDEX idx_campaigns_owner_created ON campaigns (business_profile_id, created_at DESC, id DESC);

CREATE FUNCTION prevent_campaign_reassignment() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Campaign ownership is immutable' USING ERRCODE = '23514';
END $$;

CREATE TRIGGER trg_campaign_owner BEFORE UPDATE OF business_profile_id ON campaigns
    FOR EACH ROW WHEN (OLD.business_profile_id IS DISTINCT FROM NEW.business_profile_id)
    EXECUTE FUNCTION prevent_campaign_reassignment();
