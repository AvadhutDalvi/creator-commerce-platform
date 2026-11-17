
package com.creatorcommerce.platform.identity.controller;

import com.creatorcommerce.platform.common.response.ApiResponse;
import com.creatorcommerce.platform.identity.dto.CurrentUserResponse;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.repository.UserRepository;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/auth")
public class UserController {

    private final UserRepository userRepository;

    public UserController(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @GetMapping("/me")
    public ResponseEntity<ApiResponse<CurrentUserResponse>> getCurrentUser(
            Authentication authentication) {

        // Get authenticated user's UUID from SecurityContext
        String userId = authentication.getName();

        User user = userRepository.findById(UUID.fromString(userId))
                .orElseThrow(() ->
                        new IllegalStateException("Authenticated user not found"));

        CurrentUserResponse response = new CurrentUserResponse(
                user.getId(),
                user.getFullName(),
                user.getEmail(),
                user.getRole()
        );

        return ResponseEntity.ok(
                ApiResponse.success(
                        "User details retrieved successfully",
                        response
                )
        );
    }
}
