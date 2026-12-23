package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.businessverification.dto.AdminVerificationDecisionRequest;
import com.creatorcommerce.platform.businessverification.dto.AdminVerificationDecisionResponse;
import com.creatorcommerce.platform.businessverification.entity.VerificationApplication;
import com.creatorcommerce.platform.businessverification.entity.VerificationDecision;
import com.creatorcommerce.platform.businessverification.enums.VerificationAccountType;
import com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus;
import com.creatorcommerce.platform.businessverification.repository.*;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Service
public class AdminVerificationDecisionService {
    private final BusinessVerificationAdminActorResolver actors;
    private final EntityManager em;
    private final VerificationSubmissionRepository submissions;
    private final VerificationDecisionRepository decisions;
    private final AdminVerificationReviewRepository reviews;
    private final VerificationDecisionAudit audit;

    public AdminVerificationDecisionService(BusinessVerificationAdminActorResolver actors, EntityManager em,
            VerificationSubmissionRepository submissions, VerificationDecisionRepository decisions,
            AdminVerificationReviewRepository reviews, VerificationDecisionAudit audit) {
        this.actors = actors;
        this.em = em;
        this.submissions = submissions;
        this.decisions = decisions;
        this.reviews = reviews;
        this.audit = audit;
    }

    @Transactional
    public AdminVerificationDecisionResponse decide(UUID applicationId, UUID submissionId,
                                                     AdminVerificationDecisionRequest request) {
        UUID principal = actors.principalId();
        var app = em.find(VerificationApplication.class, applicationId, LockModeType.PESSIMISTIC_WRITE);
        var reviewer = actors.lockAdmin(principal, em);
        if (app == null || app.getAccountType() != VerificationAccountType.BUSINESS) {
            throw new ResourceNotFoundException("Verification application not found");
        }
        var submission = submissions.findByIdAndApplicationId(submissionId, applicationId)
                .orElseThrow(() -> new ResourceNotFoundException("Verification submission not found"));
        if (decisions.existsBySubmissionId(submissionId)) {
            throw alreadyDecided();
        }
        if (app.getStatus() != VerificationApplicationStatus.PENDING || app.getReviewedAt() != null) {
            throw new ResourceConflictException("Application is no longer pending");
        }
        // Reuse the actionable queue's exact snapshot, owner, checklist and timestamp checks.
        var current = reviews.header(applicationId)
                .orElseThrow(() -> new ResourceConflictException("Submission is no longer eligible"));
        if (!current.submissionId().equals(submissionId)) {
            throw new ResourceConflictException("Submission is no longer current");
        }

        var now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        var decision = VerificationDecision.review(app, submission, reviewer, request.decision(), request.remarks(), now);
        try {
            // The insert guard sees PENDING. Deferred constraints verify the final transition.
            decisions.saveAndFlush(decision);
        } catch (DataIntegrityViolationException failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof ConstraintViolationException violation && "23505".equals(violation.getSQLState())
                        && "uq_vd_submission".equals(violation.getConstraintName())) {
                    throw alreadyDecided();
                }
            }
            throw failure;
        }
        app.applyDecision(decision);
        decisions.flush();
        audit.record(decision);
        return new AdminVerificationDecisionResponse(decision.getId(), applicationId, submissionId,
                submission.getSubmissionNumber(), decision.getDecision(), app.getStatus(), decision.getRemarks(), now);
    }

    private ResourceConflictException alreadyDecided() {
        return new ResourceConflictException("Submission already decided");
    }
}
