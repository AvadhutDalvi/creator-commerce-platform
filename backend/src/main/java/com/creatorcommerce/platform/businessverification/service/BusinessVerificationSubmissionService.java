package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.businessverification.dto.BusinessVerificationSubmissionResponse;
import com.creatorcommerce.platform.businessverification.entity.*;
import com.creatorcommerce.platform.businessverification.enums.*;
import com.creatorcommerce.platform.businessverification.repository.*;
import com.creatorcommerce.platform.businessverification.validation.VerificationDocumentValidator;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import com.creatorcommerce.platform.identity.entity.UserRole;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import static com.creatorcommerce.platform.businessverification.enums.VerificationAccountType.BUSINESS;
import static com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus.*;

@Service
public class BusinessVerificationSubmissionService {
    private final BusinessVerificationActorResolver actors;
    private final EntityManager em;
    private final VerificationApplicationRepository applications;
    private final ChecklistItemRepository items;
    private final VerificationDocumentUploadOperationRepository operations;
    private final VerificationDocumentRepository documents;
    private final VerificationSubmissionRepository submissions;

    public BusinessVerificationSubmissionService(BusinessVerificationActorResolver actors, EntityManager em,
            VerificationApplicationRepository applications, ChecklistItemRepository items,
            VerificationDocumentUploadOperationRepository operations, VerificationDocumentRepository documents,
            VerificationSubmissionRepository submissions) {
        this.actors = actors;
        this.em = em;
        this.applications = applications;
        this.items = items;
        this.operations = operations;
        this.documents = documents;
        this.submissions = submissions;
    }

    @Transactional
    public BusinessVerificationSubmissionResponse submit(UUID applicationId) {
        var actor = actors.resolveBusinessOwnerForRead();
        // Match DocumentUploadTransactions: application first, then persisted owner, operations and evidence.
        var app = em.find(VerificationApplication.class, applicationId, LockModeType.PESSIMISTIC_WRITE);
        var owner = actor.owner();
        if (app == null || app.getAccountType() != BUSINESS || app.getBusinessProfile() == null
                || !owner.getId().equals(app.getUser().getId())
                || !actor.businessProfile().getId().equals(app.getBusinessProfile().getId())
                || !owner.getId().equals(app.getBusinessProfile().getUser().getId())) {
            throw new ResourceNotFoundException("Verification application not found");
        }
        em.refresh(owner, LockModeType.PESSIMISTIC_READ);
        if (!owner.isActive() || owner.getRole() != UserRole.BUSINESS_OWNER) {
            throw new AccessDeniedException("Active business owner required");
        }
        if (app.getStatus() != DRAFT || submissions.existsByApplicationId(applicationId)
                || applications.existsByUserIdAndStatus(owner.getId(), PENDING)
                || applications.existsByBusinessProfileIdAndAccountTypeAndStatus(
                        actor.businessProfile().getId(), BUSINESS, APPROVED)) {
            throw new ResourceConflictException("Application is not eligible for initial submission");
        }
        var pin = app.getChecklistVersion();
        if (pin == null || (pin.getStatus() != ChecklistVersionStatus.ACTIVE
                && pin.getStatus() != ChecklistVersionStatus.RETIRED)) {
            throw new ResourceConflictException("Missing or invalid application checklist");
        }
        var checklist = items.findAllByChecklistVersionIdOrderByDisplayOrderAsc(pin.getId());
        if (operations.existsByVerificationApplicationIdAndCompletedAtIsNull(applicationId)) {
            throw new ResourceConflictException("Document operations are still in progress");
        }
        var evidence = documents.findAllByVerificationApplicationIdAndDocumentStatusAndAssetDeletedAtIsNull(
                applicationId, VerificationDocumentStatus.ACTIVE);
        validateEvidence(applicationId, checklist, evidence);

        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var snapshot = new VerificationSubmission(app, now, evidence);
        try {
            submissions.saveAndFlush(snapshot);
            snapshot.seal();
            app.submit(now);
            submissions.flush();
        } catch (DataIntegrityViolationException failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof ConstraintViolationException violation
                        && "23505".equals(violation.getSQLState())
                        && ("uq_vs_round".equals(violation.getConstraintName())
                            || "uq_verification_applications_pending_user".equals(violation.getConstraintName()))) {
                    throw new ResourceConflictException("A conflicting submission already exists");
                }
            }
            throw failure;
        }
        return new BusinessVerificationSubmissionResponse(applicationId, snapshot.getId(),
                snapshot.getSubmissionNumber(), app.getStatus(), now, evidence.size());
    }

    private static void validateEvidence(UUID applicationId, List<ChecklistItem> checklist,
                                         List<VerificationDocument> evidence) {
        var types = new HashSet<String>();
        for (var item : checklist) {
            types.add(item.getDocumentType());
        }
        if (!types.equals(DocumentUploadRequest.TYPES) || types.size() != checklist.size()
                || checklist.stream().noneMatch(ChecklistItem::isRequired)) {
            throw new ResourceConflictException("Invalid application checklist");
        }
        var present = new HashSet<String>();
        for (var doc : evidence) {
            if (!applicationId.equals(doc.getVerificationApplication().getId())
                    || !types.contains(doc.getDocumentType()) || !present.add(doc.getDocumentType())
                    || doc.getDocumentStatus() != VerificationDocumentStatus.ACTIVE
                    || doc.getAssetDeletedAt() != null || doc.getReplacedAt() != null
                    || !"application/pdf".equals(doc.getContentType())
                    || doc.getSizeBytes() < 1 || doc.getSizeBytes() > VerificationDocumentValidator.MAX_BYTES
                    || !"CLOUDINARY".equals(doc.getStorageProvider()) || !"image".equals(doc.getResourceType())
                    || !"authenticated".equals(doc.getDeliveryType())
                    || doc.getProviderAssetId() == null || !doc.getProviderAssetId().matches("[A-Za-z0-9_-]{1,255}")
                    || doc.getObjectKey() == null || doc.getObjectKey().length() > 255
                    || !doc.getObjectKey().matches("[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*")
                    || doc.getContentSha256() == null || !doc.getContentSha256().matches("[0-9a-f]{64}")) {
                throw new ResourceConflictException("Invalid submission evidence");
            }
        }
        var missing = checklist.stream().filter(ChecklistItem::isRequired).map(ChecklistItem::getDocumentType)
                .filter(type -> !present.contains(type)).toList();
        if (!missing.isEmpty()) {
            throw new ResourceConflictException("Missing mandatory documents: " + String.join(", ", missing));
        }
    }
}
