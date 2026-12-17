package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.businessverification.dto.DocumentUploadResult;
import com.creatorcommerce.platform.businessverification.entity.VerificationApplication;
import com.creatorcommerce.platform.businessverification.entity.VerificationDocument;
import com.creatorcommerce.platform.businessverification.entity.VerificationDocumentUploadOperation;
import com.creatorcommerce.platform.businessverification.enums.VerificationAccountType;
import com.creatorcommerce.platform.businessverification.enums.VerificationDocumentStatus;
import com.creatorcommerce.platform.businessverification.repository.ChecklistItemRepository;
import com.creatorcommerce.platform.businessverification.repository.VerificationApplicationRepository;
import com.creatorcommerce.platform.businessverification.repository.VerificationDocumentRepository;
import com.creatorcommerce.platform.businessverification.repository.VerificationDocumentUploadOperationRepository;
import com.creatorcommerce.platform.businessverification.storage.StoredDocumentMetadata;
import com.creatorcommerce.platform.businessverification.validation.ValidatedPdf;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.entity.UserRole;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

import static com.creatorcommerce.platform.businessverification.enums.VerificationUploadOperationStatus.*;

/** All writes lock application, persisted owner, operation, then evidence. No provider calls here. */
@Service
@Transactional
class DocumentUploadTransactions {
    private final BusinessVerificationActorResolver actors;
    private final VerificationApplicationRepository applications;
    private final VerificationDocumentRepository documents;
    private final VerificationDocumentUploadOperationRepository operations;
    private final ChecklistItemRepository items;
    private final EntityManager em;

    DocumentUploadTransactions(BusinessVerificationActorResolver actors, VerificationApplicationRepository applications,
                               VerificationDocumentRepository documents, VerificationDocumentUploadOperationRepository operations,
                               ChecklistItemRepository items, EntityManager em) {
        this.actors = actors;
        this.applications = applications;
        this.documents = documents;
        this.operations = operations;
        this.items = items;
        this.em = em;
    }

    record Claim(UUID application, UUID operation, int attempt, String objectKey, String assetId,
                 String digest, long size, boolean cleanup) {
        boolean matches(StoredDocumentMetadata asset) {
            return objectKey.equals(asset.objectKey()) && size == asset.sizeBytes()
                    && (assetId == null || assetId.equals(asset.assetId()))
                    && asset.assetId() != null && asset.assetId().matches("[A-Za-z0-9_-]{1,255}")
                    && "CLOUDINARY".equals(asset.provider()) && "image".equals(asset.resourceType())
                    && "authenticated".equals(asset.deliveryType()) && "pdf".equals(asset.format());
        }
    }

    record Reservation(DocumentUploadResult result, Claim claim) {}

    @Transactional(readOnly = true)
    public void authorize(DocumentUploadRequest request) {
        var actor = actors.resolveBusinessOwnerForRead();
        var app = applications.findByIdAndBusinessProfileIdAndAccountType(request.applicationId(),
                actor.businessProfile().getId(), VerificationAccountType.BUSINESS).orElseThrow(this::missing);
        if (!app.getUser().getId().equals(actor.owner().getId())) {
            throw missing();
        }
        // A completed request can be replayed after the draft closes, subject to fingerprint verification.
        if (operations.findByVerificationApplicationIdAndIdempotencyKey(app.getId(), request.key()).isEmpty()) {
            requireWritable(app, request.type());
        }
    }

