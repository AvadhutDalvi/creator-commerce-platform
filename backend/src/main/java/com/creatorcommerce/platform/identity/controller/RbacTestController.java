
package com.creatorcommerce.platform.identity.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/test/rbac")
public class RbacTestController {

    @GetMapping("/creator")
    @PreAuthorize("hasRole('CREATOR')")
    public ResponseEntity<String> creatorEndpoint() {
        return ResponseEntity.ok(
                "Welcome Creator! You have access."
        );
    }

    @GetMapping("/business")
    @PreAuthorize("hasRole('BUSINESS_OWNER')")
    public ResponseEntity<String> businessEndpoint() {
        return ResponseEntity.ok(
                "Welcome Business Owner! You have access."
        );
    }

    @GetMapping("/admin")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<String> adminEndpoint() {
        return ResponseEntity.ok(
                "Welcome Admin! You have access."
        );
    }
}
