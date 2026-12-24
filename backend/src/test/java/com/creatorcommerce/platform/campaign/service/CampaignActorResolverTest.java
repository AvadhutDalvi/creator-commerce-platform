package com.creatorcommerce.platform.campaign.service;

import com.creatorcommerce.platform.business.repository.BusinessProfileRepository;
import com.creatorcommerce.platform.identity.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class CampaignActorResolverTest {
    private final UserRepository users = mock(UserRepository.class);
    private final CampaignActorResolver actors = new CampaignActorResolver(users,
            mock(BusinessProfileRepository.class), mock(EntityManager.class));

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rejectsUntrustedOrMalformedPrincipalBeforeLookup() {
        clear();
        assertThrows(AccessDeniedException.class, actors::resolve);
        for (String name : List.of("bad", "1-1-1-1-1", UUID.randomUUID().toString())) {
            String role = name.length() == 36 ? "ROLE_ADMIN" : "ROLE_BUSINESS_OWNER";
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                    name, null, List.of(new SimpleGrantedAuthority(role))));
            assertThrows(AccessDeniedException.class, actors::resolve);
        }
        verifyNoInteractions(users);
    }
}
