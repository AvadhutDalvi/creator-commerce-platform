package com.creatorcommerce.platform.campaign.service;

import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.business.repository.BusinessProfileRepository;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.entity.UserRole;
import com.creatorcommerce.platform.identity.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.LockModeType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class CampaignActorResolver {
    private final UserRepository users;
    private final BusinessProfileRepository profiles;
    private final EntityManager em;

    public CampaignActorResolver(UserRepository users, BusinessProfileRepository profiles, EntityManager em) {
        this.users = users;
        this.profiles = profiles;
        this.em = em;
    }

    public record Owner(User user, BusinessProfile profile) {}

    public Owner resolve() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth.getName() == null || auth.getAuthorities().stream()
                .noneMatch(a -> "ROLE_BUSINESS_OWNER".equals(a.getAuthority()))) throw denied();
        UUID id;
        try {
            id = UUID.fromString(auth.getName());
        } catch (IllegalArgumentException ex) {
            throw denied();
        }
        if (!id.toString().equalsIgnoreCase(auth.getName())) throw denied();
        User user = users.findById(id).orElseThrow(CampaignActorResolver::denied);
        requireActiveOwner(user);
        BusinessProfile profile = profiles.findByUserId(id)
                .orElseThrow(() -> new ResourceNotFoundException("Business profile not found"));
        return new Owner(user, profile);
    }

    public void revalidate(Owner owner) {
        try {
            em.refresh(owner.user(), LockModeType.PESSIMISTIC_READ);
        } catch (EntityNotFoundException ex) {
            throw denied();
        }
        requireActiveOwner(owner.user());
        // Keep the profile-to-user link stable without serializing independent drafts.
        try {
            em.refresh(owner.profile(), LockModeType.PESSIMISTIC_READ);
        } catch (EntityNotFoundException ex) {
            throw new ResourceNotFoundException("Business profile not found");
        }
        if (!owner.user().getId().equals(owner.profile().getUser().getId())) throw denied();
    }

    private static void requireActiveOwner(User user) {
        if (!user.isActive() || user.getRole() != UserRole.BUSINESS_OWNER) throw denied();
    }

    private static AccessDeniedException denied() {
        return new AccessDeniedException("An active business owner is required");
    }
}
