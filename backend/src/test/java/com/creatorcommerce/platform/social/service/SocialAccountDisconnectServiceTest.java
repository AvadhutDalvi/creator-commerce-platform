package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import com.creatorcommerce.platform.creator.entity.CreatorProfile;
import com.creatorcommerce.platform.creator.repository.CreatorProfileRepository;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.social.entity.CreatorPlatformCredential;
import com.creatorcommerce.platform.social.entity.CreatorPlatformProfile;
import com.creatorcommerce.platform.social.enums.SocialConnectionStatus;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import com.creatorcommerce.platform.social.repository.CreatorPlatformCredentialRepository;
import com.creatorcommerce.platform.social.repository.CreatorPlatformProfileRepository;
import com.creatorcommerce.platform.social.repository.SocialOAuthTransactionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.dao.PessimisticLockingFailureException;

import java.util.Optional;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SocialAccountDisconnectServiceTest {

    private CreatorPlatformProfileRepository profileRepository;
    private CreatorPlatformCredentialRepository credentialRepository;
    private SocialOAuthTransactionRepository transactionRepository;
    private CreatorProfileRepository creatorProfileRepository;
    private SocialAccountDisconnectService service;
    private UUID userId;
    private UUID profileId;
    private CreatorPlatformProfile profile;
    private CreatorPlatformCredential credential;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        profileId = UUID.randomUUID();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(userId.toString(), null, List.of()));
        profileRepository = mock(CreatorPlatformProfileRepository.class);
        credentialRepository = mock(CreatorPlatformCredentialRepository.class);
        transactionRepository = mock(SocialOAuthTransactionRepository.class);
        creatorProfileRepository = mock(CreatorProfileRepository.class);
        service = new SocialAccountDisconnectService(
                profileRepository, credentialRepository, transactionRepository,
                creatorProfileRepository);

        User user = mock(User.class);
        when(user.getId()).thenReturn(userId);
        CreatorProfile owner = mock(CreatorProfile.class);
        when(owner.getUser()).thenReturn(user);
        UUID creatorProfileId = UUID.randomUUID();
        when(owner.getId()).thenReturn(creatorProfileId);
        when(creatorProfileRepository.findByIdForUpdate(creatorProfileId))
                .thenReturn(Optional.of(owner));
        profile = mock(CreatorPlatformProfile.class);
        when(profile.getId()).thenReturn(profileId);
        when(profile.getCreatorProfile()).thenReturn(owner);
        when(profile.getPlatform()).thenReturn(SocialPlatform.YOUTUBE);
        when(profileRepository.findById(profileId)).thenReturn(Optional.of(profile));
        when(profileRepository.findByIdForUpdate(profileId)).thenReturn(Optional.of(profile));
        credential = mock(CreatorPlatformCredential.class);
        when(credentialRepository.findByIdForUpdate(profileId)).thenReturn(Optional.of(credential));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void disconnectsLocallyWithCredentialBeforeProfileLockAndCancelsOpenTransactions() {
        service.disconnect(profileId);

        InOrder order = inOrder(credentialRepository, profileRepository,
                creatorProfileRepository, transactionRepository);
        order.verify(credentialRepository).findByIdForUpdate(profileId);
        order.verify(profileRepository).findByIdForUpdate(profileId);
        order.verify(creatorProfileRepository).findByIdForUpdate(
                profile.getCreatorProfile().getId());
        order.verify(credentialRepository).delete(credential);
        order.verify(profileRepository).save(profile);
        order.verify(transactionRepository).cancelOpenYouTubeTransactions(userId);
        verify(profile).setConnectionStatus(SocialConnectionStatus.DISCONNECTED);
    }

    @Test
    void repeatedDisconnectIsIdempotentAndStillCancelsOpenTransactions() {
        when(profile.getConnectionStatus()).thenReturn(SocialConnectionStatus.DISCONNECTED);
        when(credentialRepository.findByIdForUpdate(profileId)).thenReturn(Optional.empty());

        assertDoesNotThrow(() -> service.disconnect(profileId));

        verify(credentialRepository, never()).delete(any(CreatorPlatformCredential.class));
        verify(profile, never()).setConnectionStatus(any());
        verify(profileRepository, never()).save(any());
        verify(transactionRepository).cancelOpenYouTubeTransactions(userId);
    }

    @Test
    void missingOrOtherOwnerProfileReturnsSameNotFoundWithoutMutation() {
        User otherUser = mock(User.class);
        when(otherUser.getId()).thenReturn(UUID.randomUUID());
        CreatorProfile otherOwner = mock(CreatorProfile.class);
        when(otherOwner.getUser()).thenReturn(otherUser);
        when(profile.getCreatorProfile()).thenReturn(otherOwner);

        ResourceNotFoundException exception = assertThrows(
                ResourceNotFoundException.class, () -> service.disconnect(profileId));

        assertEquals("Social account was not found.", exception.getMessage());
        verifyNoInteractions(credentialRepository, transactionRepository,
                creatorProfileRepository);
        verify(profileRepository, never()).save(any());
    }

    @Test
    void instagramDisconnectIsRejectedBeforeAnyStateChange() {
        when(profile.getPlatform()).thenReturn(SocialPlatform.INSTAGRAM);

        assertThrows(ResourceConflictException.class, () -> service.disconnect(profileId));

        verifyNoInteractions(credentialRepository, transactionRepository);
        verifyNoInteractions(creatorProfileRepository);
        verify(profileRepository, never()).findByIdForUpdate(any());
        verify(profileRepository, never()).save(any());
    }

    @Test
    void lockFailurePropagatesBeforeAnyMutation() {
        when(credentialRepository.findByIdForUpdate(profileId))
                .thenThrow(new PessimisticLockingFailureException("busy"));

        assertThrows(PessimisticLockingFailureException.class,
                () -> service.disconnect(profileId));

        verify(profileRepository, never()).findByIdForUpdate(any());
        verify(profileRepository, never()).save(any());
        verify(credentialRepository, never()).delete(any());
        verifyNoInteractions(transactionRepository, creatorProfileRepository);
    }
}
