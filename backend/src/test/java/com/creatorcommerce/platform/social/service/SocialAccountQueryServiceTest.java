package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.creator.entity.CreatorProfile;
import com.creatorcommerce.platform.creator.repository.CreatorProfileRepository;
import com.creatorcommerce.platform.social.dto.SocialAccountResponse;
import com.creatorcommerce.platform.social.entity.CreatorPlatformProfile;
import com.creatorcommerce.platform.social.enums.SocialConnectionStatus;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import com.creatorcommerce.platform.social.repository.CreatorPlatformProfileRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SocialAccountQueryServiceTest {

    private CreatorProfileRepository creatorProfileRepository;
    private CreatorPlatformProfileRepository platformProfileRepository;
    private SocialAccountQueryService service;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        creatorProfileRepository = mock(CreatorProfileRepository.class);
        platformProfileRepository = mock(CreatorPlatformProfileRepository.class);
        service = new SocialAccountQueryService(
                creatorProfileRepository, platformProfileRepository);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void derivesOwnerFromPrincipalAndReturnsSafeMetadataIncludingDisconnected() {
        UUID userId = UUID.randomUUID();
        UUID creatorProfileId = UUID.randomUUID();
        UUID socialProfileId = UUID.randomUUID();
        setPrincipal(userId);

        CreatorProfile creatorProfile = mock(CreatorProfile.class);
        when(creatorProfile.getId()).thenReturn(creatorProfileId);
        when(creatorProfileRepository.findByUserId(userId))
                .thenReturn(Optional.of(creatorProfile));

        CreatorPlatformProfile disconnected = mock(CreatorPlatformProfile.class);
        when(disconnected.getId()).thenReturn(socialProfileId);
        when(disconnected.getPlatform()).thenReturn(SocialPlatform.YOUTUBE);
        when(disconnected.getPlatformUsername()).thenReturn("channel-name");
        when(disconnected.getProfileUrl()).thenReturn("https://youtube.test/channel");
        when(disconnected.getFollowerCount()).thenReturn(24L);
        when(disconnected.isVerified()).thenReturn(false);
        when(disconnected.getConnectionStatus())
                .thenReturn(SocialConnectionStatus.DISCONNECTED);
        when(platformProfileRepository.findAllByCreatorProfileIdAndPlatform(
                creatorProfileId, SocialPlatform.YOUTUBE))
                .thenReturn(List.of(disconnected));

        List<SocialAccountResponse> result = service.getMyAccounts();

        assertEquals(1, result.size());
        assertEquals(new SocialAccountResponse(
                socialProfileId, SocialPlatform.YOUTUBE, "channel-name",
                "https://youtube.test/channel", 24L, false,
                SocialConnectionStatus.DISCONNECTED), result.getFirst());
        verify(creatorProfileRepository).findByUserId(userId);
        verify(platformProfileRepository).findAllByCreatorProfileIdAndPlatform(
                creatorProfileId, SocialPlatform.YOUTUBE);
    }

    @Test
    void returnsEmptyListWhenCreatorHasNoSocialAccounts() {
        UUID userId = UUID.randomUUID();
        setPrincipal(userId);
        CreatorProfile creatorProfile = mock(CreatorProfile.class);
        UUID creatorProfileId = UUID.randomUUID();
        when(creatorProfile.getId()).thenReturn(creatorProfileId);
        when(creatorProfileRepository.findByUserId(userId))
                .thenReturn(Optional.of(creatorProfile));
        when(platformProfileRepository.findAllByCreatorProfileIdAndPlatform(
                creatorProfileId, SocialPlatform.YOUTUBE)).thenReturn(List.of());

        assertTrue(service.getMyAccounts().isEmpty());
    }

    @Test
    void returnsEmptyListWhenCreatorProfileIsMissing() {
        UUID userId = UUID.randomUUID();
        setPrincipal(userId);
        when(creatorProfileRepository.findByUserId(userId)).thenReturn(Optional.empty());

        assertTrue(service.getMyAccounts().isEmpty());
        verifyNoInteractions(platformProfileRepository);
    }

    private static void setPrincipal(UUID userId) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        userId.toString(), null, List.of()));
    }
}
