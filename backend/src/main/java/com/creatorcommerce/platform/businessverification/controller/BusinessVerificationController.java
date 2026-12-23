package com.creatorcommerce.platform.businessverification.controller;

import com.creatorcommerce.platform.businessverification.dto.BusinessVerificationApplicationResponse;
import com.creatorcommerce.platform.businessverification.dto.BusinessVerificationCurrentResponse;
import com.creatorcommerce.platform.businessverification.dto.BusinessVerificationRequirementsResponse;
import com.creatorcommerce.platform.businessverification.dto.BusinessVerificationSubmissionResponse;
import com.creatorcommerce.platform.businessverification.service.BusinessVerificationDraftService;
import com.creatorcommerce.platform.businessverification.service.BusinessVerificationHistoryService;
import com.creatorcommerce.platform.businessverification.service.BusinessVerificationQueryService;
import com.creatorcommerce.platform.businessverification.service.BusinessVerificationRequirementsService;
import com.creatorcommerce.platform.businessverification.service.BusinessVerificationSubmissionService;
import com.creatorcommerce.platform.common.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/business/verification")
public class BusinessVerificationController {

    private final BusinessVerificationDraftService draftService;
    private final BusinessVerificationQueryService queryService;
    private final BusinessVerificationHistoryService historyService;
    private final BusinessVerificationRequirementsService requirementsService;
    private final BusinessVerificationSubmissionService submissions;

    public BusinessVerificationController(
            BusinessVerificationDraftService draftService,
            BusinessVerificationQueryService queryService,
            BusinessVerificationHistoryService historyService,
            BusinessVerificationRequirementsService requirementsService,
            BusinessVerificationSubmissionService submissions
    ) {
        this.draftService = draftService;
        this.queryService = queryService;
        this.historyService = historyService;
        this.requirementsService = requirementsService;
        this.submissions = submissions;
    }

    @PostMapping("/applications/{applicationId}/submit")
    @PreAuthorize("hasRole('BUSINESS_OWNER')")
    public ResponseEntity<ApiResponse<BusinessVerificationSubmissionResponse>> submit(
            @PathVariable UUID applicationId, HttpServletRequest request) throws IOException {
        if (request.getQueryString() != null || request.getContentLengthLong() > 0
                || request.getInputStream().read() != -1) {
            throw new IllegalArgumentException("Submission accepts no request fields");
        }
        return ResponseEntity.ok(ApiResponse.success("Business verification application submitted successfully",
                submissions.submit(applicationId)));
    }

    @GetMapping("/requirements")
    @PreAuthorize("hasRole('BUSINESS_OWNER')")
    public ResponseEntity<ApiResponse<BusinessVerificationRequirementsResponse>> getRequirements() {
        return ResponseEntity.ok(ApiResponse.success("Business verification requirements fetched successfully",
                requirementsService.getRequirements()));
    }

    @PostMapping("/applications")
    @PreAuthorize("hasRole('BUSINESS_OWNER')")
    public ResponseEntity<ApiResponse<BusinessVerificationApplicationResponse>> createDraft() {
        BusinessVerificationApplicationResponse draft = draftService.createDraft();
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(ApiResponse.success("Business verification draft created successfully", draft));
    }

    @GetMapping("/current")
    @PreAuthorize("hasRole('BUSINESS_OWNER')")
    public ResponseEntity<ApiResponse<BusinessVerificationCurrentResponse>> getCurrentStatus() {
        BusinessVerificationCurrentResponse current = queryService.getCurrentApplication();
        return ResponseEntity.ok(
                ApiResponse.success("Business verification status fetched successfully", current));
    }

    @GetMapping("/applications")
    @PreAuthorize("hasRole('BUSINESS_OWNER')")
    public ResponseEntity<ApiResponse<List<BusinessVerificationApplicationResponse>>> getApplicationHistory() {
        List<BusinessVerificationApplicationResponse> history = historyService.getApplicationHistory();
        return ResponseEntity.ok(
                ApiResponse.success("Business verification history fetched successfully", history));
    }
}
