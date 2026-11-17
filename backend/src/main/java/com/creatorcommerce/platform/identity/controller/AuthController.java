
package com.creatorcommerce.platform.identity.controller;

import com.creatorcommerce.platform.common.response.ApiResponse;
import com.creatorcommerce.platform.identity.dto.AuthResponse;
import com.creatorcommerce.platform.identity.dto.BusinessAccountRegistrationRequest;
import com.creatorcommerce.platform.identity.dto.CreatorRegistrationRequest;
import com.creatorcommerce.platform.identity.dto.LoginRequest;
import com.creatorcommerce.platform.identity.service.AuthService;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    // Creator registration
    @PostMapping("/register/creator")
    public ResponseEntity<ApiResponse<AuthResponse>> registerCreator(
            @Valid @RequestBody CreatorRegistrationRequest request) {

        AuthResponse authResponse = authService.registerCreator(request);

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(ApiResponse.success(
                        "Creator registered successfully",
                        authResponse
                ));
    }

    // Business registration
    @PostMapping("/register/business")
    public ResponseEntity<ApiResponse<AuthResponse>> registerBusiness(
            @Valid @RequestBody BusinessAccountRegistrationRequest request) {

        AuthResponse authResponse = authService.registerBusiness(request);

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(ApiResponse.success(
                        "Business registered successfully",
                        authResponse
                ));
    }

    // User login
    @PostMapping("/login")
    public ResponseEntity<ApiResponse<AuthResponse>> login(
            @Valid @RequestBody LoginRequest request) {

        AuthResponse authResponse = authService.login(request);

        return ResponseEntity
                .ok(ApiResponse.success(
                        "Login successful",
                        authResponse
                ));
    }
}
