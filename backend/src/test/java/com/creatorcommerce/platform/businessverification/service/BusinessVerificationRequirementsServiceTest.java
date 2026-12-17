package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.businessverification.entity.ChecklistItem;
import com.creatorcommerce.platform.businessverification.entity.ChecklistVersion;
import com.creatorcommerce.platform.businessverification.entity.VerificationApplication;
import com.creatorcommerce.platform.businessverification.enums.ChecklistVersionStatus;
import com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus;
import com.creatorcommerce.platform.businessverification.exception.ActiveChecklistNotConfiguredException;
import com.creatorcommerce.platform.businessverification.repository.ChecklistItemRepository;
import com.creatorcommerce.platform.businessverification.repository.ChecklistVersionRepository;
import com.creatorcommerce.platform.businessverification.repository.VerificationApplicationRepository;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.creatorcommerce.platform.businessverification.enums.VerificationAccountType.BUSINESS;
import static com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus.*;
import static com.creatorcommerce.platform.businessverification.enums.VerificationRequirementsSource.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BusinessVerificationRequirementsServiceTest {
    private final BusinessVerificationActorResolver actors = mock(BusinessVerificationActorResolver.class);
    private final VerificationApplicationRepository applications = mock(VerificationApplicationRepository.class);
    private final ChecklistVersionRepository versions = mock(ChecklistVersionRepository.class);
    private final ChecklistItemRepository items = mock(ChecklistItemRepository.class);
    private final BusinessVerificationRequirementsService service =
            new BusinessVerificationRequirementsService(actors, applications, versions, items);
    private final UUID profileId = UUID.randomUUID();
    private final UUID versionId = UUID.randomUUID();
    private final ChecklistVersion version = mock(ChecklistVersion.class);

    @BeforeEach
    void setUp() {
        BusinessProfile profile = mock(BusinessProfile.class);
        when(profile.getId()).thenReturn(profileId);
        when(actors.resolveBusinessOwnerForRead())
                .thenReturn(new BusinessVerificationActorResolver.ResolvedBusinessOwner(null, profile));
        when(version.getId()).thenReturn(versionId);
        when(items.findAllByChecklistVersionIdOrderByDisplayOrderAsc(versionId)).thenReturn(List.of(
                new ChecklistItem(version, "LEGACY", "Earlier certificate", null, false, 1)));
    }

    @Test
    void noApplicationUsesActiveCatalogWithoutCreatingAnApplication() {
        when(versions.findByStatus(ChecklistVersionStatus.ACTIVE)).thenReturn(Optional.of(version));
        var result = service.getRequirements();
        assertEquals(ACTIVE_CHECKLIST, result.source());
        assertNull(result.applicationId());
        assertEquals(versionId, result.checklistVersionId());
        verify(applications).findByBusinessProfileIdAndAccountTypeAndStatusIn(
                profileId, BUSINESS, Set.of(DRAFT, PENDING, NEEDS_CHANGES));
        verify(applications).findFirstByBusinessProfileIdAndAccountTypeAndStatusOrderByCreatedAtDescIdDesc(
                profileId, BUSINESS, APPROVED);
        verifyNoMoreInteractions(applications);
    }

    @ParameterizedTest
    @EnumSource(value = VerificationApplicationStatus.class, names = {"DRAFT", "PENDING", "NEEDS_CHANGES", "APPROVED"})
    void pinnedVersionWinsEvenWhenRetired(VerificationApplicationStatus status) {
        VerificationApplication application = mock(VerificationApplication.class);
        UUID id = UUID.randomUUID();
        when(application.getId()).thenReturn(id);
        when(application.getChecklistVersion()).thenReturn(version);
        when(version.getStatus()).thenReturn(ChecklistVersionStatus.RETIRED);
        if (status == APPROVED) {
            when(applications.findFirstByBusinessProfileIdAndAccountTypeAndStatusOrderByCreatedAtDescIdDesc(
                    profileId, BUSINESS, APPROVED)).thenReturn(Optional.of(application));
        } else {
            when(applications.findByBusinessProfileIdAndAccountTypeAndStatusIn(
                    profileId, BUSINESS, Set.of(DRAFT, PENDING, NEEDS_CHANGES))).thenReturn(Optional.of(application));
        }
        var result = service.getRequirements();
        assertEquals(APPLICATION_CHECKLIST, result.source());
        assertEquals(id, result.applicationId());
        assertEquals(versionId, result.checklistVersionId());
        assertEquals("LEGACY", result.items().getFirst().documentType());
        verifyNoInteractions(versions);

        when(application.getChecklistVersion()).thenReturn(null);
        assertThrows(ResourceConflictException.class, service::getRequirements);
        verifyNoInteractions(versions);
    }

    @Test
    void missingOrEmptyPlatformChecklistIsUnavailable() {
        assertThrows(ActiveChecklistNotConfiguredException.class, service::getRequirements);
        when(versions.findByStatus(ChecklistVersionStatus.ACTIVE)).thenReturn(Optional.of(version));
        when(items.findAllByChecklistVersionIdOrderByDisplayOrderAsc(versionId)).thenReturn(List.of());
        assertThrows(ActiveChecklistNotConfiguredException.class, service::getRequirements);
    }
}
