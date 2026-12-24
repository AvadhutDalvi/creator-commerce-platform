package com.creatorcommerce.platform.campaign.entity;

import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.campaign.dto.CreateCampaignDraftRequest;
import com.creatorcommerce.platform.campaign.enums.CampaignStatus;
import com.creatorcommerce.platform.category.entity.Category;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Entity
@Table(name = "campaigns")
public class Campaign {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "business_profile_id", nullable = false, updatable = false)
    private BusinessProfile businessProfile;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "category_id", nullable = false)
    private Category category;

    @Column(name = "category", nullable = false, length = 100)
    private String legacyCategory;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(nullable = false, columnDefinition = "text")
    private String description;

    @Column(name = "budget_minor", nullable = false)
    private long budgetMinor;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "max_creators", nullable = false)
    private int maxCreators;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private CampaignStatus status;

    @Version
    @Column(nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @Column(name = "published_at")
    private OffsetDateTime publishedAt;

    protected Campaign() {}

    public static Campaign createDraft(BusinessProfile owner, Category selected, CreateCampaignDraftRequest fields) {
        Campaign draft = new Campaign();
        draft.businessProfile = java.util.Objects.requireNonNull(owner);
        draft.status = CampaignStatus.DRAFT;
        draft.updateDraft(selected, fields);
        return draft;
    }

    public void requireDraft() {
        if (status != CampaignStatus.DRAFT) throw new ResourceConflictException("Only drafts can be edited");
    }

    public void updateDraft(Category selected, CreateCampaignDraftRequest fields) {
        requireDraft();
        if (!fields.categoryId().equals(selected.getId()) || !selected.isActive()) {
            throw new IllegalArgumentException("Select an active category");
        }
        if (category == null || !category.getId().equals(selected.getId())) {
            category = selected;
            legacyCategory = selected.getSlug();
        }
        title = fields.title();
        description = fields.description();
        budgetMinor = fields.budgetMinor();
        currency = fields.currency();
        maxCreators = fields.maxCreators();
        startDate = fields.startDate();
        endDate = fields.endDate();
    }

    public void requirePublishable(long expectedVersion) {
        if (status != CampaignStatus.DRAFT || publishedAt != null) {
            throw new ResourceConflictException("Campaign is not an unpublished draft");
        }
        if (version == null || version != expectedVersion) throw new ResourceConflictException("Stale campaign version");
        if (version == Long.MAX_VALUE) throw new ResourceConflictException("Campaign version exhausted");
    }

    public void publish(long expectedVersion, OffsetDateTime publicationTime) {
        requirePublishable(expectedVersion);
        publishedAt = java.util.Objects.requireNonNull(publicationTime);
        status = CampaignStatus.PUBLISHED;
    }

    @PrePersist
    private void onCreate() {
        onUpdate();
        createdAt = updatedAt;
    }

    @PreUpdate
    private void onUpdate() {
        updatedAt = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
    }

    public UUID getId() { return id; }
    public BusinessProfile getBusinessProfile() { return businessProfile; }
    public Category getCategory() { return category; }
    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public long getBudgetMinor() { return budgetMinor; }
    public String getCurrency() { return currency; }
    public int getMaxCreators() { return maxCreators; }
    public LocalDate getStartDate() { return startDate; }
    public LocalDate getEndDate() { return endDate; }
    public CampaignStatus getStatus() { return status; }
    public Long getVersion() { return version; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
    public OffsetDateTime getPublishedAt() { return publishedAt; }
}
