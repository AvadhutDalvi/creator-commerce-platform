package com.creatorcommerce.platform.campaign.service;

import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import com.creatorcommerce.platform.creator.repository.CreatorProfileRepository;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.entity.UserRole;
import com.creatorcommerce.platform.identity.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CampaignCreatorResolverTest {
    private final UserRepository users = mock(UserRepository.class);
    private final CreatorProfileRepository profiles = mock(CreatorProfileRepository.class);
    private final CampaignCreatorResolver resolver = new CampaignCreatorResolver(users, profiles);
    private final UUID id = UUID.randomUUID();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void authenticate(String principal, String... roles) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, null, AuthorityUtils.createAuthorityList(roles)));
    }

    @Test
    void requiresTrustedIdentityBeforeLookup() {
        clear();
        assertThrows(AccessDeniedException.class, resolver::requireCreator);
        for (String name : new String[]{"bad", "1-1-1-1-1"}) {
            authenticate(name, "ROLE_CREATOR");
            assertThrows(AccessDeniedException.class, resolver::requireCreator);
        }
        authenticate(id.toString());
        assertThrows(AccessDeniedException.class, resolver::requireCreator);
        authenticate(id.toString(), "ROLE_ADMIN");
        assertThrows(AccessDeniedException.class, resolver::requireCreator);
        verifyNoInteractions(users, profiles);
    }

    @Test
    void checksCurrentUserBeforeProfile() {
        authenticate(id.toString(), "ROLE_CREATOR");
        var user = new User("Example", "creator@example.test", "unused", UserRole.CREATOR);
        assertThrows(AccessDeniedException.class, resolver::requireCreator);
        when(users.findById(id)).thenReturn(Optional.of(user));
        user.setActive(false);
        assertThrows(AccessDeniedException.class, resolver::requireCreator);
        user.setActive(true);
        user.setRole(UserRole.BUSINESS_OWNER);
        assertThrows(AccessDeniedException.class, resolver::requireCreator);
        verifyNoInteractions(profiles);
        user.setRole(UserRole.CREATOR);
        assertThrows(ResourceNotFoundException.class, resolver::requireCreator);
        when(profiles.existsByUserId(id)).thenReturn(true);
        resolver.requireCreator();
        verify(profiles, times(2)).existsByUserId(id);
        verifyNoMoreInteractions(profiles);
    }
}
