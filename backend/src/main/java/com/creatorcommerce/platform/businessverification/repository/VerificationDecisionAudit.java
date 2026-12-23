package com.creatorcommerce.platform.businessverification.repository;

import com.creatorcommerce.platform.businessverification.entity.VerificationDecision;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class VerificationDecisionAudit {
    private final JdbcTemplate jdbc;

    public VerificationDecisionAudit(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(VerificationDecision decision) {
        var submission = decision.getSubmission();
        int written = jdbc.update("""
                INSERT INTO audit_events(actor_user_id, action, entity_type, entity_id, metadata, created_at)
                VALUES (?, ?, 'VERIFICATION_DECISION', ?,
                    jsonb_build_object('applicationId', ?::uuid, 'submissionId', ?::uuid,
                        'submissionNumber', ?::int, 'previousStatus', 'PENDING', 'resultingStatus', ?::text), ?)
                """, decision.getReviewedByUser().getId(), "ADMIN_VERIFICATION_" + decision.getDecision().name(),
                decision.getId(), decision.getVerificationApplication().getId(), submission.getId(),
                submission.getSubmissionNumber(), decision.getDecision().name(), decision.getCreatedAt());
        if (written != 1) {
            throw new IllegalStateException("Decision audit could not be recorded");
        }
    }
}
