package com.creatorcommerce.platform.social.controller;

import com.creatorcommerce.platform.social.service.SocialAccountDisconnectService;
import com.creatorcommerce.platform.social.dto.SocialAccountResponse;
import com.creatorcommerce.platform.social.enums.SocialConnectionStatus;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import com.creatorcommerce.platform.social.service.SocialAccountQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;

import java.util.UUID;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SocialAccountControllerTest {

    @Test
    void returnsTokenFreeSuccessResponseForDisconnect() {
        SocialAccountDisconnectService service = mock(SocialAccountDisconnectService.class);
        SocialAccountController controller = new SocialAccountController(
                service, mock(SocialAccountQueryService.class));
        UUID profileId = UUID.randomUUID();

        var response = controller.disconnect(profileId);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertTrue(response.getBody().success());
        assertNull(response.getBody().data());
        assertEquals("Social account disconnected successfully", response.getBody().message());
        verify(service).disconnect(profileId);
    }

    @Test
    void returnsSafeRetryableConflictWhenLockCannotBeAcquired() {
        SocialAccountDisconnectService service = mock(SocialAccountDisconnectService.class);
        doThrow(new PessimisticLockingFailureException("lock"))
                .when(service).disconnect(any());
        SocialAccountController controller = new SocialAccountController(
                service, mock(SocialAccountQueryService.class));

        var response = controller.disconnect(UUID.randomUUID());

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertFalse(response.getBody().success());
        assertTrue(response.getBody().message().contains("Retry"));
        assertNull(response.getBody().data());
    }

    @Test
    void listsOnlySafeAccountMetadata() {
        SocialAccountQueryService queryService = mock(SocialAccountQueryService.class);
        SocialAccountResponse account = new SocialAccountResponse(
                UUID.randomUUID(), SocialPlatform.YOUTUBE, "creator-channel",
                "https://www.youtube.com/@creator-channel", 42L, false,
                SocialConnectionStatus.DISCONNECTED);
        when(queryService.getMyAccounts()).thenReturn(List.of(account));
        SocialAccountController controller = new SocialAccountController(
                mock(SocialAccountDisconnectService.class), queryService);

        var response = controller.getMyAccounts();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertTrue(response.getBody().success());
        assertEquals(List.of(account), response.getBody().data());
        verify(queryService).getMyAccounts();
    }

    @Test
    void endpointRequiresCreatorRole() throws Exception {
        PreAuthorize preAuthorize = SocialAccountController.class
                .getMethod("disconnect", UUID.class)
                .getAnnotation(PreAuthorize.class);

        assertNotNull(preAuthorize);
        assertEquals("hasRole('CREATOR')", preAuthorize.value());

        PreAuthorize listAuthorization = SocialAccountController.class
                .getMethod("getMyAccounts")
                .getAnnotation(PreAuthorize.class);
        assertNotNull(listAuthorization);
        assertEquals("hasRole('CREATOR')", listAuthorization.value());
    }
}
