package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.category.repository.CategoryRepository;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.creator.entity.CreatorProfile;
import com.creatorcommerce.platform.creator.entity.CreatorProfileCategory;
import com.creatorcommerce.platform.creator.repository.CreatorProfileCategoryRepository;
import com.creatorcommerce.platform.creator.repository.CreatorProfileRepository;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.entity.UserRole;
import com.creatorcommerce.platform.identity.repository.UserRepository;
import com.creatorcommerce.platform.social.dto.OAuthStartResponse;
import com.creatorcommerce.platform.social.dto.SocialOAuthCallbackContext;
import com.creatorcommerce.platform.social.entity.CreatorPlatformCredential;
import com.creatorcommerce.platform.social.entity.SocialOAuthTransaction;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import com.creatorcommerce.platform.social.enums.OAuthTransactionStatus;
import com.creatorcommerce.platform.social.repository.SocialOAuthTransactionRepository;
import com.creatorcommerce.platform.social.repository.CreatorPlatformCredentialRepository;
import com.creatorcommerce.platform.social.repository.CreatorPlatformProfileRepository;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class SocialOAuthService {

    private static final int STATE_BYTES = 32;
    private static final int PKCE_VERIFIER_BYTES = 32;
    private static final int TRANSACTION_TTL_MINUTES = 10;

    private final UserRepository userRepository;
    private final CreatorProfileRepository creatorProfileRepository;
    private final CreatorProfileCategoryRepository creatorProfileCategoryRepository;
    private final CategoryRepository categoryRepository;
    private final SocialOAuthTransactionRepository transactionRepository;
    private final CreatorPlatformCredentialRepository credentialRepository;
    private final CreatorPlatformProfileRepository platformProfileRepository;
    private final TokenEncryptionService tokenEncryptionService;
    private final SocialOAuthAuthorizationUrlBuilder authorizationUrlBuilder;
    private final SecureRandom secureRandom = new SecureRandom();

    public SocialOAuthService(
            UserRepository userRepository,
            CreatorProfileRepository creatorProfileRepository,
            CreatorProfileCategoryRepository creatorProfileCategoryRepository,
            CategoryRepository categoryRepository,
            SocialOAuthTransactionRepository transactionRepository,
            CreatorPlatformCredentialRepository credentialRepository,
            CreatorPlatformProfileRepository platformProfileRepository,
            TokenEncryptionService tokenEncryptionService,
            SocialOAuthAuthorizationUrlBuilder authorizationUrlBuilder
    ) {
        this.userRepository = userRepository;
        this.creatorProfileRepository = creatorProfileRepository;
        this.creatorProfileCategoryRepository = creatorProfileCategoryRepository;
        this.categoryRepository = categoryRepository;
        this.transactionRepository = transactionRepository;
        this.credentialRepository = credentialRepository;
        this.platformProfileRepository = platformProfileRepository;
        this.tokenEncryptionService = tokenEncryptionService;
        this.authorizationUrlBuilder = authorizationUrlBuilder;
    }

    @Transactional
    public OAuthStartResponse createAuthorizationRequest(
            SocialPlatform platform,
            UUID categoryId
    ) {
        if (platform == null || categoryId == null) {
            throw new IllegalArgumentException(
                    "Platform and category are required."
            );
        }
        requireEnabledPlatform(platform);

        UUID userId = getAuthenticatedUserId();

        User user = userRepository.findById(userId)
                .orElseThrow(() ->
                        new IllegalStateException("Authenticated user not found.")
                );

        if (!user.isActive() || user.getRole() != UserRole.CREATOR) {
            throw new IllegalStateException(
                    "Only active creator accounts can connect social accounts."
            );
        }

        CreatorProfile creatorProfile = creatorProfileRepository
                .findByUserId(userId)
                .orElseThrow(() ->
                        new IllegalStateException("Creator profile not found.")
                );

        // Serialize YouTube initiation against disconnect and callback persistence.
        if (platform == SocialPlatform.YOUTUBE) {
            CreatorProfile lockedCreatorProfile = creatorProfileRepository
                    .findByIdForUpdate(creatorProfile.getId())
                    .orElseThrow(() -> new IllegalStateException(
                            "Creator profile is no longer available."));
            if (lockedCreatorProfile.getUser() == null
                    || !userId.equals(lockedCreatorProfile.getUser().getId())) {
                throw new IllegalStateException("Creator profile ownership changed.");
            }
        }

        boolean requestConsent = platform == SocialPlatform.YOUTUBE
                && !hasUsableYouTubeRefreshToken(creatorProfile.getId());

        boolean categoryIsSelected =
                creatorProfileCategoryRepository
                        .findAllByCreatorProfileId(creatorProfile.getId())
                        .stream()
                        .map(CreatorProfileCategory::getCategory)
                        .anyMatch(category ->
                                category.getId().equals(categoryId)
                        );

        if (!categoryIsSelected) {
            throw new IllegalArgumentException(
                    "The category is not selected by this creator."
            );
        }

        boolean categoryIsActive = categoryRepository
                .findAllByIdInAndActiveTrue(Set.of(categoryId))
                .stream()
                .anyMatch(category -> category.getId().equals(categoryId));

        if (!categoryIsActive) {
            throw new IllegalArgumentException(
                    "The selected category is inactive or invalid."
            );
        }

        String state = generateRandomUrlSafeValue(STATE_BYTES);
        String stateHash = sha256Hex(state);

        String verifier = generateRandomUrlSafeValue(
                PKCE_VERIFIER_BYTES
        );

        String codeChallenge = base64Url(
                sha256(verifier.getBytes(StandardCharsets.US_ASCII))
        );

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime expiresAt =
                now.plusMinutes(TRANSACTION_TTL_MINUTES);

        String encryptedVerifier =
                tokenEncryptionService.encrypt(verifier);

        SocialOAuthTransaction transaction =
                new SocialOAuthTransaction(
                        stateHash,
                        userId,
                        categoryId,
                        platform,
                        expiresAt,
                        encryptedVerifier
                );

        transactionRepository.save(transaction);

        String authorizationUrl =
                authorizationUrlBuilder.buildAuthorizationUrl(
                        platform,
                        state,
                        codeChallenge,
                        "S256",
                        requestConsent
                );

        return new OAuthStartResponse(
                platform,
                authorizationUrl,
                state,
                codeChallenge,
                "S256",
                expiresAt
        );
    }
    public SocialOAuthCallbackContext beginCallback(
            SocialPlatform platform,
            String state
    ) {
        if (platform == SocialPlatform.INSTAGRAM) {
            throw instagramUnavailable();
        }
        if (platform == null || state == null
                || !state.matches("[A-Za-z0-9_-]{43}")) {
            throw new IllegalArgumentException(
                    "Invalid OAuth callback parameters.");
        }

        String stateHash = sha256Hex(state);

        SocialOAuthTransaction transaction = transactionRepository
                .findById(stateHash)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Invalid or expired OAuth state."));

        if (transaction.getPlatform() != platform) {
            throw new IllegalArgumentException(
                    "OAuth provider does not match the transaction.");
        }

        if (transaction.getStatus() != OAuthTransactionStatus.PENDING) {
            throw new IllegalArgumentException(
                    "OAuth state has already been used.");
        }

        if (!transaction.getExpiresAt().isAfter(
                OffsetDateTime.now(ZoneOffset.UTC))) {
            transaction.markCompleted(OAuthTransactionStatus.EXPIRED);
            transactionRepository.save(transaction);
            throw new IllegalArgumentException(
                    "OAuth state has expired.");
        }

        int consumed = transactionRepository.consumePendingState(
                stateHash, transaction.getUserId());

        if (consumed != 1) {
            throw new IllegalArgumentException(
                    "OAuth state is invalid, expired, or already used.");
        }

        String verifier;

        try {
            verifier = tokenEncryptionService.decrypt(
                    transaction.getPkceVerifierCiphertext());
        } catch (RuntimeException exception) {
            transaction.markCompleted(OAuthTransactionStatus.FAILED);
            transactionRepository.save(transaction);
            throw new IllegalStateException(
                    "Unable to process OAuth transaction.");
        }

        return new SocialOAuthCallbackContext(
                transaction.getUserId(),
                transaction.getCategoryId(),
                transaction.getPlatform(),
                verifier,
                stateHash
        );
    }

    @Transactional
    public void completeTransaction(
            String stateHash,
            OAuthTransactionStatus terminalStatus
    ) {
        if (stateHash == null || !stateHash.matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("Invalid OAuth state hash.");
        }

        if (terminalStatus == null
                || terminalStatus == OAuthTransactionStatus.PENDING
                || terminalStatus == OAuthTransactionStatus.PROCESSING) {
            throw new IllegalArgumentException(
                    "A valid terminal OAuth status is required."
            );
        }

        int updated = transactionRepository.completeProcessingTransaction(
                stateHash,
                terminalStatus.name()
        );

        if (updated != 1) {
            throw new IllegalStateException(
                    "OAuth transaction could not be completed."
            );
        }
    }

    private UUID getAuthenticatedUserId() {
        Authentication authentication =
                SecurityContextHolder.getContext().getAuthentication();

        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication.getName() == null) {
            throw new IllegalStateException(
                    "User is not authenticated."
            );
        }

        try {
            return UUID.fromString(authentication.getName());
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException(
                    "Authenticated principal is not a valid user ID."
            );
        }
    }

    private static void requireEnabledPlatform(SocialPlatform platform) {
        if (platform == SocialPlatform.INSTAGRAM) {
            throw instagramUnavailable();
        }
    }

    private static ResourceConflictException instagramUnavailable() {
        return new ResourceConflictException(
                "Instagram integration is not available in this release.");
    }

    private boolean hasUsableYouTubeRefreshToken(
            UUID creatorProfileId) {
        return platformProfileRepository.findAllByCreatorProfileId(creatorProfileId)
                .stream()
                .filter(profile -> profile.getPlatform() == SocialPlatform.YOUTUBE)
                .map(profile -> credentialRepository.findById(profile.getId()))
                .flatMap(Optional::stream)
                .anyMatch(SocialOAuthService::hasUsableRefreshToken);
    }

    private static boolean hasUsableRefreshToken(
            CreatorPlatformCredential credential) {
        return credential.getRefreshTokenCiphertext() != null
                && !credential.getRefreshTokenCiphertext().isBlank()
                && credential.getCredentialStatus()
                != CreatorPlatformCredential.CredentialStatus.INVALID
                && credential.getCredentialStatus()
                != CreatorPlatformCredential.CredentialStatus.REVOKED;
    }

    private String generateRandomUrlSafeValue(int byteLength) {
        byte[] randomBytes = new byte[byteLength];
        secureRandom.nextBytes(randomBytes);
        return base64Url(randomBytes);
    }

    private String sha256Hex(String value) {
        return HexFormat.of().formatHex(
                sha256(value.getBytes(StandardCharsets.UTF_8))
        );
    }

    private byte[] sha256(byte[] value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value);
        } catch (Exception exception) {
            throw new IllegalStateException(
                    "SHA-256 is not available.", exception
            );
        }
    }

    private String base64Url(byte[] value) {
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(value);
    }
}
