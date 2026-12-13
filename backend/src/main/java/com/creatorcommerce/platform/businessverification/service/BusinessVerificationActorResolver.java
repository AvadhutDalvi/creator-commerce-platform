package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.business.repository.BusinessProfileRepository;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.entity.UserRole;
import com.creatorcommerce.platform.identity.repository.UserRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class BusinessVerificationActorResolver {

    private final UserRepository userRepository;
    private final BusinessProfileRepository businessProfileRepository;

    public BusinessVerificationActorResolver(
            UserRepository userRepository,
            BusinessProfileRepository businessProfileRepository
    ) {
        this.userRepository = userRepository;
        this.businessProfileRepository = businessProfileRepository;
    }

    public ResolvedBusinessOwner resolveBusinessOwnerForRead() {
        User owner = loadActiveBusinessOwner();
        BusinessProfile profile = businessProfileRepository.findByUserId(owner.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Business profile not found"));
        return new ResolvedBusinessOwner(owner, profile);
    }

    public ResolvedBusinessOwner resolveBusinessOwnerForDraftCreation() {
        User owner = loadActiveBusinessOwner();
        BusinessProfile profile = businessProfileRepository.findByUserIdForUpdate(owner.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Business profile not found"));
        return new ResolvedBusinessOwner(owner, profile);
    }

    private User loadActiveBusinessOwner() {
        UUID userId = extractAuthenticatedUserId();
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        if (!user.isActive()) {
            throw new AccessDeniedException("User account is inactive");
        }
        if (user.getRole() != UserRole.BUSINESS_OWNER) {
            throw new AccessDeniedException("Only business owners can access business verification");
        }
        return user;
    }

    private static UUID extractAuthenticatedUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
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
            throw new AccessDeniedException("Invalid authenticated user identity");
        }
    }

    public record ResolvedBusinessOwner(User owner, BusinessProfile businessProfile) {
    }
}
