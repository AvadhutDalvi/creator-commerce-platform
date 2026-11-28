
package com.creatorcommerce.platform.creator.controller;

import com.creatorcommerce.platform.common.response.ApiResponse;
import com.creatorcommerce.platform.creator.dto.CreatorProfileRequest;
import com.creatorcommerce.platform.creator.dto.CreatorProfileResponse;
import com.creatorcommerce.platform.creator.service.CreatorProfileService;
import org.springframework.web.bind.annotation.PathVariable;
import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/creators")
public class CreatorProfileController {

    private final CreatorProfileService creatorProfileService;

    public CreatorProfileController(
            CreatorProfileService creatorProfileService
    ) {
        this.creatorProfileService = creatorProfileService;
    }

    @PutMapping("/me")
    @PreAuthorize("hasRole('CREATOR')")
    public ResponseEntity<ApiResponse<CreatorProfileResponse>> createOrUpdateProfile(
            @Valid @RequestBody CreatorProfileRequest request
    ) {

        CreatorProfileResponse profile =
                creatorProfileService.createOrUpdateProfile(request);

        return ResponseEntity.ok(
                ApiResponse.success(
                        "Creator profile saved successfully",
                        profile
                )
        );
    }

    @GetMapping("/me")
    @PreAuthorize("hasRole('CREATOR')")
    public ResponseEntity<ApiResponse<CreatorProfileResponse>> getMyProfile() {

        CreatorProfileResponse profile =
                creatorProfileService.getMyProfile();

        return ResponseEntity.ok(
                ApiResponse.success(
                        "Creator profile fetched successfully",
                        profile
                )
        );
    }

    @GetMapping("/{username}")
    public ResponseEntity<ApiResponse<CreatorProfileResponse>> getPublicProfile(
            @PathVariable String username) {

        CreatorProfileResponse profile =
                creatorProfileService.getPublicProfile(username);

        return ResponseEntity.ok(
                ApiResponse.success(
                        "Creator profile fetched successfully",
                        profile
                )
        );
    }
}
