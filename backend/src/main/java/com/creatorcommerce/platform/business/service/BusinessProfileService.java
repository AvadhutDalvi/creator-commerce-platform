
package com.creatorcommerce.platform.business.service;

import com.creatorcommerce.platform.business.dto.BusinessProfileRequest;
import com.creatorcommerce.platform.business.dto.BusinessProfileResponse;
import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.business.repository.BusinessProfileRepository;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.entity.UserRole;
import com.creatorcommerce.platform.identity.repository.UserRepository;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class BusinessProfileService {

    private final UserRepository userRepository;
    private final BusinessProfileRepository businessProfileRepository;

    public BusinessProfileService(
            UserRepository userRepository,
            BusinessProfileRepository businessProfileRepository
    ) {
        this.userRepository = userRepository;
        this.businessProfileRepository = businessProfileRepository;
    }

    @Transactional
    public BusinessProfileResponse createOrUpdateProfile(
            BusinessProfileRequest request
    ) {

        UUID userId = getAuthenticatedUserId();

        User user = userRepository.findById(userId)
                .orElseThrow(() ->
                        new ResourceNotFoundException("User not found")
                );

        if (user.getRole() != UserRole.BUSINESS_OWNER) {
            throw new AccessDeniedException(
                    "Only business owners can manage business profiles"
            );
        }

        BusinessProfile profile = businessProfileRepository
                .findByUserId(userId)
                .orElse(null);

        String businessName = request.businessName().trim();

        if (profile == null) {
            profile = new BusinessProfile(
                    user,
                    businessName,
                    normalizeOptionalField(request.description()),
                    normalizeOptionalField(request.websiteUrl()),
                    normalizeOptionalField(request.logoUrl()),
                    normalizeOptionalField(request.industry()),
                    normalizeOptionalField(request.location())
            );
        } else {
            profile.setBusinessName(businessName);
            profile.setDescription(
                    normalizeOptionalField(request.description())
            );
            profile.setWebsiteUrl(
                    normalizeOptionalField(request.websiteUrl())
            );
            profile.setLogoUrl(
                    normalizeOptionalField(request.logoUrl())
            );
            profile.setIndustry(
                    normalizeOptionalField(request.industry())
            );
            profile.setLocation(
                    normalizeOptionalField(request.location())
            );
        }

        BusinessProfile savedProfile =
                businessProfileRepository.save(profile);

        return mapToResponse(savedProfile);
    }

    @Transactional(readOnly = true)
    public BusinessProfileResponse getMyProfile() {

        UUID userId = getAuthenticatedUserId();

        BusinessProfile profile = businessProfileRepository
                .findByUserId(userId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Business profile not found"
                        )
                );

        return mapToResponse(profile);
    }

    private UUID getAuthenticatedUserId() {

        Authentication authentication =
                SecurityContextHolder.getContext().getAuthentication();

        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication.getName() == null
                || authentication.getName().isBlank()
                || "anonymousUser".equals(authentication.getName())) {

            throw new AccessDeniedException("User is not authenticated");
        }

        try {
            return UUID.fromString(authentication.getName());
        } catch (IllegalArgumentException exception) {
            throw new AccessDeniedException(
                    "Invalid authenticated user identity"
            );
        }
    }

    private String normalizeOptionalField(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }

        return value.trim();
    }

    private BusinessProfileResponse mapToResponse(
            BusinessProfile profile
    ) {
        return new BusinessProfileResponse(
                profile.getId(),
                profile.getBusinessName(),
                profile.getDescription(),
                profile.getWebsiteUrl(),
                profile.getLogoUrl(),
                profile.getIndustry(),
                profile.getLocation(),
                profile.getCreatedAt(),
                profile.getUpdatedAt()
        );
    }
}
