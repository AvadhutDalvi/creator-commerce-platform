package com.creatorcommerce.platform.businessverification.controller;

import com.creatorcommerce.platform.businessverification.dto.AdminVerificationDecisionRequest;
import com.creatorcommerce.platform.businessverification.dto.AdminVerificationDecisionResponse;
import com.creatorcommerce.platform.businessverification.service.AdminVerificationDecisionService;
import com.creatorcommerce.platform.common.response.ApiResponse;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/admin/business-verification/applications")
@PreAuthorize("hasRole('ADMIN')")
public class AdminVerificationDecisionController {
    private final AdminVerificationDecisionService decisions;

    public AdminVerificationDecisionController(AdminVerificationDecisionService decisions) {
        this.decisions = decisions;
    }

    @PostMapping("/{applicationId}/submissions/{submissionId}/decisions")
    public ResponseEntity<ApiResponse<AdminVerificationDecisionResponse>> decide(
            @PathVariable UUID applicationId, @PathVariable UUID submissionId,
            @RequestBody AdminVerificationDecisionRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Verification decision recorded",
                decisions.decide(applicationId, submissionId, request)));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> invalidRequest() {
        return ResponseEntity.badRequest().body(ApiResponse.error("Invalid decision request"));
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, jakarta.persistence.PersistenceException.class})
    public ResponseEntity<ApiResponse<Void>> persistenceFailure() {
        return ResponseEntity.internalServerError().body(ApiResponse.error("Verification decision could not be recorded"));
    }
}
