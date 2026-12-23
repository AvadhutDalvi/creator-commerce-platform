package com.creatorcommerce.platform.businessverification.controller;

import com.creatorcommerce.platform.businessverification.dto.AdminVerificationReview.Detail;
import com.creatorcommerce.platform.businessverification.dto.AdminVerificationReview.Page;
import com.creatorcommerce.platform.businessverification.service.AdminVerificationEvidenceService;
import com.creatorcommerce.platform.businessverification.service.AdminVerificationReviewService;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageException;
import com.creatorcommerce.platform.common.response.ApiResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/admin/business-verification/applications")
@PreAuthorize("hasRole('ADMIN')")
public class AdminBusinessVerificationController {
    private final AdminVerificationReviewService reviews;
    private final AdminVerificationEvidenceService evidence;

    public AdminBusinessVerificationController(AdminVerificationReviewService reviews,
                                                AdminVerificationEvidenceService evidence) {
        this.reviews = reviews;
        this.evidence = evidence;
    }

    @GetMapping
    public ApiResponse<Page> queue(@RequestParam(defaultValue = "0") int page,
                                   @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success("Pending verification submissions", reviews.queue(page, size));
    }

    @GetMapping("/{applicationId}")
    public ApiResponse<Detail> detail(@PathVariable UUID applicationId) {
        return ApiResponse.success("Pending verification details", reviews.detail(applicationId));
    }

    @GetMapping("/{applicationId}/submissions/{submissionId}/documents/{documentId}/download")
    public ResponseEntity<byte[]> download(@PathVariable UUID applicationId, @PathVariable UUID submissionId,
                                           @PathVariable UUID documentId) {
        byte[] bytes = evidence.retrieve(applicationId, submissionId, documentId);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"verification-" + documentId + ".pdf\"")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store, max-age=0")
                .header("X-Content-Type-Options", "nosniff")
                .contentLength(bytes.length).body(bytes);
    }

    @ExceptionHandler(DocumentStorageException.class)
    public ResponseEntity<ApiResponse<Void>> unavailable() {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(ApiResponse.error("Original submitted evidence is unavailable"));
    }
}
