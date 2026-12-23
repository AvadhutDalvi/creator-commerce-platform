package com.creatorcommerce.platform.businessverification.entity;

import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.businessverification.enums.ChecklistVersionStatus;
import com.creatorcommerce.platform.businessverification.enums.VerificationAccountType;
import com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus;
import com.creatorcommerce.platform.identity.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VerificationApplicationTest {
    private final User owner = mock(User.class);
    private final BusinessProfile profile = mock(BusinessProfile.class);
    private final ChecklistVersion checklist = mock(ChecklistVersion.class);

    @BeforeEach
    void setUp() {
        when(owner.getId()).thenReturn(UUID.randomUUID());
        when(profile.getId()).thenReturn(UUID.randomUUID());
        when(profile.getUser()).thenReturn(owner);
        when(checklist.getStatus()).thenReturn(ChecklistVersionStatus.ACTIVE);
    }

    private VerificationApplication draft(VerificationApplication previous) {
        return VerificationApplication.createBusinessDraft(owner, profile, checklist, previous);
    }

    private VerificationApplication previous(VerificationApplicationStatus status) {
        VerificationApplication previous = draft(null);
        ReflectionTestUtils.setField(previous, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(previous, "status", status);
        return previous;
    }

    @Test
    void submitOncePreservesOwnerAndChecklist() {
        var app = draft(null);
        var now = java.time.Instant.now();
        app.submit(now);
        assertEquals(VerificationApplicationStatus.PENDING, app.getStatus());
        assertEquals(now, app.getSubmittedAt().toInstant());
        assertNull(app.getReviewedAt());
        assertSame(owner, app.getUser());
        assertSame(checklist, app.getChecklistVersion());
        for (var state : VerificationApplicationStatus.values()) {
            if (state != VerificationApplicationStatus.DRAFT) {
                assertThrows(IllegalStateException.class, () -> previous(state).submit(now));
            }
        }
    }

    @Test
    void initialDraftHasNoSubmissionOrReview() {
        VerificationApplication created = draft(null);
        assertEquals(VerificationAccountType.BUSINESS, created.getAccountType());
        assertEquals(VerificationApplicationStatus.DRAFT, created.getStatus());
        assertSame(owner, created.getUser());
        assertSame(profile, created.getBusinessProfile());
        assertSame(checklist, created.getChecklistVersion());
        assertNull(created.getPreviousApplication());
        assertNull(created.getSubmittedAt());
        assertNull(created.getReviewedAt());
    }

    @Test
    void linksRejectedApplicationWithoutChangingIt() {
        VerificationApplication rejected = previous(VerificationApplicationStatus.REJECTED);
        UUID id = rejected.getId();
        VerificationApplication created = draft(rejected);
        assertNotSame(rejected, created);
        assertSame(rejected, created.getPreviousApplication());
        assertEquals(VerificationApplicationStatus.DRAFT, created.getStatus());
        assertEquals(id, rejected.getId());
        assertEquals(VerificationApplicationStatus.REJECTED, rejected.getStatus());
        assertNull(rejected.getPreviousApplication());
    }

    @ParameterizedTest
    @EnumSource(value = VerificationApplicationStatus.class, mode = EnumSource.Mode.EXCLUDE, names = "REJECTED")
    void onlyRejectedApplicationsCanBePredecessors(VerificationApplicationStatus status) {
        VerificationApplication previous = previous(status);
        assertThrows(IllegalArgumentException.class, () -> draft(previous));
    }

    @Test
    void rejectsWrongAccountTypeProfileAndOwner() {
        VerificationApplication rejected = previous(VerificationApplicationStatus.REJECTED);
        ReflectionTestUtils.setField(rejected, "accountType", VerificationAccountType.CREATOR);
        assertThrows(IllegalArgumentException.class, () -> draft(rejected));

        VerificationApplication other = previous(VerificationApplicationStatus.REJECTED);
        ReflectionTestUtils.setField(other, "businessProfile", mock(BusinessProfile.class));
        assertThrows(IllegalArgumentException.class, () -> draft(other));

        VerificationApplication foreign = previous(VerificationApplicationStatus.REJECTED);
        ReflectionTestUtils.setField(foreign, "user", mock(User.class));
        assertThrows(IllegalArgumentException.class, () -> draft(foreign));
        when(profile.getUser()).thenReturn(mock(User.class));
        assertThrows(IllegalArgumentException.class, () -> draft(null));
    }

    @Test
    void requiresPersistedOwnerAndProfileAndActiveChecklist() {
        assertThrows(IllegalArgumentException.class, () ->
                VerificationApplication.createBusinessDraft(owner, profile, null, null));
        when(checklist.getStatus()).thenReturn(ChecklistVersionStatus.RETIRED);
        assertThrows(IllegalArgumentException.class, () -> draft(null));
        when(checklist.getStatus()).thenReturn(ChecklistVersionStatus.ACTIVE);
        when(profile.getId()).thenReturn(null);
        assertThrows(IllegalArgumentException.class, () -> draft(null));
        when(profile.getId()).thenReturn(UUID.randomUUID());
        when(owner.getId()).thenReturn(null);
        assertThrows(IllegalArgumentException.class, () -> draft(null));
    }
}
