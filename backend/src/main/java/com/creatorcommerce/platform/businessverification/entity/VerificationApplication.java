package com.creatorcommerce.platform.businessverification.entity;

import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.businessverification.enums.ChecklistVersionStatus;
import com.creatorcommerce.platform.businessverification.enums.VerificationAccountType;
import com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus;
import com.creatorcommerce.platform.identity.entity.User;
import jakarta.persistence.*;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "verification_applications")
public class VerificationApplication {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(name = "account_type", nullable = false, length = 20)
    private VerificationAccountType accountType;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "business_profile_id")
    private BusinessProfile businessProfile;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "previous_application_id")
    private VerificationApplication previousApplication;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "checklist_version_id")
    private ChecklistVersion checklistVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private VerificationApplicationStatus status;

    @Column(name = "submitted_at")
    private OffsetDateTime submittedAt;

    @Column(name = "reviewed_at")
    private OffsetDateTime reviewedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected VerificationApplication() {
        // Required by JPA
    }

    private VerificationApplication(
            User user,
            VerificationAccountType accountType,
            BusinessProfile businessProfile,
            VerificationApplication previousApplication,
            ChecklistVersion checklistVersion,
            VerificationApplicationStatus status
    ) {
        this.user = user;
        this.accountType = accountType;
        this.businessProfile = businessProfile;
        this.previousApplication = previousApplication;
        this.checklistVersion = checklistVersion;
        this.status = status;
    }

    /**
     * Creates a new DRAFT business verification application pinned to the ACTIVE checklist version.
     */
    public static VerificationApplication createBusinessDraft(
            User owner,
            BusinessProfile businessProfile,
            ChecklistVersion activeChecklistVersion,
            VerificationApplication previousApplication
    ) {
        if (owner == null || owner.getId() == null) {
            throw new IllegalArgumentException("Application owner must be persisted");
        }
        if (businessProfile == null || businessProfile.getId() == null
                || businessProfile.getUser() == null
                || !Objects.equals(businessProfile.getUser().getId(), owner.getId())) {
            throw new IllegalArgumentException("Business profile does not belong to application owner");
        }
        if (activeChecklistVersion == null
                || activeChecklistVersion.getStatus() != ChecklistVersionStatus.ACTIVE) {
            throw new IllegalArgumentException("Business verification draft requires an ACTIVE checklist version");
        }
        if (previousApplication != null) {
            if (previousApplication.getAccountType() != VerificationAccountType.BUSINESS
                    || previousApplication.getBusinessProfile() == null
                    || !Objects.equals(previousApplication.getBusinessProfile().getId(), businessProfile.getId())
                    || !Objects.equals(previousApplication.getUser().getId(), owner.getId())) {
                throw new IllegalArgumentException("Previous application does not belong to the same business");
            }
            if (previousApplication.getStatus() != VerificationApplicationStatus.REJECTED) {
                throw new IllegalArgumentException(
                        "Only REJECTED applications can be linked as previous applications");
            }
        }

        return new VerificationApplication(
                owner,
                VerificationAccountType.BUSINESS,
                businessProfile,
                previousApplication,
                activeChecklistVersion,
                VerificationApplicationStatus.DRAFT
        );
    }

    @PrePersist
    protected void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = OffsetDateTime.now();
    }

    public void submit(Instant timestamp) {
        requireModifiableDraft();
        if (accountType != VerificationAccountType.BUSINESS || checklistVersion == null
                || submittedAt != null || reviewedAt != null) {
            throw new IllegalStateException("Invalid business draft");
        }
        submittedAt = Objects.requireNonNull(timestamp).atOffset(ZoneOffset.UTC);
        status = VerificationApplicationStatus.PENDING;
    }

    public void applyDecision(VerificationDecision review) {
        if (accountType != VerificationAccountType.BUSINESS || status != VerificationApplicationStatus.PENDING
                || reviewedAt != null || review.getVerificationApplication() != this || review.getSubmission() == null) {
            throw new IllegalStateException("Invalid business review");
        }
        status = switch (review.getDecision()) {
            case APPROVED -> VerificationApplicationStatus.APPROVED;
            case REJECTED -> VerificationApplicationStatus.REJECTED;
            default -> throw new IllegalStateException("Unsupported decision");
        };
        reviewedAt = Objects.requireNonNull(review.getCreatedAt());
    }

    public boolean isModifiableDraft() {
        return status == VerificationApplicationStatus.DRAFT;
    }

    public void requireModifiableDraft() {
        if (!isModifiableDraft()) {
            throw new IllegalStateException("Only DRAFT verification applications can be modified");
        }
    }

    public UUID getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public VerificationAccountType getAccountType() {
        return accountType;
    }

    public BusinessProfile getBusinessProfile() {
        return businessProfile;
    }

    public VerificationApplication getPreviousApplication() {
        return previousApplication;
    }

    public ChecklistVersion getChecklistVersion() {
        return checklistVersion;
    }

    public VerificationApplicationStatus getStatus() {
        return status;
    }

    public OffsetDateTime getSubmittedAt() {
        return submittedAt;
    }

    public OffsetDateTime getReviewedAt() {
        return reviewedAt;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }
}
