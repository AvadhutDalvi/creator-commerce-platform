
package com.creatorcommerce.platform.identity.service;

import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.business.repository.BusinessProfileRepository;
import com.creatorcommerce.platform.common.exception.InvalidCredentialsException;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.creator.entity.CreatorProfile;
import com.creatorcommerce.platform.creator.repository.CreatorProfileRepository;
import com.creatorcommerce.platform.identity.dto.AuthResponse;
import com.creatorcommerce.platform.identity.dto.BusinessAccountRegistrationRequest;
import com.creatorcommerce.platform.identity.dto.CreatorRegistrationRequest;
import com.creatorcommerce.platform.identity.dto.LoginRequest;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.entity.UserRole;
import com.creatorcommerce.platform.identity.repository.UserRepository;
import com.creatorcommerce.platform.identity.security.JwtService;

import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final CreatorProfileRepository creatorProfileRepository;
    private final BusinessProfileRepository businessProfileRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public AuthService(
            UserRepository userRepository,
            CreatorProfileRepository creatorProfileRepository,
            BusinessProfileRepository businessProfileRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService
    ) {
        this.userRepository = userRepository;
        this.creatorProfileRepository = creatorProfileRepository;
        this.businessProfileRepository = businessProfileRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    // Creator registration
    @Transactional
    public AuthResponse registerCreator(
            CreatorRegistrationRequest request
    ) {
        validateEmailAndPassword(request.email(), request.password());

        String username = request.username().trim();
        String email = normalizeEmail(request.email());

        if (creatorProfileRepository.existsByUsernameIgnoreCase(username)) {
            throw new ResourceConflictException(
                    "Creator username is already taken"
            );
        }

        if (userRepository.existsByEmail(email)) {
            throw new ResourceConflictException(
                    "Email is already registered"
            );
        }


        User user = new User(
                request.fullName().trim(),
                email,
                passwordEncoder.encode(request.password()),
                UserRole.CREATOR
        );

        user = userRepository.save(user);

        CreatorProfile profile = new CreatorProfile(
                user,
                username,
                request.bio(),
                request.profileImageUrl(),
                request.location(),
                request.primaryCategory()
        );

        creatorProfileRepository.save(profile);

        return createAuthResponse(user);
    }

    // Business registration
    @Transactional
    public AuthResponse registerBusiness(
            BusinessAccountRegistrationRequest request
    ) {
        validateEmailAndPassword(request.email(), request.password());

        String email = normalizeEmail(request.email());

        if (userRepository.existsByEmail(email)) {
            throw new ResourceConflictException("Email is already registered");
        }

        User user = new User(
                request.fullName().trim(),
                email,
                passwordEncoder.encode(request.password()),
                UserRole.BUSINESS_OWNER
        );

        user = userRepository.save(user);

        BusinessProfile profile = new BusinessProfile(
                user,
                request.businessName().trim(),
                request.description(),
                request.websiteUrl(),
                null,
                request.industry(),
                request.location()
        );

        businessProfileRepository.save(profile);

        return createAuthResponse(user);
    }

    // Login
    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request) {

        String email = normalizeEmail(request.email());

        User user = userRepository.findByEmail(normalizeEmail(request.email()))
                .orElseThrow(() ->
                        new InvalidCredentialsException("Invalid email or password"));

        if (!user.isActive() ||
                !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new InvalidCredentialsException("Invalid email or password");
        }

        return createAuthResponse(user);
    }

    // Validate email uniqueness and BCrypt password length
    private void validateEmailAndPassword(
            String email,
            String password
    ) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException(
                    "Password must not exceed 72 bytes"
            );
        }
    }

    // Normalize email
    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    // Generate authentication response
    private AuthResponse createAuthResponse(User user) {

        String token = jwtService.generateToken(user);

        return new AuthResponse(
                user.getId(),
                user.getFullName(),
                user.getEmail(),
                user.getRole(),
                token,
                "Bearer"
        );
    }
}
