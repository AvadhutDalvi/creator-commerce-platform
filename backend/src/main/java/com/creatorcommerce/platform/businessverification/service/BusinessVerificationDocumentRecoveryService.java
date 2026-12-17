package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.businessverification.repository.VerificationDocumentUploadOperationRepository;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageException;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.util.UUID;

@Service
@EnableScheduling
@ConditionalOnProperty(name = "business-verification.documents.enabled", havingValue = "true")
@Transactional(propagation = Propagation.NEVER)
public class BusinessVerificationDocumentRecoveryService {
    private static final Logger log = LoggerFactory.getLogger(BusinessVerificationDocumentRecoveryService.class);
    private final DocumentUploadTransactions transactions;
    private final VerificationDocumentUploadOperationRepository operations;
    private final DocumentStorageService storage;

    BusinessVerificationDocumentRecoveryService(DocumentUploadTransactions transactions,
                                                VerificationDocumentUploadOperationRepository operations,
                                                DocumentStorageService storage) {
        this.transactions = transactions;
        this.operations = operations;
        this.storage = storage;
    }

    @Scheduled(initialDelay = 60000, fixedDelay = 60000)
    public void reconcileDue() {
        for (UUID id : operations.dueIds()) {
            try {
                reconcile(id);
            } catch (RuntimeException failure) {
                log.warn("Document reconciliation deferred for operation {}", id);
            }
        }
    }

    void reconcile(UUID operationId) {
        var claim = transactions.recover(operationId);
        if (claim == null) {
            return;
        }
        try {
            var found = storage.inspect(claim.objectKey());
            if (found.isEmpty()) {
                if (claim.cleanup()) {
                    transactions.removed(claim);
                } else {
                    // An earlier upload could still arrive. Never redispatch or free this slot on a single miss.
                    transactions.recordFailure(claim, "ASSET_UNCONFIRMED", false);
                }
                return;
            }
            var asset = found.get();
            if (!claim.matches(asset)) {
                transactions.recordFailure(claim, "ASSET_MISMATCH", false);
                return;
            }
            // B3 verifies length and SHA-256 before returning the authenticated original stream.
            try (var original = storage.openOriginal(asset, claim.digest())) {
                if (original == null) {
                    throw new IOException();
                }
            }
            if (!claim.cleanup()) {
                transactions.publish(claim, asset);
            } else if (transactions.mayRemove(claim, asset)) {
                storage.delete(asset);
                transactions.removed(claim);
            } else {
                transactions.recordFailure(claim, "ASSET_REFERENCED", false);
            }
        } catch (DocumentStorageException failure) {
            transactions.recordFailure(claim, failure.reason().name(), false);
        } catch (IOException failure) {
            transactions.recordFailure(claim, "ORIGINAL_UNCONFIRMED", false);
        }
    }
}
