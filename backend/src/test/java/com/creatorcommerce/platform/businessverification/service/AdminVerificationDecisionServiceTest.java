package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.businessverification.dto.AdminVerificationDecisionRequest;
import com.creatorcommerce.platform.businessverification.entity.*;
import com.creatorcommerce.platform.businessverification.enums.*;
import com.creatorcommerce.platform.businessverification.repository.*;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import com.creatorcommerce.platform.identity.entity.User;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.OffsetDateTime;
import java.util.*;

import static com.creatorcommerce.platform.businessverification.enums.VerificationDecisionType.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdminVerificationDecisionServiceTest {
    final BusinessVerificationAdminActorResolver actors = mock();
    final EntityManager em = mock();
    final VerificationSubmissionRepository submissions = mock();
    final VerificationDecisionRepository decisions = mock();
    final AdminVerificationReviewRepository reviews = mock();
    final VerificationDecisionAudit audit = mock();
    final AdminVerificationDecisionService service = new AdminVerificationDecisionService(
            actors, em, submissions, decisions, reviews, audit);
    final UUID appId = UUID.randomUUID(), round = UUID.randomUUID(), actor = UUID.randomUUID();
    final VerificationApplication app = mock(VerificationApplication.class, CALLS_REAL_METHODS);
    final VerificationSubmission submission = mock();
    final OffsetDateTime submitted = OffsetDateTime.now().minusHours(1);

    @BeforeEach
    void setup() {
        when(actors.principalId()).thenReturn(actor);
        when(actors.lockAdmin(actor, em)).thenReturn(mock(User.class));
        when(em.find(VerificationApplication.class, appId, LockModeType.PESSIMISTIC_WRITE)).thenReturn(app);
        ReflectionTestUtils.setField(app, "accountType", VerificationAccountType.BUSINESS);
        ReflectionTestUtils.setField(app, "status", VerificationApplicationStatus.PENDING);
        ReflectionTestUtils.setField(app, "submittedAt", submitted);
        when(submissions.findByIdAndApplicationId(round, appId)).thenReturn(Optional.of(submission));
        when(submission.getSubmissionNumber()).thenReturn(1);
        current(round);
    }

    void current(UUID id) {
        when(reviews.header(appId)).thenReturn(Optional.of(new AdminVerificationReviewRepository.Header(
                null, id, 1, submitted.toInstant(), UUID.randomUUID(), 1, "V1")));
    }

    @Test
    void approvalWithoutRemarks() {
        var result = service.decide(appId, round, new AdminVerificationDecisionRequest(APPROVED, null));
        assertNull(result.remarks());
        assertEquals(VerificationApplicationStatus.APPROVED, app.getStatus());
        assertEquals(submitted, app.getSubmittedAt());
        assertEquals(result.reviewedAt(), app.getReviewedAt());
        verify(audit).record(argThat(d -> d.getCreatedAt().equals(result.reviewedAt()) && d.getSubmission() == submission));
    }

    @ParameterizedTest
    @EnumSource(value = VerificationDecisionType.class, names = {"APPROVED","REJECTED"})
    void trimsBeforeLengthCheck(VerificationDecisionType type) {
        String limit = "a".repeat(1000);
        var result = service.decide(appId, round, new AdminVerificationDecisionRequest(type, "  " + limit + "  "));
        assertEquals(limit, result.remarks());
        assertEquals(type.name(), result.status().name());
        assertEquals(submitted, app.getSubmittedAt());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\n\t", "\u00a0"})
    void rejectionNeedsRemarks(String remarks) {
        invalid(REJECTED, remarks);
    }

    private void invalid(VerificationDecisionType type, String remarks) {
        assertThrows(IllegalArgumentException.class, () ->
                service.decide(appId, round, new AdminVerificationDecisionRequest(type, remarks)));
        verify(decisions, never()).saveAndFlush(any());
        verifyNoInteractions(audit);
    }

    @Test
    void invalidActionsAndOverlongRemarks() {
        invalid(NEEDS_CHANGES, "change");
        invalid(null, "unknown");
        invalid(APPROVED, "a".repeat(1001));
        invalid(REJECTED, "a".repeat(1001));
    }

    private void approve() {
        service.decide(appId, round, new AdminVerificationDecisionRequest(APPROVED, null));
    }

    @ParameterizedTest
    @EnumSource(value = VerificationApplicationStatus.class, names = "PENDING", mode = EnumSource.Mode.EXCLUDE)
    void invalidState(VerificationApplicationStatus state) {
        ReflectionTestUtils.setField(app, "status", state);
        assertThrows(ResourceConflictException.class, this::approve);
        verifyNoInteractions(audit);
    }

    @Test
    void missingCreatorOrSnapshotlessApplication() {
        when(submissions.findByIdAndApplicationId(round, appId)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, this::approve);
        ReflectionTestUtils.setField(app, "accountType", VerificationAccountType.CREATOR);
        assertThrows(ResourceNotFoundException.class, this::approve);
        when(em.find(VerificationApplication.class, appId, LockModeType.PESSIMISTIC_WRITE)).thenReturn(null);
        assertThrows(ResourceNotFoundException.class, this::approve);
        verifyNoInteractions(audit);
    }

    @Test
    void staleUnfinalizedAndAlreadyDecidedConflict() {
        current(UUID.randomUUID());
        assertThrows(ResourceConflictException.class, this::approve);
        when(reviews.header(appId)).thenReturn(Optional.empty());
        assertThrows(ResourceConflictException.class, this::approve);
        when(decisions.existsBySubmissionId(round)).thenReturn(true);
        assertEquals("Submission already decided", assertThrows(ResourceConflictException.class, this::approve).getMessage());
        verifyNoInteractions(audit);
    }
}
