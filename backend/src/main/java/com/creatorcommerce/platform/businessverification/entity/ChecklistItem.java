package com.creatorcommerce.platform.businessverification.entity;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "verification_checklist_items")
public class ChecklistItem {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "checklist_version_id", nullable = false)
    private ChecklistVersion checklistVersion;

    @Column(name = "document_type", nullable = false, length = 60)
    private String documentType;

    @Column(name = "display_name", nullable = false, length = 150)
    private String displayName;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    @Column(name = "is_required", nullable = false)
    private boolean required = true;

    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected ChecklistItem() {
        // Required by JPA
    }

    public ChecklistItem(
            ChecklistVersion checklistVersion,
            String documentType,
            String displayName,
            String description,
            boolean required,
            int displayOrder
    ) {
        if (checklistVersion == null) {
            throw new IllegalArgumentException("Checklist version must not be null");
        }
        if (documentType == null || documentType.isBlank()) {
            throw new IllegalArgumentException("Document type must not be blank");
        }
        if (displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("Display name must not be blank");
        }
        if (displayOrder <= 0) {
            throw new IllegalArgumentException("Display order must be positive");
        }
        this.checklistVersion = checklistVersion;
        this.documentType = documentType.trim();
        this.displayName = displayName.trim();
        this.description = description;
        this.required = required;
        this.displayOrder = displayOrder;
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

    public ChecklistVersion getChecklistVersion() {
        return checklistVersion;
    }

    public String getDocumentType() {
        return documentType;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getDescription() {
        return description;
    }

    public boolean isRequired() {
        return required;
    }

    public int getDisplayOrder() {
        return displayOrder;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
