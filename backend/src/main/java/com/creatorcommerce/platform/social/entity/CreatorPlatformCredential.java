package com.creatorcommerce.platform.social.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "creator_platform_credentials")
public class CreatorPlatformCredential {

    public enum CredentialStatus {
        ACTIVE,
        REFRESH_REQUIRED,
        INVALID,
        REVOKED
    }

    @Id
    @Column(name = "creator_platform_profile_id", nullable = false)
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @MapsId
    @JoinColumn(name = "creator_platform_profile_id", nullable = false)
    private CreatorPlatformProfile creatorPlatformProfile;

    @Column(name = "access_token_ciphertext", nullable = false, columnDefinition = "TEXT")
    private String accessTokenCiphertext;

    @Column(name = "refresh_token_ciphertext", columnDefinition = "TEXT")
    private String refreshTokenCiphertext;

    @Column(name = "token_expires_at")
    private OffsetDateTime tokenExpiresAt;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "granted_scopes", nullable = false, columnDefinition = "TEXT[]")
    private String[] grantedScopes = new String[0];

    @Enumerated(EnumType.STRING)
    @Column(name = "credential_status", nullable = false, length = 30)
    private CredentialStatus credentialStatus = CredentialStatus.ACTIVE;

    @Column(name = "last_refreshed_at")
    private OffsetDateTime lastRefreshedAt;

    @Column(name = "key_version", nullable = false)
    private Integer keyVersion = 1;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected CreatorPlatformCredential() {
    }

    public CreatorPlatformCredential(
            CreatorPlatformProfile creatorPlatformProfile,
            String accessTokenCiphertext,
            String refreshTokenCiphertext,
            OffsetDateTime tokenExpiresAt,
            String[] grantedScopes,
            Integer keyVersion) {
        this.creatorPlatformProfile = creatorPlatformProfile;
        // @MapsId derives this shared key from the associated profile on persist.
        // Leave the ID unset so Spring Data treats this credential as new and calls persist,
        // rather than merging a new derived-identity entity.
        this.accessTokenCiphertext = accessTokenCiphertext;
        this.refreshTokenCiphertext = refreshTokenCiphertext;
        this.tokenExpiresAt = tokenExpiresAt;
        this.grantedScopes = grantedScopes == null ? new String[0] : grantedScopes;
        this.keyVersion = keyVersion;
        this.credentialStatus = CredentialStatus.ACTIVE;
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

    public CreatorPlatformProfile getCreatorPlatformProfile() {
        return creatorPlatformProfile;
    }

    public String getAccessTokenCiphertext() {
        return accessTokenCiphertext;
    }

    public String getRefreshTokenCiphertext() {
        return refreshTokenCiphertext;
    }

    public OffsetDateTime getTokenExpiresAt() {
        return tokenExpiresAt;
    }

    public String[] getGrantedScopes() {
        return grantedScopes;
    }

    public CredentialStatus getCredentialStatus() {
        return credentialStatus;
    }

    public OffsetDateTime getLastRefreshedAt() {
        return lastRefreshedAt;
    }

    public Integer getKeyVersion() {
        return keyVersion;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void updateTokens(
            String accessTokenCiphertext,
            String refreshTokenCiphertext,
            OffsetDateTime tokenExpiresAt,
            String[] grantedScopes,
            Integer keyVersion) {
        this.accessTokenCiphertext = accessTokenCiphertext;
        this.refreshTokenCiphertext = refreshTokenCiphertext;
        this.tokenExpiresAt = tokenExpiresAt;
        this.grantedScopes = grantedScopes == null ? new String[0] : grantedScopes;
        this.keyVersion = keyVersion;
        this.credentialStatus = CredentialStatus.ACTIVE;
        this.lastRefreshedAt = OffsetDateTime.now();
    }

    public void setCredentialStatus(CredentialStatus credentialStatus) {
        this.credentialStatus = credentialStatus;
    }
}
