package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.businessverification.repository.AdminVerificationReviewRepository;
import com.creatorcommerce.platform.businessverification.repository.AdminVerificationReviewRepository.Original;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageException;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageService;
import com.creatorcommerce.platform.businessverification.validation.VerificationDocumentValidator;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

import static com.creatorcommerce.platform.businessverification.repository.AdminVerificationReviewRepository.Outcome.*;

@Service
public class AdminVerificationEvidenceService {
    private final BusinessVerificationAdminActorResolver actors;
    private final AdminVerificationReviewRepository reviews;
    private final ObjectProvider<DocumentStorageService> storage;

    public AdminVerificationEvidenceService(BusinessVerificationAdminActorResolver actors,
            AdminVerificationReviewRepository reviews, ObjectProvider<DocumentStorageService> storage) {
        this.actors = actors;
        this.reviews = reviews;
        this.storage = storage;
    }

    // Provider I/O must never hold database locks. Audit writes commit before bytes leave the service.
    @Transactional(propagation = Propagation.NEVER)
    public byte[] retrieve(UUID application, UUID submission, UUID document) {
        UUID admin = actors.requireAdmin();
        var original = reviews.original(application, submission, document).orElse(null);
        if (original == null) {
            reviews.audit(admin, application, submission, document, OUT_OF_SCOPE);
            throw new ResourceNotFoundException("Submitted evidence not found");
        }
        byte[] bytes;
        try {
            bytes = verifiedBytes(original);
        } catch (IOException | RuntimeException | NoSuchAlgorithmException failure) {
            reviews.audit(admin, application, submission, document, UNAVAILABLE);
            throw new DocumentStorageException(DocumentStorageException.Reason.UNAVAILABLE);
        }

        // Recheck authorization and exact membership after a potentially slow private transfer.
        try {
            if (!admin.equals(actors.requireAdmin())) {
                throw new AccessDeniedException("Administrator identity changed");
            }
        } catch (AccessDeniedException revoked) {
            reviews.audit(admin, application, submission, document, ACCESS_REVOKED);
            throw revoked;
        }
        if (reviews.original(application, submission, document).filter(original::equals).isEmpty()) {
            reviews.audit(admin, application, submission, document, OUT_OF_SCOPE);
            throw new ResourceNotFoundException("Submitted evidence not found");
        }
        reviews.audit(admin, application, submission, document, RETRIEVED);
        return bytes;
    }

    private byte[] verifiedBytes(Original original) throws IOException, NoSuchAlgorithmException {
        var metadata = original.metadata();
        var provider = storage.getIfAvailable();
        if (!original.available() || provider == null || metadata.sizeBytes() < 1
                || metadata.sizeBytes() > VerificationDocumentValidator.MAX_BYTES
                || original.digest() == null || !original.digest().matches("[0-9a-f]{64}")) {
            throw new IOException("Submitted PDF unavailable");
        }
        try (var input = provider.openOriginal(metadata, original.digest())) {
            byte[] bytes = input.readNBytes((int) metadata.sizeBytes() + 1);
            if (bytes.length != metadata.sizeBytes() || !MessageDigest.isEqual(
                    MessageDigest.getInstance("SHA-256").digest(bytes), HexFormat.of().parseHex(original.digest()))) {
                throw new IOException("Submitted PDF integrity check failed");
            }
            return bytes;
        }
    }
}
