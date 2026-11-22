
package com.creatorcommerce.platform.creator.service;

import com.creatorcommerce.platform.category.entity.Category;
import com.creatorcommerce.platform.category.repository.CategoryRepository;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import com.creatorcommerce.platform.creator.dto.CreatorProfileRequest;
import com.creatorcommerce.platform.creator.dto.CreatorProfileResponse;
import com.creatorcommerce.platform.creator.entity.CreatorProfile;
import com.creatorcommerce.platform.creator.entity.CreatorProfileCategory;
import com.creatorcommerce.platform.creator.repository.CreatorProfileCategoryRepository;
import com.creatorcommerce.platform.creator.repository.CreatorProfileRepository;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.entity.UserRole;
import com.creatorcommerce.platform.identity.repository.UserRepository;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class CreatorProfileService {

    private final UserRepository userRepository;
    private final CreatorProfileRepository creatorProfileRepository;
    private final CreatorProfileCategoryRepository creatorProfileCategoryRepository;
    private final CategoryRepository categoryRepository;

    public CreatorProfileService(
            UserRepository userRepository,
            CreatorProfileRepository creatorProfileRepository,
            CreatorProfileCategoryRepository creatorProfileCategoryRepository,
            CategoryRepository categoryRepository
    ) {
        this.userRepository = userRepository;
        this.creatorProfileRepository = creatorProfileRepository;
        this.creatorProfileCategoryRepository = creatorProfileCategoryRepository;
        this.categoryRepository = categoryRepository;
    }

    @Transactional
    public CreatorProfileResponse createOrUpdateProfile(
            CreatorProfileRequest request
    ) {
        String username = request.username().trim();

        // 1. Get authenticated user
        Authentication authentication =
                SecurityContextHolder.getContext().getAuthentication();

        UUID userId = UUID.fromString(authentication.getName());

        // 2. Retrieve user from database
        User user = userRepository.findById(userId)
                .orElseThrow(() ->
                        new IllegalArgumentException("User not found")
                );

        // 3. Verify creator role
        if (user.getRole() != UserRole.CREATOR) {
            throw new IllegalStateException(
                    "Only creators can create creator profiles"
            );
        }

        // 4. Find existing profile or create a new one
        CreatorProfile profile = creatorProfileRepository
                .findByUserId(userId)
                .orElse(null);

       // 5. Check username uniqueness
        var existingProfile = creatorProfileRepository
                .findByUsernameIgnoreCase(username);

        if (existingProfile.isPresent()) {

            if (profile == null ||
                    !existingProfile.get().getId().equals(profile.getId())) {

                throw new ResourceConflictException(
                        "Creator username is already taken"
                );
            }
        }

        if (profile == null) {
            profile = new CreatorProfile(
                    user,
                    username,
                    request.bio(),
                    request.profileImageUrl(),
                    request.location(),
                    null
            );
        } else {
            profile.setUsername(username);
            profile.setBio(request.bio());
            profile.setProfileImageUrl(request.profileImageUrl());
            profile.setLocation(request.location());
        }

        // 6. Save creator profile
        profile = creatorProfileRepository.save(profile);

        // 7. Validate selected categories
        Set<UUID> categoryIds = request.categoryIds() == null
                ? Set.of()
                : request.categoryIds();

        List<Category> categories = categoryIds.isEmpty()
                ? List.of()
                : categoryRepository.findAllByIdInAndActiveTrue(categoryIds);

        if (categories.size() != categoryIds.size()) {
            throw new IllegalArgumentException(
                    "One or more selected categories are invalid or inactive"
            );
        }

        // 8. Replace existing category associations
        creatorProfileCategoryRepository
                .deleteAllByCreatorProfileId(profile.getId());

        CreatorProfile savedProfile = profile;

        List<CreatorProfileCategory> associations = categories.stream()
                .map(category ->
                        new CreatorProfileCategory(savedProfile, category)
                )
                .toList();

        creatorProfileCategoryRepository.saveAll(associations);

        // 9. Return updated profile
        return mapToResponse(profile, associations);
    }

    @Transactional(readOnly = true)
    public CreatorProfileResponse getMyProfile() {

        UUID userId = getAuthenticatedUserId();

        CreatorProfile profile = creatorProfileRepository
                .findByUserId(userId)
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Creator profile not found"
                        )
                );

        List<CreatorProfileCategory> associations =
                creatorProfileCategoryRepository
                        .findAllByCreatorProfileId(profile.getId());

        return mapToResponse(profile, associations);
    }

    @Transactional(readOnly = true)
    public CreatorProfileResponse getPublicProfile(String username)  {

        CreatorProfile profile = creatorProfileRepository
                .findByUsernameIgnoreCase(username.trim())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Creator profile not found"
                ));

        List<CreatorProfileCategory> associations =
                creatorProfileCategoryRepository
                        .findAllByCreatorProfileId(profile.getId());

        return mapToResponse(profile, associations);
    }

    private UUID getAuthenticatedUserId() {

        Authentication authentication =
                SecurityContextHolder.getContext().getAuthentication();

        if (authentication == null ||
                !authentication.isAuthenticated() ||
                authentication.getName() == null) {
            throw new IllegalStateException(
                    "User is not authenticated"
            );
        }

        return UUID.fromString(authentication.getName());
    }

    private CreatorProfileResponse mapToResponse(
            CreatorProfile profile,
            List<CreatorProfileCategory> associations
    ) {

        List<CreatorProfileResponse.CategoryInfo> categories =
                associations.stream()
                        .map(association ->
                                new CreatorProfileResponse.CategoryInfo(
                                        association.getCategory().getId(),
                                        association.getCategory().getName(),
                                        association.getCategory().getSlug()
                                )
                        )
                        .toList();

        return new CreatorProfileResponse(
                profile.getId(),
                profile.getUsername(),
                profile.getBio(),
                profile.getProfileImageUrl(),
                profile.getLocation(),
                categories
        );
    }
}
