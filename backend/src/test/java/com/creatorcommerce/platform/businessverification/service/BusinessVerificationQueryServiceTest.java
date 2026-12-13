package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.business.repository.BusinessProfileRepository;
import com.creatorcommerce.platform.businessverification.dto.BusinessVerificationCurrentResponse;
import com.creatorcommerce.platform.businessverification.entity.ChecklistItem;
import com.creatorcommerce.platform.businessverification.entity.ChecklistVersion;
import com.creatorcommerce.platform.businessverification.entity.VerificationApplication;
import com.creatorcommerce.platform.businessverification.enums.ChecklistVersionStatus;
import com.creatorcommerce.platform.businessverification.enums.VerificationAccountType;
import com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus;
import com.creatorcommerce.platform.businessverification.repository.ChecklistItemRepository;
import com.creatorcommerce.platform.businessverification.repository.VerificationApplicationRepository;
import com.creatorcommerce.platform.businessverification.repository.VerificationDecisionRepository;
import com.creatorcommerce.platform.businessverification.repository.VerificationDocumentRepository;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.entity.UserRole;
import com.creatorcommerce.platform.identity.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class BusinessVerificationQueryServiceTest {

    private UserRepository userRepository;
    private BusinessProfileRepository businessProfileRepository;
    private VerificationApplicationRepository verificationApplicationRepository;
    private ChecklistItemRepository checklistItemRepository;
    private VerificationDocumentRepository verificationDocumentRepository;
    private VerificationDecisionRepository verificationDecisionRepository;
    private BusinessVerificationQueryService queryService;

    private UUID userId;
    private UUID profileId;
    private User owner;
    private BusinessProfile profile;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        businessProfileRepository = mock(BusinessProfileRepository.class);
        verificationApplicationRepository = mock(VerificationApplicationRepository.class);
        checklistItemRepository = mock(ChecklistItemRepository.class);
        verificationDocumentRepository = mock(VerificationDocumentRepository.class);
        verificationDecisionRepository = mock(VerificationDecisionRepository.class);

        queryService = new BusinessVerificationQueryService(
                new BusinessVerificationActorResolver(userRepository, businessProfileRepository),
                verificationApplicationRepository,
                checklistItemRepository,
                verificationDocumentRepository,
                verificationDecisionRepository,
                new BusinessVerificationApplicationMapper()
        );

        userId = UUID.randomUUID();
        profileId = UUID.randomUUID();

        owner = new User("Owner", "owner@example.test", "hash", UserRole.BUSINESS_OWNER);
        ReflectionTestUtils.setField(owner, "id", userId);
        profile = new BusinessProfile(owner, "Biz Co", null, null, null, null, null);
        ReflectionTestUtils.setField(profile, "id", profileId);

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(userId.toString(), null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void returnsNotStartedSummaryWhenNoApplicationsExist() {
        when(userRepository.findById(userId)).thenReturn(Optional.of(owner));
        when(businessProfileRepository.findByUserId(userId)).thenReturn(Optional.of(profile));
        when(verificationApplicationRepository.existsByBusinessProfileIdAndAccountTypeAndStatus(
                profileId, VerificationAccountType.BUSINESS, VerificationApplicationStatus.APPROVED))
                .thenReturn(false);
        when(verificationApplicationRepository.findByBusinessProfileIdAndAccountTypeAndStatusIn(
                eq(profileId), eq(VerificationAccountType.BUSINESS), anyCollection()))
                .thenReturn(Optional.empty());
        when(verificationApplicationRepository.findFirstByBusinessProfileIdAndAccountTypeOrderByCreatedAtDesc(
                profileId, VerificationAccountType.BUSINESS))
                .thenReturn(Optional.empty());

        BusinessVerificationCurrentResponse result = queryService.getCurrentApplication();

        assertFalse(result.verified());
        assertFalse(result.hasActiveApplication());
        assertTrue(result.canCreateDraft());
        assertNull(result.currentStatus());
        assertNull(result.application());
    }

    @Test
    void returnsActiveApplicationFirstAndDerivesVerificationState() {
        ChecklistVersion version = new ChecklistVersion(1, "V1", null);
        ReflectionTestUtils.setField(version, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(version, "status", ChecklistVersionStatus.ACTIVE);
        ChecklistItem item = new ChecklistItem(version, "TAX_ID", "Tax ID", null, true, 1);
        ReflectionTestUtils.setField(item, "id", UUID.randomUUID());

        VerificationApplication draft = VerificationApplication.createBusinessDraft(owner, profile, version, null);
        UUID draftId = UUID.randomUUID();
        ReflectionTestUtils.setField(draft, "id", draftId);

        when(userRepository.findById(userId)).thenReturn(Optional.of(owner));
        when(businessProfileRepository.findByUserId(userId)).thenReturn(Optional.of(profile));
        when(verificationApplicationRepository.existsByBusinessProfileIdAndAccountTypeAndStatus(
                profileId, VerificationAccountType.BUSINESS, VerificationApplicationStatus.APPROVED))
                .thenReturn(false);
        when(verificationApplicationRepository.findByBusinessProfileIdAndAccountTypeAndStatusIn(
                eq(profileId), eq(VerificationAccountType.BUSINESS), anyCollection()))
                .thenReturn(Optional.of(draft));
        when(checklistItemRepository.findAllByChecklistVersionIdOrderByDisplayOrderAsc(version.getId()))
                .thenReturn(List.of(item));
        when(verificationDocumentRepository.countByVerificationApplicationId(draftId)).thenReturn(1L);
        when(verificationDecisionRepository.findAllByVerificationApplicationIdOrderByCreatedAtAsc(draftId))
                .thenReturn(List.of());

        BusinessVerificationCurrentResponse result = queryService.getCurrentApplication();

        assertFalse(result.verified());
        assertTrue(result.hasActiveApplication());
        assertFalse(result.canCreateDraft());
        assertEquals(VerificationApplicationStatus.DRAFT, result.currentStatus());
        assertNotNull(result.application());
        assertEquals(1L, result.application().documentCount());
        assertEquals(1, result.application().checklistVersion().items().size());
    }

    @Test
    void handlesLegacyNullChecklistVersionSafely() {
        ChecklistVersion activeForBuilder = new ChecklistVersion(1, "V1", null);
        ReflectionTestUtils.setField(activeForBuilder, "status", ChecklistVersionStatus.ACTIVE);
        VerificationApplication legacyRejected = VerificationApplication.createBusinessDraft(
                owner, profile, activeForBuilder, null);
        UUID appId = UUID.randomUUID();
        ReflectionTestUtils.setField(legacyRejected, "id", appId);
        ReflectionTestUtils.setField(legacyRejected, "checklistVersion", null);
        ReflectionTestUtils.setField(legacyRejected, "status", VerificationApplicationStatus.REJECTED);
        ReflectionTestUtils.setField(legacyRejected, "submittedAt", OffsetDateTime.now().minusDays(2));

        when(userRepository.findById(userId)).thenReturn(Optional.of(owner));
        when(businessProfileRepository.findByUserId(userId)).thenReturn(Optional.of(profile));
        when(verificationApplicationRepository.existsByBusinessProfileIdAndAccountTypeAndStatus(
                profileId, VerificationAccountType.BUSINESS, VerificationApplicationStatus.APPROVED))
                .thenReturn(false);
        when(verificationApplicationRepository.findByBusinessProfileIdAndAccountTypeAndStatusIn(
                eq(profileId), eq(VerificationAccountType.BUSINESS), anyCollection()))
                .thenReturn(Optional.empty());
        when(verificationApplicationRepository.findFirstByBusinessProfileIdAndAccountTypeOrderByCreatedAtDesc(
                profileId, VerificationAccountType.BUSINESS))
                .thenReturn(Optional.of(legacyRejected));
        when(verificationDocumentRepository.countByVerificationApplicationId(appId)).thenReturn(2L);
        when(verificationDecisionRepository.findAllByVerificationApplicationIdOrderByCreatedAtAsc(appId))
                .thenReturn(List.of());

        BusinessVerificationCurrentResponse result = queryService.getCurrentApplication();

        assertFalse(result.verified());
        assertFalse(result.hasActiveApplication());
        assertTrue(result.canCreateDraft());
        assertEquals(VerificationApplicationStatus.REJECTED, result.currentStatus());
        assertNull(result.application().checklistVersion());
        verifyNoInteractions(checklistItemRepository);
    }

    @Test
    void rejectsNonBusinessOwner() {
        User admin = new User("Admin", "admin@example.test", "hash", UserRole.ADMIN);
        ReflectionTestUtils.setField(admin, "id", userId);
        when(userRepository.findById(userId)).thenReturn(Optional.of(admin));

        assertThrows(AccessDeniedException.class, () -> queryService.getCurrentApplication());
    }
}
