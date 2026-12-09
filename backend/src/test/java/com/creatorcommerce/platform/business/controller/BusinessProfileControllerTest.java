
package com.creatorcommerce.platform.business.controller;

import com.creatorcommerce.platform.business.dto.BusinessProfileRequest;
import com.creatorcommerce.platform.business.dto.BusinessProfileResponse;
import com.creatorcommerce.platform.business.service.BusinessProfileService;

import com.creatorcommerce.platform.common.response.ApiResponse;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BusinessProfileControllerTest {

    private BusinessProfileService businessProfileService;
    private BusinessProfileController controller;

    @BeforeEach
    void setUp() {
        businessProfileService = mock(BusinessProfileService.class);
        controller = new BusinessProfileController(businessProfileService);
    }

    @Test
    void shouldCreateOrUpdateBusinessProfile() {

        BusinessProfileRequest request = new BusinessProfileRequest(
                "Tech Solutions",
                "Software development company",
                "https://example.com",
                "https://example.com/logo.png",
                "Technology",
                "Pune"
        );

        BusinessProfileResponse expectedResponse = new BusinessProfileResponse(
                UUID.randomUUID(),
                "Tech Solutions",
                "Software development company",
                "https://example.com",
                "https://example.com/logo.png",
                "Technology",
                "Pune",
                OffsetDateTime.now(),
                OffsetDateTime.now()
        );

        when(businessProfileService.createOrUpdateProfile(request))
                .thenReturn(expectedResponse);

        ResponseEntity<ApiResponse<BusinessProfileResponse>> response =
                controller.createOrUpdateProfile(request);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());

        assertTrue(response.getBody().success());
        assertEquals(
                "Business profile saved successfully",
                response.getBody().message()
        );
        assertEquals(expectedResponse, response.getBody().data());
        assertNotNull(response.getBody().timestamp());

        verify(businessProfileService, times(1))
                .createOrUpdateProfile(request);
    }

    @Test
    void shouldFetchAuthenticatedOwnersBusinessProfile() {

        BusinessProfileResponse expectedResponse = new BusinessProfileResponse(
                UUID.randomUUID(),
                "Tech Solutions",
                "Software development company",
                "https://example.com",
                "https://example.com/logo.png",
                "Technology",
                "Pune",
                OffsetDateTime.now(),
                OffsetDateTime.now()
        );

        when(businessProfileService.getMyProfile())
                .thenReturn(expectedResponse);

        ResponseEntity<ApiResponse<BusinessProfileResponse>> response =
                controller.getMyProfile();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());

        assertTrue(response.getBody().success());
        assertEquals(
                "Business profile fetched successfully",
                response.getBody().message()
        );
        assertEquals(expectedResponse, response.getBody().data());
        assertNotNull(response.getBody().timestamp());

        verify(businessProfileService, times(1)).getMyProfile();
    }

    @Test
    void shouldRestrictCreateOrUpdateToBusinessOwner() throws Exception {

        PreAuthorize annotation =
                BusinessProfileController.class
                        .getMethod(
                                "createOrUpdateProfile",
                                BusinessProfileRequest.class
                        )
                        .getAnnotation(PreAuthorize.class);

        assertNotNull(annotation);
        assertEquals("hasRole('BUSINESS_OWNER')", annotation.value());
    }

    @Test
    void shouldRestrictGetProfileToBusinessOwner() throws Exception {

        PreAuthorize annotation =
                BusinessProfileController.class
                        .getMethod("getMyProfile")
                        .getAnnotation(PreAuthorize.class);

        assertNotNull(annotation);
        assertEquals("hasRole('BUSINESS_OWNER')", annotation.value());
    }
}
