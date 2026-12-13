package com.creatorcommerce.platform.businessverification.entity;

import com.creatorcommerce.platform.businessverification.enums.VerificationDecisionType;
import com.creatorcommerce.platform.identity.entity.User;
import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Minimal persistence/read mapping for verification_decisions.
 * Admin decision workflow is deferred to a later milestone.
 */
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
