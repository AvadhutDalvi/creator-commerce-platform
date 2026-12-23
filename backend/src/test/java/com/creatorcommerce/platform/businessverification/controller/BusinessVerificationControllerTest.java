package com.creatorcommerce.platform.businessverification.controller;

import com.creatorcommerce.platform.businessverification.dto.BusinessVerificationApplicationResponse;
import com.creatorcommerce.platform.businessverification.dto.BusinessVerificationCurrentResponse;
import com.creatorcommerce.platform.businessverification.dto.BusinessVerificationRequirementsResponse;
import com.creatorcommerce.platform.businessverification.enums.VerificationRequirementsSource;
import com.creatorcommerce.platform.businessverification.dto.ChecklistItemSummaryResponse;
import com.creatorcommerce.platform.businessverification.dto.ChecklistVersionSummaryResponse;
import com.creatorcommerce.platform.businessverification.enums.ChecklistVersionStatus;
import com.creatorcommerce.platform.businessverification.enums.VerificationAccountType;
import com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus;
import com.creatorcommerce.platform.businessverification.exception.ActiveChecklistNotConfiguredException;
import com.creatorcommerce.platform.businessverification.service.BusinessVerificationSubmissionService;
import com.creatorcommerce.platform.businessverification.service.BusinessVerificationDraftService;
import com.creatorcommerce.platform.businessverification.service.BusinessVerificationHistoryService;
import com.creatorcommerce.platform.businessverification.service.BusinessVerificationQueryService;
import com.creatorcommerce.platform.businessverification.service.BusinessVerificationRequirementsService;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.common.response.ApiResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BusinessVerificationControllerTest {

    private BusinessVerificationDraftService draftService;
    private BusinessVerificationQueryService queryService;
    private BusinessVerificationHistoryService historyService;
    private BusinessVerificationRequirementsService requirementsService;
    private BusinessVerificationController controller;

    @BeforeEach
    void setUp() {
        draftService = mock(BusinessVerificationDraftService.class);
        queryService = mock(BusinessVerificationQueryService.class);
        historyService = mock(BusinessVerificationHistoryService.class);
        requirementsService = mock(BusinessVerificationRequirementsService.class);
        controller = new BusinessVerificationController(draftService, queryService, historyService, requirementsService,
                mock(BusinessVerificationSubmissionService.class));
    }

    @Test
    void requirementsUseTheStandardSuccessEnvelope() {
        var expected = new BusinessVerificationRequirementsResponse(VerificationRequirementsSource.ACTIVE_CHECKLIST,
                null, UUID.randomUUID(), 1, "Requirements", null, List.of());
        when(requirementsService.getRequirements()).thenReturn(expected);
        var response = controller.getRequirements();
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertTrue(response.getBody().success());
        assertEquals(expected, response.getBody().data());
        assertNotNull(response.getBody().timestamp());
    }

    @Test
    void createDraftReturnsCreatedResponseWithServiceDto() {
        BusinessVerificationApplicationResponse expected = sampleDraftResponse();
        when(draftService.createDraft()).thenReturn(expected);

        ResponseEntity<ApiResponse<BusinessVerificationApplicationResponse>> response = controller.createDraft();

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertNotNull(response.getBody());
        assertTrue(response.getBody().success());
        assertEquals("Business verification draft created successfully", response.getBody().message());
        assertEquals(expected, response.getBody().data());
        assertNotNull(response.getBody().timestamp());
        verify(draftService, times(1)).createDraft();
    }

    @Test
    void getCurrentStatusReturnsOkWithServiceDto() {
        BusinessVerificationCurrentResponse expected = new BusinessVerificationCurrentResponse(
                false, true, false, VerificationApplicationStatus.DRAFT, sampleDraftResponse(), true);
        when(queryService.getCurrentApplication()).thenReturn(expected);

        ResponseEntity<ApiResponse<BusinessVerificationCurrentResponse>> response = controller.getCurrentStatus();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertTrue(response.getBody().success());
        assertEquals("Business verification status fetched successfully", response.getBody().message());
        assertEquals(expected, response.getBody().data());
        verify(queryService, times(1)).getCurrentApplication();
    }

    @Test
    void getApplicationHistoryReturnsOkWithHistoryList() {
        List<BusinessVerificationApplicationResponse> expected = List.of(sampleDraftResponse());
        when(historyService.getApplicationHistory()).thenReturn(expected);

        ResponseEntity<ApiResponse<List<BusinessVerificationApplicationResponse>>> response =
                controller.getApplicationHistory();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertTrue(response.getBody().success());
        assertEquals("Business verification history fetched successfully", response.getBody().message());
        assertEquals(expected, response.getBody().data());
        verify(historyService, times(1)).getApplicationHistory();
    }

    @Test
    void propagatesDomainExceptionsWithoutSwallowing() {
        doThrow(new ResourceConflictException("An active business verification application already exists"))
                .when(draftService).createDraft();
        assertThrows(ResourceConflictException.class, () -> controller.createDraft());

        doThrow(new ActiveChecklistNotConfiguredException("No active checklist"))
                .when(draftService).createDraft();
        assertThrows(ActiveChecklistNotConfiguredException.class, () -> controller.createDraft());

        when(queryService.getCurrentApplication())
                .thenThrow(new AccessDeniedException("User account is inactive"));
        assertThrows(AccessDeniedException.class, () -> controller.getCurrentStatus());
    }

    @Test
    void allEndpointsRequireBusinessOwnerRole() {
        for (var method : BusinessVerificationController.class.getDeclaredMethods()) {
            if (!java.lang.reflect.Modifier.isPublic(method.getModifiers())) {
                continue;
            }
            PreAuthorize preAuthorize = method.getAnnotation(PreAuthorize.class);
            assertNotNull(preAuthorize, method.getName() + " must declare @PreAuthorize");
            assertEquals("hasRole('BUSINESS_OWNER')", preAuthorize.value());
        }
    }

    private static BusinessVerificationApplicationResponse sampleDraftResponse() {
        ChecklistVersionSummaryResponse checklist = new ChecklistVersionSummaryResponse(
                UUID.randomUUID(),
                1,
                ChecklistVersionStatus.ACTIVE,
                "Standard Business Checklist",
                "MVP checklist",
                OffsetDateTime.now(),
                List.of(new ChecklistItemSummaryResponse(
                        UUID.randomUUID(),
                        "BUSINESS_REGISTRATION",
                        "Business Registration PDF",
                        null,
                        true,
                        1
                ))
        );
        return new BusinessVerificationApplicationResponse(
                UUID.randomUUID(),
                UUID.randomUUID(),
                VerificationAccountType.BUSINESS,
                VerificationApplicationStatus.DRAFT,
                null,
                checklist,
                0L,
                List.of(),
                null,
                null,
                OffsetDateTime.now(),
                OffsetDateTime.now()
        );
    }
}
