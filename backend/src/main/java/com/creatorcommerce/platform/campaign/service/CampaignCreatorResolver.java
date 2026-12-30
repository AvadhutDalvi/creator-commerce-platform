package com.creatorcommerce.platform.campaign.service;

import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import com.creatorcommerce.platform.creator.repository.CreatorProfileRepository;
import com.creatorcommerce.platform.identity.entity.UserRole;
import com.creatorcommerce.platform.identity.repository.UserRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class CampaignCreatorResolver {
    private final UserRepository users;
    private final CreatorProfileRepository profiles;

    public CampaignCreatorResolver(UserRepository users, CreatorProfileRepository profiles) {
        this.users = users;
        this.profiles = profiles;
    }

    public void requireCreator() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth.getName() == null || auth.getAuthorities().stream()
                .noneMatch(a -> "ROLE_CREATOR".equals(a.getAuthority()))) throw denied();
        UUID id;
        try {
            id = UUID.fromString(auth.getName());
        } catch (IllegalArgumentException ex) {
            throw denied();
        }
        if (!id.toString().equalsIgnoreCase(auth.getName())) throw denied();
        var user = users.findById(id).orElseThrow(CampaignCreatorResolver::denied);
        if (!user.isActive() || user.getRole() != UserRole.CREATOR) throw denied();
        if (!profiles.existsByUserId(id)) throw new ResourceNotFoundException("Creator profile not found");
    }

    private static AccessDeniedException denied() {
        return new AccessDeniedException("An active creator is required");
    }
}
