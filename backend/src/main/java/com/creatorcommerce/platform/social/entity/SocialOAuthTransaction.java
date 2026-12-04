package com.creatorcommerce.platform.social.entity;

import com.creatorcommerce.platform.social.enums.OAuthTransactionStatus;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "social_oauth_transactions")
public class SocialOAuthTransaction {

    @Id
    @Column(name = "state_hash", nullable = false, length = 64)
    private String stateHash;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "category_id", nullable = false)
    private UUID categoryId;

    @Enumerated(EnumType.STRING)
    @Column(name = "platform", nullable = false, length = 40)
    private SocialPlatform platform;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private OAuthTransactionStatus status = OAuthTransactionStatus.PENDING;

    @Column(name = "expires_at", nullable = false)
    private OffsetDateTime expiresAt;

    @Column(name = "processing_started_at")
    private OffsetDateTime processingStartedAt;

    @Column(name = "completed_at")
    private OffsetDateTime completedAt;

    @Column(name = "pkce_verifier_ciphertext", columnDefinition = "TEXT")
    private String pkceVerifierCiphertext;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected SocialOAuthTransaction() {
    }

    public SocialOAuthTransaction(
            String stateHash,
            UUID userId,
            UUID categoryId,
            SocialPlatform platform,
            OffsetDateTime expiresAt,
            String pkceVerifierCiphertext) {
        this.stateHash = stateHash;
        this.userId = userId;
        this.categoryId = categoryId;
        this.platform = platform;
        this.expiresAt = expiresAt;
        this.pkceVerifierCiphertext = pkceVerifierCiphertext;
        this.status = OAuthTransactionStatus.PENDING;
    }

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = OffsetDateTime.now();
        }
    }

    public String getStateHash() {
        return stateHash;
    }

    public UUID getUserId() {
        return userId;
    }

    public UUID getCategoryId() {
        return categoryId;
    }

    public SocialPlatform getPlatform() {
        return platform;
    }

    public OAuthTransactionStatus getStatus() {
        return status;
    }

    public OffsetDateTime getExpiresAt() {
        return expiresAt;
    }

    public OffsetDateTime getProcessingStartedAt() {
        return processingStartedAt;
    }

    public OffsetDateTime getCompletedAt() {
        return completedAt;
    }

    public String getPkceVerifierCiphertext() {
        return pkceVerifierCiphertext;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void markProcessing() {
        this.status = OAuthTransactionStatus.PROCESSING;
        this.processingStartedAt = OffsetDateTime.now();
    }

    public void markCompleted(OAuthTransactionStatus terminalStatus) {
        if (terminalStatus == OAuthTransactionStatus.PENDING
                || terminalStatus == OAuthTransactionStatus.PROCESSING) {
            throw new IllegalArgumentException(
                    "A completed OAuth transaction must have a terminal status");
        }

        this.status = terminalStatus;
        this.completedAt = OffsetDateTime.now();
    }
}