package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.entity.UserRole;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.LockModeType;
import com.creatorcommerce.platform.identity.repository.UserRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
class BusinessVerificationAdminActorResolver {
    private final UserRepository users;

    BusinessVerificationAdminActorResolver(UserRepository users) {
        this.users = users;
    }

    UUID principalId() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth.getName() == null
                || auth.getAuthorities().stream().noneMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()))) {
            throw denied();
        }
        UUID id;
        try {
            id = UUID.fromString(auth.getName());
        } catch (IllegalArgumentException invalid) {
            throw denied();
        }
        return id;
    }

    UUID requireAdmin() {
        UUID id = principalId();
        var admin = users.findById(id).orElseThrow(this::denied);
        if (!admin.isActive() || admin.getRole() != UserRole.ADMIN) {
            throw denied();
        }
        return id;
    }

    User lockAdmin(UUID id, EntityManager em) {
        var admin = users.findById(id).orElseThrow(this::denied);
        try {
            em.refresh(admin, LockModeType.PESSIMISTIC_READ);
        } catch (EntityNotFoundException removed) {
            throw denied();
        }
        if (!admin.isActive() || admin.getRole() != UserRole.ADMIN) {
            throw denied();
        }
        return admin;
    }

    private AccessDeniedException denied() {
        return new AccessDeniedException("Active administrator required");
    }
}
