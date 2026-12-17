package com.creatorcommerce.platform.businessverification.controller;

import com.creatorcommerce.platform.businessverification.dto.DocumentUploadResult;
import com.creatorcommerce.platform.businessverification.dto.VerificationDocumentResponse;
import com.creatorcommerce.platform.businessverification.service.BusinessVerificationDocumentQueryService;
import com.creatorcommerce.platform.businessverification.service.BusinessVerificationDocumentService;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageException;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageService;
import com.creatorcommerce.platform.businessverification.validation.VerificationDocumentValidator;
import com.creatorcommerce.platform.common.response.ApiResponse;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/business/verification/applications/{applicationId}")
@PreAuthorize("hasRole('BUSINESS_OWNER')")
@ConditionalOnProperty(name = "business-verification.documents.enabled", havingValue = "true")
public class BusinessVerificationDocumentController {
    private final BusinessVerificationDocumentService uploads;
    private final BusinessVerificationDocumentQueryService queries;
    private final DocumentStorageService storage;

    public BusinessVerificationDocumentController(BusinessVerificationDocumentService uploads,
            BusinessVerificationDocumentQueryService queries, DocumentStorageService storage) {
        this.uploads = uploads;
        this.queries = queries;
        this.storage = storage;
    }

    @PostMapping(value = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<DocumentUploadResult>> upload(
            @PathVariable UUID applicationId, @RequestParam String documentType,
            @RequestHeader("Idempotency-Key") UUID key,
            @RequestParam(required = false) UUID expectedDocumentId,
            @RequestPart("file") MultipartFile file) throws IOException {
        // Mock and non-servlet multipart resolvers may bypass the container limit.
        if (file.getSize() > VerificationDocumentValidator.MAX_BYTES) {
            throw new MaxUploadSizeExceededException(VerificationDocumentValidator.MAX_BYTES);
        }
        if (!MediaType.APPLICATION_PDF_VALUE.equalsIgnoreCase(file.getContentType())) {
            return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                    .body(ApiResponse.error("An application/pdf file is required"));
        }
        var result = uploads.upload(applicationId, documentType, key, expectedDocumentId,
                file.getOriginalFilename(), file.getContentType(), file.getInputStream());
        HttpStatus status = switch (result.status()) {
            case COMPLETED -> HttpStatus.OK;
            case FAILED -> HttpStatus.BAD_GATEWAY;
            case CLEANED_UP, CLEANUP_PENDING -> HttpStatus.CONFLICT;
            case RESERVED, UPLOADING, RECONCILIATION_REQUIRED -> HttpStatus.ACCEPTED;
        };
        return ResponseEntity.status(status).body(new ApiResponse<>(status.is2xxSuccessful(),
                status.is2xxSuccessful() ? "Upload operation recorded" : "Upload could not be completed",
                result, Instant.now()));
    }

    @GetMapping("/documents")
    public ApiResponse<List<VerificationDocumentResponse>> list(@PathVariable UUID applicationId) {
        return ApiResponse.success("Verification documents", queries.list(applicationId));
    }

    @GetMapping("/upload-operations/{operationId}")
    public ApiResponse<DocumentUploadResult> status(@PathVariable UUID applicationId, @PathVariable UUID operationId) {
        return ApiResponse.success("Upload operation", queries.status(applicationId, operationId));
    }

    @GetMapping("/documents/{documentId}/download")
    public void download(@PathVariable UUID applicationId, @PathVariable UUID documentId,
                         HttpServletResponse response) throws IOException {
        var original = queries.original(applicationId, documentId);
        // B3 verifies the entire bounded original before any successful response headers are sent.
        try (var stream = storage.openOriginal(original.metadata(), original.sha256())) {
            response.setContentType(MediaType.APPLICATION_PDF_VALUE);
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"verification-" + documentId + ".pdf\"");
            response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store, max-age=0");
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setContentLengthLong(original.metadata().sizeBytes());
            try {
                stream.transferTo(response.getOutputStream());
            } catch (AsyncRequestNotUsableException disconnected) {
                // The servlet response is no longer writable. Close the original without a second response.
                return;
            }
        }
    }

    @ExceptionHandler(DocumentStorageException.class)
    public ResponseEntity<ApiResponse<Void>> unavailable() {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(ApiResponse.error("Document retrieval unavailable"));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponse<Void>> invalid() {
        return ResponseEntity.badRequest().body(ApiResponse.error("Invalid document request or PDF"));
    }
}
