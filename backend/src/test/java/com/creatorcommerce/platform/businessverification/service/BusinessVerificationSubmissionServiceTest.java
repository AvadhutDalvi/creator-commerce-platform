package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.businessverification.entity.*;
import com.creatorcommerce.platform.businessverification.enums.*;
import com.creatorcommerce.platform.businessverification.repository.*;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.entity.UserRole;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BusinessVerificationSubmissionServiceTest {
    private static final String BUSINESS = "BUSINESS_CERTIFICATE";
    private static final String GST = "GST_CERTIFICATE";
    private static final String UDYAM = "UDYAM_CERTIFICATE";
    private final UUID id = UUID.randomUUID();
    private final BusinessVerificationActorResolver actors = mock();
    private final EntityManager em = mock();
    private final VerificationApplicationRepository applications = mock();
    private final ChecklistItemRepository items = mock();
    private final VerificationDocumentUploadOperationRepository operations = mock();
    private final VerificationDocumentRepository documents = mock();
    private final VerificationSubmissionRepository submissions = mock();
    private final BusinessVerificationSubmissionService service = new BusinessVerificationSubmissionService(
            actors, em, applications, items, operations, documents, submissions);
    private final VerificationApplication app = mock();
    private final ChecklistVersion pin = mock();
    private final User owner = mock();
    private final BusinessProfile profile = mock();

    @BeforeEach
    void setup() {
        when(owner.getId()).thenReturn(UUID.randomUUID());
        when(owner.getRole()).thenReturn(UserRole.BUSINESS_OWNER);
        when(owner.isActive()).thenReturn(true);
        when(profile.getId()).thenReturn(UUID.randomUUID());
        when(profile.getUser()).thenReturn(owner);
        when(actors.resolveBusinessOwnerForRead()).thenReturn(
                new BusinessVerificationActorResolver.ResolvedBusinessOwner(owner, profile));
        when(em.find(VerificationApplication.class, id, LockModeType.PESSIMISTIC_WRITE)).thenReturn(app);
        when(app.getId()).thenReturn(id);
        when(app.getUser()).thenReturn(owner);
        when(app.getBusinessProfile()).thenReturn(profile);
        when(app.getAccountType()).thenReturn(VerificationAccountType.BUSINESS);
        when(app.getStatus()).thenReturn(VerificationApplicationStatus.DRAFT);
        when(app.getChecklistVersion()).thenReturn(pin);
        when(pin.getId()).thenReturn(UUID.randomUUID());
        when(pin.getStatus()).thenReturn(ChecklistVersionStatus.ACTIVE);
        checklist(item(BUSINESS, true), item(GST, true), item(UDYAM, false));
    }

    private ChecklistItem item(String type, boolean required) {
        ChecklistItem item = mock();
        when(item.getDocumentType()).thenReturn(type);
        when(item.isRequired()).thenReturn(required);
        return item;
    }

    private void checklist(ChecklistItem... values) {
        when(items.findAllByChecklistVersionIdOrderByDisplayOrderAsc(pin.getId())).thenReturn(List.of(values));
    }

    private VerificationDocument document(String type) {
        VerificationDocument doc = mock();
        when(doc.getVerificationApplication()).thenReturn(app);
        when(doc.getId()).thenReturn(UUID.randomUUID());
        when(doc.getDocumentType()).thenReturn(type);
        when(doc.getDocumentStatus()).thenReturn(VerificationDocumentStatus.ACTIVE);
        when(doc.getContentType()).thenReturn("application/pdf");
        when(doc.getSizeBytes()).thenReturn(100L);
        when(doc.getStorageProvider()).thenReturn("CLOUDINARY");
        when(doc.getProviderAssetId()).thenReturn("fixture");
        when(doc.getObjectKey()).thenReturn("fixture");
        when(doc.getResourceType()).thenReturn("image");
        when(doc.getDeliveryType()).thenReturn("authenticated");
        when(doc.getContentSha256()).thenReturn("a".repeat(64));
        return doc;
    }

    private void evidence(VerificationDocument... docs) {
        when(documents.findAllByVerificationApplicationIdAndDocumentStatusAndAssetDeletedAtIsNull(
                id, VerificationDocumentStatus.ACTIVE)).thenReturn(List.of(docs));
    }

    private void conflict() {
        assertThrows(ResourceConflictException.class, () -> service.submit(id));
        verify(submissions, never()).saveAndFlush(any());
        verify(app, never()).submit(any());
    }

    @Test
    void retiredPinStillApplies() {
        when(pin.getStatus()).thenReturn(ChecklistVersionStatus.RETIRED);
        evidence(document(BUSINESS), document(GST));
        assertEquals(2, service.submit(id).documentCount());
        verify(app).submit(any(Instant.class));
    }

    @Test
    void optionalEvidenceIncluded() {
        evidence(document(BUSINESS), document(GST), document(UDYAM));
        assertEquals(3, service.submit(id).documentCount());
    }

    @ParameterizedTest
    @ValueSource(strings = {BUSINESS, GST, UDYAM})
    void missingOneOrBothMandatoryTypes(String only) {
        evidence(document(only));
        conflict();
    }

    @ParameterizedTest
    @EnumSource(value = VerificationApplicationStatus.class, names = "DRAFT", mode = EnumSource.Mode.EXCLUDE)
    void rejectsClosedState(VerificationApplicationStatus status) {
        when(app.getStatus()).thenReturn(status);
        conflict();
    }

    @ParameterizedTest
    @ValueSource(strings = {"LEGACY","REPLACED","deleted","digest","size","format","provider","key","foreign","duplicate"})
    void invalidEvidence(String reason) {
        var doc = document(GST);
        switch (reason) {
            case "LEGACY", "REPLACED" -> when(doc.getDocumentStatus()).thenReturn(VerificationDocumentStatus.valueOf(reason));
            case "deleted" -> when(doc.getAssetDeletedAt()).thenReturn(java.time.OffsetDateTime.now());
            case "digest" -> when(doc.getContentSha256()).thenReturn("bad");
            case "size" -> when(doc.getSizeBytes()).thenReturn(5242881L);
            case "format" -> when(doc.getContentType()).thenReturn("text/plain");
            case "provider" -> when(doc.getProviderAssetId()).thenReturn(null);
            case "key" -> when(doc.getObjectKey()).thenReturn("");
            case "foreign" -> when(doc.getVerificationApplication()).thenReturn(mock(VerificationApplication.class));
            case "duplicate" -> when(doc.getDocumentType()).thenReturn(BUSINESS);
        }
        evidence(document(BUSINESS), doc);
        conflict();
    }

    @ParameterizedTest
    @ValueSource(strings = {"absent","draft","empty","incomplete","pending","approved","unfinished","duplicate"})
    void rejectsIneligibleDraft(String issue) {
        evidence(document(BUSINESS), document(GST));
        switch (issue) {
            case "absent" -> when(app.getChecklistVersion()).thenReturn(null);
            case "draft" -> when(pin.getStatus()).thenReturn(ChecklistVersionStatus.DRAFT);
            case "empty" -> checklist();
            case "incomplete" -> checklist(item(BUSINESS,true));
            case "pending" -> when(applications.existsByUserIdAndStatus(owner.getId(),
                    VerificationApplicationStatus.PENDING)).thenReturn(true);
            case "approved" -> when(applications.existsByBusinessProfileIdAndAccountTypeAndStatus(
                    profile.getId(), VerificationAccountType.BUSINESS, VerificationApplicationStatus.APPROVED)).thenReturn(true);
            case "unfinished" -> when(operations.existsByVerificationApplicationIdAndCompletedAtIsNull(id)).thenReturn(true);
            case "duplicate" -> when(submissions.existsByApplicationId(id)).thenReturn(true);
        }
        conflict();
    }

    @Test
    void persistedRoleRecheckedAfterLock() {
        when(owner.getRole()).thenReturn(UserRole.CREATOR);
        assertThrows(AccessDeniedException.class, () -> service.submit(id));
        verify(em).refresh(owner, LockModeType.PESSIMISTIC_READ);
    }

    @Test
    void creatorApplicationHidden() {
        when(app.getAccountType()).thenReturn(VerificationAccountType.CREATOR);
        assertThrows(ResourceNotFoundException.class, () -> service.submit(id));
    }
}
