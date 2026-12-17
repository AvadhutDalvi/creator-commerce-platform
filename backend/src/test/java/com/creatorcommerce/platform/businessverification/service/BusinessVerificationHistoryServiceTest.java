package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.business.repository.BusinessProfileRepository;
import com.creatorcommerce.platform.businessverification.dto.BusinessVerificationApplicationResponse;
import com.creatorcommerce.platform.businessverification.entity.ChecklistItem;
import com.creatorcommerce.platform.businessverification.entity.ChecklistVersion;
import com.creatorcommerce.platform.businessverification.entity.VerificationApplication;
import com.creatorcommerce.platform.businessverification.entity.VerificationDecision;
import com.creatorcommerce.platform.businessverification.enums.ChecklistVersionStatus;
import com.creatorcommerce.platform.businessverification.enums.VerificationAccountType;
import com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus;
import com.creatorcommerce.platform.businessverification.enums.VerificationDecisionType;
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
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BusinessVerificationHistoryServiceTest {

    private UserRepository userRepository;
    private BusinessProfileRepository businessProfileRepository;
    private VerificationApplicationRepository verificationApplicationRepository;
    private ChecklistItemRepository checklistItemRepository;
    private VerificationDocumentRepository verificationDocumentRepository;
    private VerificationDecisionRepository verificationDecisionRepository;
    private BusinessVerificationHistoryService historyService;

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

        historyService = new BusinessVerificationHistoryService(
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
    void returnsEmptyHistoryWithoutBatchQueriesWhenNoneExist() {
        when(userRepository.findById(userId)).thenReturn(Optional.of(owner));
        when(businessProfileRepository.findByUserId(userId)).thenReturn(Optional.of(profile));
        when(verificationApplicationRepository.findAllByBusinessProfileIdAndAccountTypeOrderByCreatedAtDescIdDesc(
                profileId, VerificationAccountType.BUSINESS))
                .thenReturn(List.of());

        List<BusinessVerificationApplicationResponse> history = historyService.getApplicationHistory();

        assertTrue(history.isEmpty());
        verifyNoInteractions(checklistItemRepository, verificationDecisionRepository, verificationDocumentRepository);
    }

    @Test
    void returnsNewestFirstHistoryWithBatchLoadedItemsDecisionsAndCounts() {
        ChecklistVersion v2 = new ChecklistVersion(2, "V2", null);
        UUID v2Id = UUID.randomUUID();
        ReflectionTestUtils.setField(v2, "id", v2Id);
        ReflectionTestUtils.setField(v2, "status", ChecklistVersionStatus.ACTIVE);
        ChecklistItem item = new ChecklistItem(v2, "TAX_ID", "Tax ID", null, true, 1);
        ReflectionTestUtils.setField(item, "id", UUID.randomUUID());

        VerificationApplication legacyRejected = VerificationApplication.createBusinessDraft(owner, profile, v2, null);
        UUID legacyId = UUID.randomUUID();
        ReflectionTestUtils.setField(legacyRejected, "id", legacyId);
        ReflectionTestUtils.setField(legacyRejected, "checklistVersion", null);
        ReflectionTestUtils.setField(legacyRejected, "status", VerificationApplicationStatus.REJECTED);
        ReflectionTestUtils.setField(legacyRejected, "submittedAt", OffsetDateTime.now().minusDays(3));

        VerificationApplication currentDraft = VerificationApplication.createBusinessDraft(
                owner, profile, v2, legacyRejected);
        UUID draftId = UUID.randomUUID();
        ReflectionTestUtils.setField(currentDraft, "id", draftId);

        VerificationDecision decision = mock(VerificationDecision.class);
        UUID decisionId = UUID.randomUUID();
        when(decision.getId()).thenReturn(decisionId);
        when(decision.getVerificationApplication()).thenReturn(legacyRejected);
        when(decision.getDecision()).thenReturn(VerificationDecisionType.REJECTED);
        when(decision.getRemarks()).thenReturn("Missing page 2");
        when(decision.getCreatedAt()).thenReturn(OffsetDateTime.now().minusDays(2));

        when(userRepository.findById(userId)).thenReturn(Optional.of(owner));
        when(businessProfileRepository.findByUserId(userId)).thenReturn(Optional.of(profile));
        when(verificationApplicationRepository.findAllByBusinessProfileIdAndAccountTypeOrderByCreatedAtDescIdDesc(
                profileId, VerificationAccountType.BUSINESS))
                .thenReturn(List.of(currentDraft, legacyRejected));
        when(checklistItemRepository.findAllByChecklistVersionIdInOrderByChecklistVersionIdAscDisplayOrderAsc(
                Set.of(v2Id)))
                .thenReturn(List.of(item));
        when(verificationDecisionRepository.findAllByVerificationApplicationIdInOrderByCreatedAtAsc(
                List.of(draftId, legacyId)))
                .thenReturn(List.of(decision));
        when(verificationDocumentRepository.countByVerificationApplicationIds(List.of(draftId, legacyId)))
                .thenReturn(List.<Object[]>of(new Object[]{legacyId, 2L}));

        List<BusinessVerificationApplicationResponse> history = historyService.getApplicationHistory();

        assertEquals(2, history.size());
        assertEquals(draftId, history.get(0).id());
        assertEquals(legacyId, history.get(0).previousApplicationId());
        assertNotNull(history.get(0).checklistVersion());
        assertEquals(1, history.get(0).checklistVersion().items().size());
        assertEquals(0L, history.get(0).documentCount());

        assertEquals(legacyId, history.get(1).id());
        assertNull(history.get(1).checklistVersion());
        assertEquals(2L, history.get(1).documentCount());
        assertEquals(1, history.get(1).decisions().size());
        assertEquals("Missing page 2", history.get(1).decisions().getFirst().remarks());
    }

    @Test
    void retainsCorrectionPendingIdentityWithoutInventingChecklist() {
        when(userRepository.findById(userId)).thenReturn(Optional.of(owner));
        when(businessProfileRepository.findByUserId(userId)).thenReturn(Optional.of(profile));
        UUID id = UUID.randomUUID();
        VerificationApplication existing = mock(VerificationApplication.class);
        when(existing.getId()).thenReturn(id);
        when(existing.getStatus()).thenReturn(VerificationApplicationStatus.NEEDS_CHANGES);
        when(verificationApplicationRepository.findAllByBusinessProfileIdAndAccountTypeOrderByCreatedAtDescIdDesc(
                profileId, VerificationAccountType.BUSINESS)).thenReturn(List.of(existing));

        BusinessVerificationApplicationResponse response = historyService.getApplicationHistory().getFirst();
        assertEquals(id, response.id());
        assertEquals(VerificationApplicationStatus.NEEDS_CHANGES, response.status());
        assertNull(response.checklistVersion());
        verifyNoInteractions(checklistItemRepository);
    }

    @Test
    void rejectsInactiveUser() {
        owner.setActive(false);
        when(userRepository.findById(userId)).thenReturn(Optional.of(owner));

        assertThrows(AccessDeniedException.class, () -> historyService.getApplicationHistory());
    }
}
