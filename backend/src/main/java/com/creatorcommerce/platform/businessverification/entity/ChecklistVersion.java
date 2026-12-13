package com.creatorcommerce.platform.businessverification.entity;

import com.creatorcommerce.platform.businessverification.enums.ChecklistVersionStatus;
import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "verification_checklist_versions")
public class ChecklistVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "version_number", nullable = false)
    private int versionNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ChecklistVersionStatus status = ChecklistVersionStatus.DRAFT;

    @Column(name = "title", nullable = false, length = 150)
    private String title;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "activated_at")
    private OffsetDateTime activatedAt;

    @Column(name = "retired_at")
    private OffsetDateTime retiredAt;

    protected ChecklistVersion() {
        // Required by JPA
    }

    public ChecklistVersion(int versionNumber, String title, String description) {
        if (versionNumber <= 0) {
            throw new IllegalArgumentException("Checklist version number must be positive");
        }
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("Checklist version title must not be blank");
        }
        this.versionNumber = versionNumber;
        this.title = title.trim();
        this.description = description;
        this.status = ChecklistVersionStatus.DRAFT;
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

    public int getVersionNumber() {
        return versionNumber;
    }

    public ChecklistVersionStatus getStatus() {
        return status;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getActivatedAt() {
        return activatedAt;
    }

    public OffsetDateTime getRetiredAt() {
        return retiredAt;
    }
}
