-- Serialize provisioning with configuration changes. Activated versions are immutable.
LOCK TABLE verification_checklist_versions, verification_checklist_items
    IN SHARE ROW EXCLUSIVE MODE;

DO $$
DECLARE
    checklist_id UUID;
    checklist_title CONSTANT TEXT := 'Business Verification Requirements';
    checklist_description CONSTANT TEXT := 'Platform requirements for manual business verification.';
    existing_count INTEGER;
    existing_status TEXT;
    item RECORD;
BEGIN
    SELECT count(*) INTO existing_count FROM verification_checklist_versions;

    IF existing_count = 0 THEN
        INSERT INTO verification_checklist_versions (version_number, title, description)
        VALUES (1, checklist_title, checklist_description)
        RETURNING id INTO checklist_id;
    ELSE
        -- Only an exact, already active initial catalog is safe to adopt.
        SELECT id, status INTO checklist_id, existing_status
        FROM verification_checklist_versions
        WHERE version_number = 1 AND title = checklist_title AND description = checklist_description;

        IF existing_count <> 1 OR checklist_id IS NULL OR existing_status <> 'ACTIVE' THEN
            RAISE EXCEPTION 'V13 stopped: unexpected existing verification checklist configuration (% versions)', existing_count
                USING HINT = 'Review existing versions before retrying. V13 cannot replace or retire them.';
        END IF;
    END IF;

    FOR item IN
        SELECT * FROM (VALUES
            ('BUSINESS_CERTIFICATE', 'Business Certificate', 'Business certificate for manual review.', TRUE, 1),
            ('GST_CERTIFICATE', 'GST Certificate', 'Required by platform policy for every business.', TRUE, 2),
            ('UDYAM_CERTIFICATE', 'Udyam Certificate', 'Optional evidence of Udyam registration.', FALSE, 3)
        ) AS catalog(document_type, display_name, description, is_required, display_order)
    LOOP
        IF existing_count = 0 THEN
            INSERT INTO verification_checklist_items
                (checklist_version_id, document_type, display_name, description, is_required, display_order)
            VALUES (checklist_id, item.document_type, item.display_name, item.description,
                    item.is_required, item.display_order);
        ELSIF NOT EXISTS (
            SELECT 1 FROM verification_checklist_items i
            WHERE i.checklist_version_id = checklist_id
              AND i.document_type = item.document_type AND i.display_name = item.display_name
              AND i.description = item.description AND i.is_required = item.is_required
              AND i.display_order = item.display_order
        ) THEN
            RAISE EXCEPTION 'V13 stopped: active checklist differs from fixed requirement %', item.document_type;
        END IF;
    END LOOP;

    IF (SELECT count(*) FROM verification_checklist_items WHERE checklist_version_id = checklist_id) <> 3 THEN
        RAISE EXCEPTION 'V13 stopped: expected exactly three fixed verification requirements';
    END IF;

    IF existing_count = 0 THEN
        UPDATE verification_checklist_versions
        SET status = 'ACTIVE', activated_at = CURRENT_TIMESTAMP
        WHERE id = checklist_id;
    END IF;
END $$;