    public Reservation reserve(DocumentUploadRequest request, ValidatedPdf pdf) {
        var actor = actors.resolveBusinessOwnerForRead();
        var app = lockApplication(request.applicationId());
        if (!app.getUser().getId().equals(actor.owner().getId())
                || !app.getBusinessProfile().getId().equals(actor.businessProfile().getId())) {
            throw missing();
        }
        if (!activeOwner(app)) {
            throw new AccessDeniedException("Active business owner required");
        }
        String fingerprint = request.fingerprint(actor.owner().getId(), actor.businessProfile().getId(), pdf);
        var prior = operations.findByVerificationApplicationIdAndIdempotencyKey(app.getId(), request.key());
        if (prior.isPresent()) {
            var existing = prior.get();
            if (!existing.getRequestFingerprint().equals(fingerprint)) {
                throw new ResourceConflictException("Idempotency key belongs to a different request");
            }
            return new Reservation(result(existing), null);
        }
        requireWritable(app, request.type());
        if (operations.existsByVerificationApplicationIdAndDocumentTypeAndCompletedAtIsNull(app.getId(), request.type())
                || documents.existsByVerificationApplicationIdAndDocumentTypeAndDocumentStatus(
                        app.getId(), request.type(), VerificationDocumentStatus.LEGACY)) {
            throw new ResourceConflictException("Document has pending work or unresolved historical evidence");
        }
        var current = documents.findActive(app.getId(), request.type()).orElse(null);
        if (!Objects.equals(id(current), request.predecessor())) {
            throw new ResourceConflictException("Current document does not match the requested predecessor");
        }
        var op = new VerificationDocumentUploadOperation(app, request.type(), request.key(), fingerprint,
                pdf.fileName(), pdf.sizeBytes(), pdf.sha256(), "bv_" + UUID.randomUUID(), current);
        operations.saveAndFlush(op); // V14 requires INSERT as RESERVED before the UPLOADING transition.
        Claim claim = lease(op);
        return new Reservation(result(op), claim);
    }

    public Claim recover(UUID operationId) {
        UUID parent = operations.applicationId(operationId).orElseThrow(this::missing);
        var app = lockApplication(parent);
        var op = lockOperation(app, operationId);
        var now = OffsetDateTime.now();
        if (op.getCompletedAt() != null || (op.getLockedUntil() != null && op.getLockedUntil().isAfter(now))
                || (op.getNextAttemptAt() != null && op.getNextAttemptAt().isAfter(now))) {
            return null;
        }
        if (op.getStatus() == RESERVED) {
            // Upload dispatch is only allowed after UPLOADING commits.
            op.fail("PROCESS", "NOT_DISPATCHED");
            return null;
        }
        return lease(op);
    }

    private Claim lease(VerificationDocumentUploadOperation op) {
        op.recordAttempt(OffsetDateTime.now().plusMinutes(5));
        return new Claim(op.getVerificationApplication().getId(), op.getId(), op.getAttemptCount(),
                op.getObjectKey(), op.getProviderAssetId(), op.getContentSha256(), op.getSizeBytes(),
                op.getStatus() == CLEANUP_PENDING);
    }

    public DocumentUploadResult publish(Claim claim, StoredDocumentMetadata asset) {
        var app = lockApplication(claim.application());
        boolean eligible = activeOwner(app);
        var op = lockOperation(app, claim.operation());
        if (!ownsLease(op, claim) || claim.cleanup()) {
            return result(op);
        }
        if (!claim.matches(asset) || referenced(asset)) {
            return postpone(op, "ASSET_MISMATCH");
        }
        var current = documents.findActive(app.getId(), op.getDocumentType()).orElse(null);
        if (!eligible || !writable(app, op.getDocumentType())
                || !Objects.equals(id(current), id(op.getReplacesDocument()))) {
            op.requireCleanup(asset.assetId(), "LIFECYCLE", "NO_LONGER_ELIGIBLE", OffsetDateTime.now());
            return result(op);
        }
        if (current != null) {
            current.markReplaced();
            documents.flush();
        }
        var stored = documents.saveAndFlush(VerificationDocument.stored(op, asset.assetId()));
        op.complete(stored);
        operations.flush();
        return result(op);
    }

    public DocumentUploadResult recordFailure(Claim claim, String code, boolean definitive) {
        var op = lockOperation(lockApplication(claim.application()), claim.operation());
        if (ownsLease(op, claim)) {
            if (definitive && op.getStatus() == UPLOADING) {
                op.fail("PROVIDER", code);
            } else {
                return postpone(op, code);
            }
        }
        return result(op);
    }

