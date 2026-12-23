package com.creatorcommerce.platform.businessverification.repository;

import com.creatorcommerce.platform.businessverification.dto.AdminVerificationReview.*;
import com.creatorcommerce.platform.businessverification.dto.ChecklistItemSummaryResponse;
import com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus;
import com.creatorcommerce.platform.businessverification.storage.StoredDocumentMetadata;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class AdminVerificationReviewRepository {
    private final JdbcTemplate jdbc;

    public AdminVerificationReviewRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // V15 accepts only round one. Until decisions have round IDs, an existing decision
    // on that application makes it ambiguous and unsuitable for the actionable queue.
    private static final String CURRENT = """
            FROM verification_applications a
            JOIN business_profiles p ON p.id = a.business_profile_id AND p.user_id = a.user_id
            JOIN verification_submissions s ON s.verification_application_id = a.id
                AND s.submitted_by_user_id = a.user_id AND s.checklist_version_id = a.checklist_version_id
                AND s.submitted_at = a.submitted_at
            JOIN verification_checklist_versions v ON v.id = s.checklist_version_id
            WHERE a.account_type = 'BUSINESS' AND a.status = 'PENDING' AND a.reviewed_at IS NULL
                AND s.finalized AND v.status IN ('ACTIVE','RETIRED')
                AND NOT EXISTS (SELECT 1 FROM verification_submissions newer
                    WHERE newer.verification_application_id = a.id AND newer.submission_number > s.submission_number)
                AND NOT EXISTS (SELECT 1 FROM verification_decisions d WHERE d.verification_application_id = a.id)
            """;

    public long countPending() {
        return jdbc.queryForObject("SELECT count(*) " + CURRENT, Long.class);
    }

    public List<Summary> pending(long offset, int size) {
        return jdbc.query("""
                SELECT a.id, a.status, p.id AS profile_id, p.business_name, s.id AS submission_id,
                       s.submission_number, s.submitted_at, v.id AS pin, v.version_number,
                       (SELECT count(*) FROM verification_submission_documents e
                        WHERE e.submission_id = s.id) AS evidence_count
                """ + CURRENT + " ORDER BY s.submitted_at, s.id LIMIT ? OFFSET ?", (rs, row) ->
                new Summary(rs.getObject("id", UUID.class), VerificationApplicationStatus.valueOf(rs.getString("status")),
                        rs.getObject("profile_id", UUID.class), rs.getString("business_name"),
                        rs.getObject("submission_id", UUID.class), rs.getInt("submission_number"),
                        rs.getTimestamp("submitted_at").toInstant(), rs.getObject("pin", UUID.class),
                        rs.getInt("version_number"), rs.getInt("evidence_count")), size, offset);
    }

    public record Header(CurrentProfile profile, UUID submissionId, int number, java.time.Instant submittedAt,
                         UUID checklistId, int version, String title) {}

    public Optional<Header> header(UUID app) {
        return jdbc.query("""
                SELECT p.id, p.business_name, p.industry, p.location, s.id AS submission_id,
                       s.submission_number, s.submitted_at, v.id AS pin, v.version_number, v.title
                """ + CURRENT + " AND a.id = ?", (rs, row) ->
                new Header(new CurrentProfile(rs.getObject("id", UUID.class), rs.getString("business_name"),
                        rs.getString("industry"), rs.getString("location")),
                        rs.getObject("submission_id", UUID.class), rs.getInt("submission_number"),
                        rs.getTimestamp("submitted_at").toInstant(), rs.getObject("pin", UUID.class),
                        rs.getInt("version_number"), rs.getString("title")), app).stream().findFirst();
    }

    public record Item(ChecklistItemSummaryResponse requirement, Evidence evidence) {}

    public List<Item> items(UUID app, Header header) {
        return jdbc.query("""
                SELECT i.id, i.document_type, i.display_name, i.description, i.is_required, i.display_order,
                       d.id AS document_id, d.size_bytes, d.uploaded_at
                FROM verification_checklist_items i
                LEFT JOIN verification_submission_documents e ON e.submission_id = ?
                     AND e.verification_application_id = ? AND e.document_type = i.document_type
                LEFT JOIN verification_documents d ON d.id = e.verification_document_id
                     AND d.verification_application_id = e.verification_application_id AND d.document_type = e.document_type
                WHERE i.checklist_version_id = ? ORDER BY i.display_order
                """, (rs, row) -> {
            UUID itemId = rs.getObject("id", UUID.class);
            String type = rs.getString("document_type");
            UUID doc = rs.getObject("document_id", UUID.class);
            return new Item(new ChecklistItemSummaryResponse(itemId, type, rs.getString("display_name"),
                    rs.getString("description"), rs.getBoolean("is_required"), rs.getInt("display_order")),
                    doc == null ? null : new Evidence(doc, itemId, type, rs.getLong("size_bytes"),
                            rs.getTimestamp("uploaded_at").toInstant()));
        }, header.submissionId(), app, header.checklistId());
    }

    public record Original(StoredDocumentMetadata metadata, String digest, boolean available) {
        @Override public String toString() { return "Original[redacted]"; }
    }

    public Optional<Original> original(UUID app, UUID submission, UUID document) {
        return jdbc.query("""
                SELECT d.storage_provider, d.provider_asset_id, d.object_key, d.resource_type, d.delivery_type,
                       d.size_bytes, d.content_sha256,
                       (d.document_status = 'ACTIVE' AND d.asset_deleted_at IS NULL
                        AND d.content_type = 'application/pdf' AND d.content_sha256 IS NOT NULL) AS available
                FROM verification_submission_documents e
                JOIN verification_documents d ON d.id = e.verification_document_id
                    AND d.verification_application_id = e.verification_application_id AND d.document_type = e.document_type
                WHERE e.verification_application_id = ? AND e.submission_id = ? AND e.verification_document_id = ?
                    AND EXISTS (SELECT 1
                """ + CURRENT + """
                    AND a.id = e.verification_application_id AND s.id = e.submission_id
                    AND EXISTS (SELECT 1 FROM verification_checklist_items i
                        WHERE i.checklist_version_id = v.id AND i.document_type = e.document_type))
                """, (rs, row) -> new Original(new StoredDocumentMetadata(rs.getString("storage_provider"),
                        rs.getString("provider_asset_id"), rs.getString("object_key"), rs.getString("resource_type"),
                        rs.getString("delivery_type"), "pdf", rs.getLong("size_bytes")),
                        rs.getString("content_sha256"), rs.getBoolean("available")), app, submission, document)
                .stream().findFirst();
    }

    public enum Outcome { RETRIEVED, UNAVAILABLE, OUT_OF_SCOPE, ACCESS_REVOKED }

    public void audit(UUID actor, UUID app, UUID submission, UUID document, Outcome outcome) {
        try {
            int written = jdbc.update("""
                    INSERT INTO audit_events(actor_user_id, action, entity_type, entity_id, metadata)
                    VALUES (?, 'ADMIN_VERIFICATION_EVIDENCE_ACCESS', 'VERIFICATION_DOCUMENT', ?,
                            jsonb_build_object('applicationId', ?::uuid, 'submissionId', ?::uuid, 'outcome', ?::text))
                    """, actor, document, app, submission, outcome.name());
            if (written == 1) {
                return;
            }
        } catch (DataAccessException failure) {
            // Database diagnostics can contain row values. Never forward them to the global logger.
        }
        throw new IllegalStateException("Evidence access could not be recorded");
    }
}
