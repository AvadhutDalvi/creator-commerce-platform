package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.businessverification.dto.DocumentUploadResult;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageException;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageService;
import com.creatorcommerce.platform.businessverification.validation.ValidatedPdf;
import com.creatorcommerce.platform.businessverification.validation.VerificationDocumentValidator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;

import static com.creatorcommerce.platform.businessverification.storage.DocumentStorageException.Reason.CONFLICT;
import static com.creatorcommerce.platform.businessverification.storage.DocumentStorageException.Reason.REJECTED;

@Service
@ConditionalOnProperty(name = "business-verification.documents.enabled", havingValue = "true")
@Transactional(propagation = Propagation.NEVER)
public class BusinessVerificationDocumentService {
    private final DocumentUploadTransactions transactions;
    private final VerificationDocumentValidator validator;
    private final DocumentStorageService storage;

    BusinessVerificationDocumentService(DocumentUploadTransactions transactions,
                                        VerificationDocumentValidator validator, DocumentStorageService storage) {
        this.transactions = transactions;
        this.validator = validator;
        this.storage = storage;
    }

    /** Pass null for an initial upload, the expected current document UUID for a replacement. */
    public DocumentUploadResult upload(UUID applicationId, String type, UUID key, UUID expectedDocumentId,
                                       String filename, String contentType, InputStream input) {
        DocumentUploadRequest request;
        try {
            request = new DocumentUploadRequest(applicationId, type, key, expectedDocumentId);
            transactions.authorize(request);
        } catch (RuntimeException denied) {
            if (input != null) {
                try {
                    input.close();
                } catch (IOException ignored) {
                    // Preserve the authorization error without disclosing stream details.
                }
            }
            throw denied;
        }
        ValidatedPdf pdf = validator.validate(filename, contentType, input);
        var reservation = transactions.reserve(request, pdf);
        var claim = reservation.claim();
        if (claim == null) {
            return reservation.result();
        }
        try {
            var asset = storage.upload(claim.objectKey(), pdf);
            return transactions.publish(claim, asset);
        } catch (DocumentStorageException failure) {
            // A pre-existing provider key was never ours to publish or delete.
            return record(reservation, failure.reason().name(),
                    failure.reason() == REJECTED || failure.reason() == CONFLICT);
        } catch (DataAccessException | TransactionException failure) {
            // A lost commit acknowledgement can mean success. Re-read before changing state.
            return record(reservation, "PUBLICATION_UNCERTAIN", false);
        }
    }

    private DocumentUploadResult record(DocumentUploadTransactions.Reservation reservation, String code,
                                        boolean definitive) {
        try {
            return transactions.recordFailure(reservation.claim(), code, definitive);
        } catch (DataAccessException | TransactionException unavailable) {
            // The committed lease remains discoverable even if the database is temporarily offline.
            return reservation.result();
        }
    }
}
