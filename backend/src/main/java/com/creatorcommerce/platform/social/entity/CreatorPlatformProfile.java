package com.creatorcommerce.platform.social.entity;

import com.creatorcommerce.platform.category.entity.Category;
import com.creatorcommerce.platform.creator.entity.CreatorProfile;
import com.creatorcommerce.platform.social.enums.SocialConnectionStatus;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "creator_platform_profiles")
public class CreatorPlatformProfile {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "creator_profile_id", nullable = false)
    private CreatorProfile creatorProfile;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "category_id", nullable = false)
    private Category category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private SocialPlatform platform;

    @Column(name = "platform_username", nullable = false, length = 150)
    private String platformUsername;

    @Column(name = "profile_url", nullable = false, columnDefinition = "TEXT")
    private String profileUrl;

    @Column(name = "follower_count")
    private Long followerCount;

    @Column(name = "is_verified", nullable = false)
    private boolean verified = false;

    @Column(name = "provider_account_id", length = 255)
    private String providerAccountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "connection_status", nullable = false, length = 30)
    private SocialConnectionStatus connectionStatus =
            SocialConnectionStatus.DISCONNECTED;

    @Column(name = "ownership_verified_at")
    private OffsetDateTime ownershipVerifiedAt;

    @Column(name = "last_synced_at")
    private OffsetDateTime lastSyncedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected CreatorPlatformProfile() {
        // Required by JPA
    }

    public CreatorPlatformProfile(
            CreatorProfile creatorProfile,
            Category category,
            SocialPlatform platform,
            String platformUsername,
            String profileUrl
    ) {
        this.creatorProfile = creatorProfile;
        this.category = category;
        this.platform = platform;
        this.platformUsername = platformUsername;
        this.profileUrl = profileUrl;
    }

    @PrePersist
    protected void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = OffsetDateTime.now();
    }

    public UUID getId() {
        return id;
    }

    public CreatorProfile getCreatorProfile() {
        return creatorProfile;
    }

    public Category getCategory() {
        return category;
    }

    public SocialPlatform getPlatform() {
        return platform;
    }

    public String getPlatformUsername() {
        return platformUsername;
    }

    public String getProfileUrl() {
        return profileUrl;
    }

    public Long getFollowerCount() {
        return followerCount;
    }

    public boolean isVerified() {
        return verified;
    }

    public String getProviderAccountId() {
        return providerAccountId;
    }

    public SocialConnectionStatus getConnectionStatus() {
        return connectionStatus;
    }

    public OffsetDateTime getOwnershipVerifiedAt() {
        return ownershipVerifiedAt;
    }

    public OffsetDateTime getLastSyncedAt() {
        return lastSyncedAt;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setCategory(Category category) {
        this.category = category;
    }

    public void setPlatformUsername(String platformUsername) {
        this.platformUsername = platformUsername;
    }

    public void setProfileUrl(String profileUrl) {
        this.profileUrl = profileUrl;
    }

    public void setFollowerCount(Long followerCount) {
        this.followerCount = followerCount;
    }

    public void setVerified(boolean verified) {
        this.verified = verified;
    }

    public void setProviderAccountId(String providerAccountId) {
        this.providerAccountId = providerAccountId;
    }

    public void setConnectionStatus(SocialConnectionStatus connectionStatus) {
        this.connectionStatus = connectionStatus;
    }

    public void setOwnershipVerifiedAt(OffsetDateTime ownershipVerifiedAt) {
        this.ownershipVerifiedAt = ownershipVerifiedAt;
    }

    public void setLastSyncedAt(OffsetDateTime lastSyncedAt) {
        this.lastSyncedAt = lastSyncedAt;
    }
}
