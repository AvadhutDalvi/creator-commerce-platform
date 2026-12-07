package com.creatorcommerce.platform.social.controller;

import com.creatorcommerce.platform.common.response.ApiResponse;
import com.creatorcommerce.platform.social.dto.SocialAccountResponse;
import com.creatorcommerce.platform.social.service.SocialAccountDisconnectService;
import com.creatorcommerce.platform.social.service.SocialAccountQueryService;
import jakarta.persistence.QueryTimeoutException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;
import java.util.List;

@RestController
@RequestMapping("/api/social/accounts")
public class SocialAccountController {

    private final SocialAccountDisconnectService disconnectService;
    private final SocialAccountQueryService queryService;

    public SocialAccountController(
            SocialAccountDisconnectService disconnectService,
            SocialAccountQueryService queryService) {
        this.disconnectService = disconnectService;
        this.queryService = queryService;
    }

    @GetMapping
    @PreAuthorize("hasRole('CREATOR')")
    public ResponseEntity<ApiResponse<List<SocialAccountResponse>>> getMyAccounts() {
        return ResponseEntity.ok(ApiResponse.success(
                "Social accounts fetched successfully", queryService.getMyAccounts()));
    }

    @DeleteMapping("/{profileId}")
    @PreAuthorize("hasRole('CREATOR')")
    public ResponseEntity<ApiResponse<Void>> disconnect(@PathVariable UUID profileId) {
        try {
            disconnectService.disconnect(profileId);
            return ResponseEntity.ok(ApiResponse.success(
                    "Social account disconnected successfully", null));
        } catch (PessimisticLockingFailureException | QueryTimeoutException
                 | TransactionTimedOutException exception) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(ApiResponse.error(
                            "The social account is busy. Retry the disconnect shortly."));
        }
    }
}
