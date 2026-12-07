
package com.creatorcommerce.platform.social.controller;

import com.creatorcommerce.platform.common.response.ApiResponse;
import com.creatorcommerce.platform.social.dto.OAuthStartResponse;
import com.creatorcommerce.platform.social.entity.CreatorPlatformProfile;
import com.creatorcommerce.platform.social.dto.SocialOAuthStartRequest;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import com.creatorcommerce.platform.social.service.SocialOAuthCallbackService;
import com.creatorcommerce.platform.social.service.SocialOAuthActionRequiredException;
import com.creatorcommerce.platform.social.service.SocialOAuthService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import com.creatorcommerce.platform.social.dto.SocialOAuthCallbackResponse;


@RestController
@RequestMapping("/api/social/oauth")
public class SocialOAuthController {

    private final SocialOAuthService socialOAuthService;
    private final SocialOAuthCallbackService callbackService;

    public SocialOAuthController(
            SocialOAuthService socialOAuthService,
            SocialOAuthCallbackService callbackService
    ) {
        this.socialOAuthService = socialOAuthService;
        this.callbackService = callbackService;
    }

    @PostMapping("/{platform}/start")
    @PreAuthorize("hasRole('CREATOR')")
    public ResponseEntity<ApiResponse<OAuthStartResponse>> startOAuth(
            @PathVariable SocialPlatform platform,
            @Valid @RequestBody SocialOAuthStartRequest request
    ) {
        OAuthStartResponse response =
                socialOAuthService.createAuthorizationRequest(
                        platform,
                        request.categoryId()
                );

        return ResponseEntity.ok(
                ApiResponse.success(
                        "Social OAuth request created successfully",
                        response
                )
        );
    }

    @GetMapping("/{platform}/callback")
    public ResponseEntity<ApiResponse<SocialOAuthCallbackResponse>> handleCallback(
            @PathVariable SocialPlatform platform,
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String error
    ) {
        CreatorPlatformProfile profile;
        try {
            profile = callbackService.handleCallback(
                    platform,
                    code,
                    state,
                    error
            );
        } catch (SocialOAuthActionRequiredException exception) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(ApiResponse.<SocialOAuthCallbackResponse>error(
                            exception.getMessage()
                    ));
        }

        SocialOAuthCallbackResponse response =
                SocialOAuthCallbackResponse.from(profile);

        return ResponseEntity.ok(
                ApiResponse.success(
                        "Social account connected successfully",
                        response
                )
        );
    }
}