    private DocumentUploadResult postpone(VerificationDocumentUploadOperation op, String code) {
        var retry = OffsetDateTime.now().plusMinutes(Math.min(60, op.getAttemptCount()));
        if (op.getStatus() == CLEANUP_PENDING) {
            op.requireCleanup(op.getProviderAssetId(), "RECOVERY", code, retry);
        } else {
            op.requireReconciliation("RECOVERY", code, retry);
        }
        return result(op);
    }

    public boolean mayRemove(Claim claim, StoredDocumentMetadata asset) {
        var op = lockOperation(lockApplication(claim.application()), claim.operation());
        return ownsLease(op, claim) && op.getStatus() == CLEANUP_PENDING && claim.cleanup()
                && claim.matches(asset) && asset.assetId().equals(op.getProviderAssetId()) && !referenced(asset);
    }

    public void removed(Claim claim) {
        var op = lockOperation(lockApplication(claim.application()), claim.operation());
        if (ownsLease(op, claim) && claim.cleanup() && op.getStatus() == CLEANUP_PENDING
                && !documents.existsByObjectKeyOrProviderAssetId(op.getObjectKey(), op.getProviderAssetId())) {
            op.markCleanedUp();
        }
    }

    private boolean referenced(StoredDocumentMetadata asset) {
        return documents.existsByObjectKeyOrProviderAssetId(asset.objectKey(), asset.assetId());
    }

    private boolean ownsLease(VerificationDocumentUploadOperation op, Claim claim) {
        return op.getCompletedAt() == null && op.getAttemptCount() == claim.attempt();
    }

    private VerificationApplication lockApplication(UUID id) {
        var app = em.find(VerificationApplication.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (app == null || app.getAccountType() != VerificationAccountType.BUSINESS) {
            throw missing();
        }
        return app;
    }

    private boolean activeOwner(VerificationApplication app) {
        User owner = em.find(User.class, app.getUser().getId());
        em.refresh(owner, LockModeType.PESSIMISTIC_READ);
        return owner.isActive() && owner.getRole() == UserRole.BUSINESS_OWNER
                && app.getBusinessProfile().getUser().getId().equals(owner.getId());
    }

    private VerificationDocumentUploadOperation lockOperation(VerificationApplication app, UUID id) {
        var op = em.find(VerificationDocumentUploadOperation.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (op == null || !app.getId().equals(op.getVerificationApplication().getId())) {
            throw missing();
        }
        var request = new DocumentUploadRequest(app.getId(), op.getDocumentType(), op.getIdempotencyKey(),
                id(op.getReplacesDocument()));
        if (!request.fingerprint(app.getUser().getId(), app.getBusinessProfile().getId(),
                op.getFileName(), op.getSizeBytes(), op.getContentSha256()).equals(op.getRequestFingerprint())) {
            throw new ResourceConflictException("Upload reservation identity mismatch");
        }
        return op;
    }

    private void requireWritable(VerificationApplication app, String type) {
        if (!writable(app, type)) {
            throw new ResourceConflictException("A business draft with a matching checklist item is required");
        }
    }

    private boolean writable(VerificationApplication app, String type) {
        return app.isModifiableDraft() && app.getChecklistVersion() != null
                && items.findAllByChecklistVersionIdOrderByDisplayOrderAsc(app.getChecklistVersion().getId())
                .stream().anyMatch(item -> type.equals(item.getDocumentType()));
    }

    private static UUID id(VerificationDocument document) {
        return document == null ? null : document.getId();
    }

    private static DocumentUploadResult result(VerificationDocumentUploadOperation op) {
        return new DocumentUploadResult(op.getId(), op.getStatus(), id(op.getVerificationDocument()));
    }

    private ResourceNotFoundException missing() {
        return new ResourceNotFoundException("Verification application or operation not found");
    }
}
