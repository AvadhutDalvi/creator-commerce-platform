
package com.creatorcommerce.platform.business.controller;

import com.creatorcommerce.platform.business.dto.BusinessProfileRequest;
import com.creatorcommerce.platform.business.dto.BusinessProfileResponse;
import com.creatorcommerce.platform.business.service.BusinessProfileService;
import com.creatorcommerce.platform.common.response.ApiResponse;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/businesses")
public class BusinessProfileController {

    private final BusinessProfileService businessProfileService;

    public BusinessProfileController(
            BusinessProfileService businessProfileService
    ) {
        this.businessProfileService = businessProfileService;
    }

    @PutMapping("/me")
    @PreAuthorize("hasRole('BUSINESS_OWNER')")
    public ResponseEntity<ApiResponse<BusinessProfileResponse>>
    createOrUpdateProfile(
            @Valid @RequestBody BusinessProfileRequest request
    ) {

        BusinessProfileResponse profile =
                businessProfileService.createOrUpdateProfile(request);

        return ResponseEntity.ok(
                ApiResponse.success(
                        "Business profile saved successfully",
                        profile
                )
        );
    }

    @GetMapping("/me")
    @PreAuthorize("hasRole('BUSINESS_OWNER')")
    public ResponseEntity<ApiResponse<BusinessProfileResponse>>
    getMyProfile() {

        BusinessProfileResponse profile =
                businessProfileService.getMyProfile();

        return ResponseEntity.ok(
                ApiResponse.success(
                        "Business profile fetched successfully",
                        profile
                )
        );
    }
}
