package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.business.repository.BusinessProfileRepository;
import com.creatorcommerce.platform.businessverification.dto.BusinessVerificationApplicationResponse;
import com.creatorcommerce.platform.businessverification.entity.ChecklistItem;
import com.creatorcommerce.platform.businessverification.entity.ChecklistVersion;
import com.creatorcommerce.platform.businessverification.entity.VerificationApplication;
import com.creatorcommerce.platform.businessverification.enums.ChecklistVersionStatus;
import com.creatorcommerce.platform.businessverification.enums.VerificationAccountType;
import com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus;
import com.creatorcommerce.platform.businessverification.exception.ActiveChecklistNotConfiguredException;
import com.creatorcommerce.platform.businessverification.repository.ChecklistItemRepository;
import com.creatorcommerce.platform.businessverification.repository.ChecklistVersionRepository;
import com.creatorcommerce.platform.businessverification.repository.VerificationApplicationRepository;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.entity.UserRole;
import com.creatorcommerce.platform.identity.repository.UserRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class BusinessVerificationDraftServiceTest {

    private static final Set<VerificationApplicationStatus> EXPECTED_OPEN = Set.of(
            VerificationApplicationStatus.DRAFT,
            VerificationApplicationStatus.PENDING,
            VerificationApplicationStatus.NEEDS_CHANGES);

    private UserRepository userRepository;
    private BusinessProfileRepository businessProfileRepository;
    private VerificationApplicationRepository verificationApplicationRepository;
    private ChecklistVersionRepository checklistVersionRepository;
    private ChecklistItemRepository checklistItemRepository;
    private BusinessVerificationDraftService draftService;

    private UUID userId;
    private UUID profileId;
    private User owner;
    private BusinessProfile profile;
    private ChecklistVersion activeChecklist;
    private ChecklistItem requiredItem;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        businessProfileRepository = mock(BusinessProfileRepository.class);
        verificationApplicationRepository = mock(VerificationApplicationRepository.class);
        checklistVersionRepository = mock(ChecklistVersionRepository.class);
        checklistItemRepository = mock(ChecklistItemRepository.class);

        BusinessVerificationActorResolver actorResolver =
                new BusinessVerificationActorResolver(userRepository, businessProfileRepository);
        BusinessVerificationApplicationMapper mapper = new BusinessVerificationApplicationMapper();

        draftService = new BusinessVerificationDraftService(
                actorResolver,
                verificationApplicationRepository,
                checklistVersionRepository,
                checklistItemRepository,
                mapper
        );

        userId = UUID.randomUUID();
        profileId = UUID.randomUUID();

        owner = new User("Owner Name", "owner@example.test", "hash", UserRole.BUSINESS_OWNER);
        ReflectionTestUtils.setField(owner, "id", userId);

        profile = new BusinessProfile(owner, "Acme Corp", null, null, null, null, null);
        ReflectionTestUtils.setField(profile, "id", profileId);

        activeChecklist = new ChecklistVersion(1, "Standard Business Checklist", "MVP checklist");
        ReflectionTestUtils.setField(activeChecklist, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(activeChecklist, "status", ChecklistVersionStatus.ACTIVE);
        ReflectionTestUtils.setField(activeChecklist, "activatedAt", OffsetDateTime.now());

        requiredItem = new ChecklistItem(
                activeChecklist,
                "BUSINESS_REGISTRATION",
                "Business Registration PDF",
                "Official certificate",
                true,
                1
        );
        ReflectionTestUtils.setField(requiredItem, "id", UUID.randomUUID());

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(userId.toString(), null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void createsDraftPinningActiveChecklistOnFirstAttempt() {
        when(userRepository.findById(userId)).thenReturn(Optional.of(owner));
        when(businessProfileRepository.findByUserIdForUpdate(userId)).thenReturn(Optional.of(profile));
        when(verificationApplicationRepository.findByBusinessProfileIdAndAccountTypeAndStatusIn(
                profileId, VerificationAccountType.BUSINESS, EXPECTED_OPEN))
                .thenReturn(Optional.empty());
        when(verificationApplicationRepository.existsByBusinessProfileIdAndAccountTypeAndStatus(
                profileId, VerificationAccountType.BUSINESS, VerificationApplicationStatus.APPROVED))
                .thenReturn(false);
        when(checklistVersionRepository.findByStatus(ChecklistVersionStatus.ACTIVE))
                .thenReturn(Optional.of(activeChecklist));
        when(checklistItemRepository.findAllByChecklistVersionIdOrderByDisplayOrderAsc(activeChecklist.getId()))
                .thenReturn(List.of(requiredItem));
        when(verificationApplicationRepository.findFirstByBusinessProfileIdAndAccountTypeOrderByCreatedAtDescIdDesc(
                profileId, VerificationAccountType.BUSINESS))
                .thenReturn(Optional.empty());
        when(verificationApplicationRepository.saveAndFlush(any(VerificationApplication.class)))
                .thenAnswer(invocation -> {
                    VerificationApplication app = invocation.getArgument(0);
                    ReflectionTestUtils.setField(app, "id", UUID.randomUUID());
                    return app;
                });

        BusinessVerificationApplicationResponse response = draftService.createDraft();

        assertNotNull(response.id());
        assertEquals(profileId, response.businessProfileId());
        assertEquals(VerificationAccountType.BUSINESS, response.accountType());
        assertEquals(VerificationApplicationStatus.DRAFT, response.status());
        assertNull(response.previousApplicationId());
        assertNull(response.submittedAt());
        assertNull(response.reviewedAt());
        assertNotNull(response.checklistVersion());
        assertEquals(activeChecklist.getId(), response.checklistVersion().id());
        assertEquals(1, response.checklistVersion().items().size());
        assertEquals("BUSINESS_REGISTRATION", response.checklistVersion().items().getFirst().documentType());
    }

    @Test
    void linksLatestRejectedApplicationOnReapplication() {
        VerificationApplication rejectedApp = VerificationApplication.createBusinessDraft(
                owner, profile, activeChecklist, null);
        UUID rejectedId = UUID.randomUUID();
        ReflectionTestUtils.setField(rejectedApp, "id", rejectedId);
        ReflectionTestUtils.setField(rejectedApp, "status", VerificationApplicationStatus.REJECTED);
        ReflectionTestUtils.setField(rejectedApp, "submittedAt", OffsetDateTime.now().minusDays(1));

        when(userRepository.findById(userId)).thenReturn(Optional.of(owner));
        when(businessProfileRepository.findByUserIdForUpdate(userId)).thenReturn(Optional.of(profile));
        when(verificationApplicationRepository.findByBusinessProfileIdAndAccountTypeAndStatusIn(
                profileId, VerificationAccountType.BUSINESS, EXPECTED_OPEN))
                .thenReturn(Optional.empty());
        when(verificationApplicationRepository.existsByBusinessProfileIdAndAccountTypeAndStatus(
                profileId, VerificationAccountType.BUSINESS, VerificationApplicationStatus.APPROVED))
                .thenReturn(false);
        when(checklistVersionRepository.findByStatus(ChecklistVersionStatus.ACTIVE))
                .thenReturn(Optional.of(activeChecklist));
        when(checklistItemRepository.findAllByChecklistVersionIdOrderByDisplayOrderAsc(activeChecklist.getId()))
                .thenReturn(List.of(requiredItem));
        when(verificationApplicationRepository.findFirstByBusinessProfileIdAndAccountTypeOrderByCreatedAtDescIdDesc(
                profileId, VerificationAccountType.BUSINESS))
                .thenReturn(Optional.of(rejectedApp));
        when(verificationApplicationRepository.saveAndFlush(any(VerificationApplication.class)))
                .thenAnswer(invocation -> {
                    VerificationApplication app = invocation.getArgument(0);
                    ReflectionTestUtils.setField(app, "id", UUID.randomUUID());
                    return app;
                });

        BusinessVerificationApplicationResponse response = draftService.createDraft();

        assertEquals(rejectedId, response.previousApplicationId());
        assertEquals(VerificationApplicationStatus.DRAFT, response.status());
    }

    @ParameterizedTest
    @EnumSource(value = VerificationApplicationStatus.class,
            names = {"DRAFT", "PENDING", "NEEDS_CHANGES"})
    void openApplicationBlocksCreationBeforeChecklistLookup(VerificationApplicationStatus status) {
        when(userRepository.findById(userId)).thenReturn(Optional.of(owner));
        when(businessProfileRepository.findByUserIdForUpdate(userId)).thenReturn(Optional.of(profile));
        VerificationApplication existing = VerificationApplication.createBusinessDraft(owner, profile, activeChecklist, null);
        ReflectionTestUtils.setField(existing, "status", status);
        when(verificationApplicationRepository.findByBusinessProfileIdAndAccountTypeAndStatusIn(
                profileId, VerificationAccountType.BUSINESS, EXPECTED_OPEN))
                .thenReturn(Optional.of(existing));

        assertThrows(ResourceConflictException.class, draftService::createDraft);
        verifyNoInteractions(checklistVersionRepository, checklistItemRepository);
        verify(verificationApplicationRepository, never()).saveAndFlush(any());
    }

    @Test
    void rejectsEmptyActiveChecklist() {
        when(userRepository.findById(userId)).thenReturn(Optional.of(owner));
        when(businessProfileRepository.findByUserIdForUpdate(userId)).thenReturn(Optional.of(profile));
        when(checklistVersionRepository.findByStatus(ChecklistVersionStatus.ACTIVE))
                .thenReturn(Optional.of(activeChecklist));
        when(checklistItemRepository.findAllByChecklistVersionIdOrderByDisplayOrderAsc(activeChecklist.getId()))
                .thenReturn(List.of());

        assertThrows(ActiveChecklistNotConfiguredException.class, draftService::createDraft);
        verify(verificationApplicationRepository, never()).saveAndFlush(any());
    }

    @Test
    void rejectsCorrectionPendingPredecessorEvenIfOpenLookupMissesIt() {
        when(userRepository.findById(userId)).thenReturn(Optional.of(owner));
        when(businessProfileRepository.findByUserIdForUpdate(userId)).thenReturn(Optional.of(profile));
        when(checklistVersionRepository.findByStatus(ChecklistVersionStatus.ACTIVE))
                .thenReturn(Optional.of(activeChecklist));
        when(checklistItemRepository.findAllByChecklistVersionIdOrderByDisplayOrderAsc(activeChecklist.getId()))
                .thenReturn(List.of(requiredItem));
        VerificationApplication existing = VerificationApplication.createBusinessDraft(owner, profile, activeChecklist, null);
        ReflectionTestUtils.setField(existing, "status", VerificationApplicationStatus.NEEDS_CHANGES);
        when(verificationApplicationRepository.findFirstByBusinessProfileIdAndAccountTypeOrderByCreatedAtDescIdDesc(
                profileId, VerificationAccountType.BUSINESS)).thenReturn(Optional.of(existing));

        assertThrows(ResourceConflictException.class, draftService::createDraft);
        verify(verificationApplicationRepository, never()).saveAndFlush(any());
    }

    @Test
    void failsWhenNoActiveChecklistExists() {
        when(userRepository.findById(userId)).thenReturn(Optional.of(owner));
        when(businessProfileRepository.findByUserIdForUpdate(userId)).thenReturn(Optional.of(profile));
        when(verificationApplicationRepository.findByBusinessProfileIdAndAccountTypeAndStatusIn(
                profileId, VerificationAccountType.BUSINESS, EXPECTED_OPEN))
                .thenReturn(Optional.empty());
        when(verificationApplicationRepository.existsByBusinessProfileIdAndAccountTypeAndStatus(
                profileId, VerificationAccountType.BUSINESS, VerificationApplicationStatus.APPROVED))
                .thenReturn(false);
        when(checklistVersionRepository.findByStatus(ChecklistVersionStatus.ACTIVE))
                .thenReturn(Optional.empty());

        assertThrows(ActiveChecklistNotConfiguredException.class, () -> draftService.createDraft());
        verify(verificationApplicationRepository, never()).saveAndFlush(any());
    }

    @Test
    void rejectsNonBusinessOwnerOrInactiveUser() {
        User creator = new User("Creator", "creator@example.test", "hash", UserRole.CREATOR);
        ReflectionTestUtils.setField(creator, "id", userId);
        when(userRepository.findById(userId)).thenReturn(Optional.of(creator));

        assertThrows(AccessDeniedException.class, () -> draftService.createDraft());

        owner.setActive(false);
        when(userRepository.findById(userId)).thenReturn(Optional.of(owner));
        assertThrows(AccessDeniedException.class, () -> draftService.createDraft());
    }

    @Test
    void throwsNotFoundWhenBusinessProfileMissing() {
        when(userRepository.findById(userId)).thenReturn(Optional.of(owner));
        when(businessProfileRepository.findByUserIdForUpdate(userId)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> draftService.createDraft());
    }

    @Test
    void throwsConflictWhenActiveOrApprovedApplicationExists() {
        VerificationApplication existing = VerificationApplication.createBusinessDraft(
                owner, profile, activeChecklist, null);
        when(userRepository.findById(userId)).thenReturn(Optional.of(owner));
        when(businessProfileRepository.findByUserIdForUpdate(userId)).thenReturn(Optional.of(profile));
        when(verificationApplicationRepository.findByBusinessProfileIdAndAccountTypeAndStatusIn(
                profileId, VerificationAccountType.BUSINESS, EXPECTED_OPEN))
                .thenReturn(Optional.of(existing));

        assertThrows(ResourceConflictException.class, () -> draftService.createDraft());

        when(verificationApplicationRepository.findByBusinessProfileIdAndAccountTypeAndStatusIn(
                profileId, VerificationAccountType.BUSINESS, EXPECTED_OPEN))
                .thenReturn(Optional.empty());
        when(verificationApplicationRepository.existsByBusinessProfileIdAndAccountTypeAndStatus(
                profileId, VerificationAccountType.BUSINESS, VerificationApplicationStatus.APPROVED))
                .thenReturn(true);

        assertThrows(ResourceConflictException.class, () -> draftService.createDraft());
    }

    @Test
    void translatesOnlySpecificActiveUniqueConstraintViolationToConflict() {
        when(userRepository.findById(userId)).thenReturn(Optional.of(owner));
        when(businessProfileRepository.findByUserIdForUpdate(userId)).thenReturn(Optional.of(profile));
        when(verificationApplicationRepository.findByBusinessProfileIdAndAccountTypeAndStatusIn(
                profileId, VerificationAccountType.BUSINESS, EXPECTED_OPEN))
                .thenReturn(Optional.empty());
        when(verificationApplicationRepository.existsByBusinessProfileIdAndAccountTypeAndStatus(
                profileId, VerificationAccountType.BUSINESS, VerificationApplicationStatus.APPROVED))
                .thenReturn(false);
        when(checklistVersionRepository.findByStatus(ChecklistVersionStatus.ACTIVE))
                .thenReturn(Optional.of(activeChecklist));
        when(checklistItemRepository.findAllByChecklistVersionIdOrderByDisplayOrderAsc(activeChecklist.getId()))
                .thenReturn(List.of(requiredItem));
        when(verificationApplicationRepository.findFirstByBusinessProfileIdAndAccountTypeOrderByCreatedAtDescIdDesc(
                profileId, VerificationAccountType.BUSINESS))
                .thenReturn(Optional.empty());

        ConstraintViolationException activeUniqueViolation = new ConstraintViolationException(
                "duplicate key", new SQLException("duplicate", "23505"), "uq_va_business_active_profile");
        when(verificationApplicationRepository.saveAndFlush(any(VerificationApplication.class)))
                .thenThrow(new DataIntegrityViolationException("unique", activeUniqueViolation));

        assertThrows(ResourceConflictException.class, () -> draftService.createDraft());

        ConstraintViolationException unrelatedConstraint = new ConstraintViolationException(
                "fk error", new SQLException("fk", "23503"), "fk_va_checklist_version");
        DataIntegrityViolationException unrelated = new DataIntegrityViolationException("unrelated", unrelatedConstraint);
        DataIntegrityViolationException similar = new DataIntegrityViolationException("unique",
                new SQLException("duplicate key violates unique constraint \"uq_va_business_active_profile_extra\"", "23505"));
        doThrow(new DataIntegrityViolationException("unique", new SQLException(
                "duplicate key violates unique constraint \"uq_verification_applications_pending_user\"", "23505")))
                .doThrow(unrelated).doThrow(similar)
                .when(verificationApplicationRepository).saveAndFlush(any(VerificationApplication.class));

        assertThrows(ResourceConflictException.class, draftService::createDraft);
        assertSame(unrelated, assertThrows(DataIntegrityViolationException.class, draftService::createDraft));
        assertSame(similar, assertThrows(DataIntegrityViolationException.class, draftService::createDraft));
    }
}
