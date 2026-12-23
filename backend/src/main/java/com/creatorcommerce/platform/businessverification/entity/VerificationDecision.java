package com.creatorcommerce.platform.businessverification.entity;

import com.creatorcommerce.platform.businessverification.enums.VerificationDecisionType;
import com.creatorcommerce.platform.identity.entity.User;
import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

@org.hibernate.annotations.Immutable
@Entity
@Table(name = "verification_decisions")
public class VerificationDecision {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "verification_application_id", nullable = false)
    private VerificationApplication verificationApplication;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reviewed_by_user_id", nullable = false)
    private User reviewedByUser;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "submission_id", updatable = false)
    private VerificationSubmission submission;

    @Enumerated(EnumType.STRING)
    @Column(name = "decision", nullable = false, length = 30)
    private VerificationDecisionType decision;

    @Column(name = "remarks", columnDefinition = "TEXT")
    private String remarks;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected VerificationDecision() {
        // Required by JPA
    }

    public static VerificationDecision review(VerificationApplication application, VerificationSubmission submission,
                                              User reviewer, VerificationDecisionType outcome, String remarks,
                                              OffsetDateTime timestamp) {
        if (outcome != VerificationDecisionType.APPROVED && outcome != VerificationDecisionType.REJECTED) {
            throw new IllegalArgumentException("Unsupported decision");
        }
        if (remarks != null) {
            // Only start a trailing whitespace match at the beginning of a run.
            remarks = remarks.replaceAll("(?U)^\\s++|(?<=\\S)\\s++\\z", "");
            if (remarks.indexOf(0) >= 0 || remarks.codePointCount(0, remarks.length()) > 1000) {
                throw new IllegalArgumentException("Invalid decision remarks");
            }
        }
        if (outcome == VerificationDecisionType.REJECTED && (remarks == null || remarks.isEmpty())) {
            throw new IllegalArgumentException("Rejection requires an explanation");
        }
        var record = new VerificationDecision();
        record.verificationApplication = application;
        record.submission = java.util.Objects.requireNonNull(submission);
        record.reviewedByUser = reviewer;
        record.decision = outcome;
        record.remarks = remarks;
        record.createdAt = timestamp;
        return record;
    }

    public VerificationSubmission getSubmission() {
        return submission;
    }

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = OffsetDateTime.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public VerificationApplication getVerificationApplication() {
        return verificationApplication;
    }

    public User getReviewedByUser() {
        return reviewedByUser;
    }

    public VerificationDecisionType getDecision() {
        return decision;
    }

    public String getRemarks() {
        return remarks;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
