
package com.creatorcommerce.platform.business.service;

import com.creatorcommerce.platform.business.dto.BusinessProfileRequest;
import com.creatorcommerce.platform.business.dto.BusinessProfileResponse;
import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.business.repository.BusinessProfileRepository;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.entity.UserRole;
import com.creatorcommerce.platform.identity.repository.UserRepository;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BusinessProfileServiceTest {

    private UserRepository userRepository;
    private BusinessProfileRepository businessProfileRepository;
    private BusinessProfileService service;

    private UUID userId;
    private User businessOwner;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        businessProfileRepository = mock(BusinessProfileRepository.class);

        service = new BusinessProfileService(
                userRepository,
                businessProfileRepository
        );

        userId = UUID.randomUUID();
        businessOwner = mock(User.class);

        when(businessOwner.getRole()).thenReturn(UserRole.BUSINESS_OWNER);

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        userId.toString(),
                        null,
                        List.of()
                )
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldCreateBusinessProfileForAuthenticatedOwner() {

        BusinessProfileRequest request = new BusinessProfileRequest(
                "  Acme Technologies  ",
                "Technology company",
                "https://acme.com",
                "https://acme.com/logo.png",
                "Technology",
                "Pune"
        );

        when(userRepository.findById(userId))
                .thenReturn(Optional.of(businessOwner));

        when(businessProfileRepository.findByUserId(userId))
                .thenReturn(Optional.empty());

        when(businessProfileRepository.save(any(BusinessProfile.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        BusinessProfileResponse response =
                service.createOrUpdateProfile(request);

        assertEquals("Acme Technologies", response.businessName());
        assertEquals("Technology company", response.description());
        assertEquals("https://acme.com", response.websiteUrl());
        assertEquals("https://acme.com/logo.png", response.logoUrl());
        assertEquals("Technology", response.industry());
        assertEquals("Pune", response.location());

        verify(businessProfileRepository).save(any(BusinessProfile.class));
    }

    @Test
    void shouldUpdateExistingBusinessProfile() {

        BusinessProfile existingProfile = mock(BusinessProfile.class);

        BusinessProfileRequest request = new BusinessProfileRequest(
                "Updated Business",
                "Updated description",
                "https://updated.com",
                null,
                "Retail",
                "Mumbai"
        );

        when(userRepository.findById(userId))
                .thenReturn(Optional.of(businessOwner));

        when(businessProfileRepository.findByUserId(userId))
                .thenReturn(Optional.of(existingProfile));

        when(businessProfileRepository.save(existingProfile))
                .thenReturn(existingProfile);

        when(existingProfile.getBusinessName()).thenReturn("Updated Business");

        BusinessProfileResponse response =
                service.createOrUpdateProfile(request);

        assertEquals("Updated Business", response.businessName());

        verify(existingProfile).setBusinessName("Updated Business");
        verify(existingProfile).setDescription("Updated description");
        verify(existingProfile).setWebsiteUrl("https://updated.com");
        verify(existingProfile).setLogoUrl(null);
        verify(existingProfile).setIndustry("Retail");
        verify(existingProfile).setLocation("Mumbai");

        verify(businessProfileRepository).save(existingProfile);
    }

    @Test
    void shouldReturnAuthenticatedOwnersBusinessProfile() {

        BusinessProfile profile = mock(BusinessProfile.class);

        when(businessProfileRepository.findByUserId(userId))
                .thenReturn(Optional.of(profile));

        when(profile.getBusinessName()).thenReturn("Acme Technologies");

        BusinessProfileResponse response = service.getMyProfile();

        assertEquals("Acme Technologies", response.businessName());

        verify(businessProfileRepository).findByUserId(userId);
    }

    @Test
    void shouldThrowWhenBusinessProfileDoesNotExist() {

        when(businessProfileRepository.findByUserId(userId))
                .thenReturn(Optional.empty());

        assertThrows(
                ResourceNotFoundException.class,
                () -> service.getMyProfile()
        );
    }

    @Test
    void shouldRejectUserWhoIsNotBusinessOwner() {

        when(userRepository.findById(userId))
                .thenReturn(Optional.of(businessOwner));

        when(businessOwner.getRole()).thenReturn(UserRole.CREATOR);

        BusinessProfileRequest request = new BusinessProfileRequest(
                "Acme Technologies",
                null,
                null,
                null,
                null,
                null
        );

        assertThrows(
                AccessDeniedException.class,
                () -> service.createOrUpdateProfile(request)
        );

        verify(businessProfileRepository, never())
                .save(any(BusinessProfile.class));
    }

    @Test
    void shouldThrowWhenAuthenticatedUserDoesNotExist() {

        when(userRepository.findById(userId))
                .thenReturn(Optional.empty());

        BusinessProfileRequest request = new BusinessProfileRequest(
                "Acme Technologies",
                null,
                null,
                null,
                null,
                null
        );

        assertThrows(
                ResourceNotFoundException.class,
                () -> service.createOrUpdateProfile(request)
        );

        verify(businessProfileRepository, never())
                .save(any(BusinessProfile.class));
    }
}
