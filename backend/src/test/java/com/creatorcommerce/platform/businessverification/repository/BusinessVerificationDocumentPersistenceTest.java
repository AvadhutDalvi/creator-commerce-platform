package com.creatorcommerce.platform.businessverification.repository;

import com.creatorcommerce.platform.businessverification.entity.VerificationApplication;
import com.creatorcommerce.platform.businessverification.entity.VerificationDocument;
import com.creatorcommerce.platform.businessverification.entity.VerificationDocumentUploadOperation;
import com.creatorcommerce.platform.businessverification.enums.VerificationDocumentStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static com.creatorcommerce.platform.businessverification.enums.VerificationUploadOperationStatus.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
class BusinessVerificationDocumentPersistenceTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName("bv_document_persistence").withPassword(UUID.randomUUID().toString());

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("jwt.secret", () -> randomBase64(64));
        properties.add("jwt.expiration-ms", () -> 3600000L);
        properties.add("social.token-encryption-key", () -> randomBase64(32));
    }

    private static String randomBase64(int size) {
        byte[] bytes = new byte[size];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static final String GST = "GST_CERTIFICATE";
    private static final String BUSINESS = "BUSINESS_CERTIFICATE";
    @Autowired private VerificationApplicationRepository applications;
    @Autowired private VerificationDocumentRepository documents;
    @Autowired private VerificationDocumentUploadOperationRepository operations;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transaction;
    private VerificationApplication draft;

    @BeforeEach
    void setup() throws Exception {
        try (var connection = jdbc.getDataSource().getConnection()) {
            assertEquals(POSTGRES.getJdbcUrl(), connection.getMetaData().getURL());
            assertEquals(17, connection.getMetaData().getDatabaseMajorVersion());
        }
        draft = newDraft();
    }

    @Test
    void simultaneousReservationsLeaveExactlyOnePendingOperation() throws Exception {
        var start = new java.util.concurrent.CyclicBarrier(2);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Callable<Boolean> attempt = () -> {
                start.await(10, java.util.concurrent.TimeUnit.SECONDS);
                try {
                    reserve(draft, GST, UUID.randomUUID(), null);
                    return true;
                } catch (DataIntegrityViolationException expected) {
                    return false;
                }
            };
            var first = executor.submit(attempt);
            var second = executor.submit(attempt);
            assertNotEquals(first.get(), second.get());
        }
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM verification_document_upload_operations
                WHERE verification_application_id=? AND status='RESERVED'
                """, Integer.class, draft.getId()));
    }

    @Test
    void completionRequiresMatchingPublishedEvidenceAndTerminalResultsStayFixed() {
        var original = publish(null);
        var replacement = reserve(draft, GST, UUID.randomUUID(), original);
        replacement.recordAttempt(OffsetDateTime.now().plusMinutes(1));
        operations.saveAndFlush(replacement);
        replacement.complete(original);
        assertThrows(DataIntegrityViolationException.class, () -> operations.saveAndFlush(replacement));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                UPDATE verification_document_upload_operations SET status='UPLOADING',
                    completed_at=NULL, verification_document_id=NULL WHERE verification_document_id=?
                """, original.getId()));
        assertEquals(UPLOADING, operations.findById(replacement.getId()).orElseThrow().getStatus());
    }

    private VerificationApplication newDraft() {
        UUID id = jdbc.queryForObject("""
                WITH owner AS (
                    INSERT INTO users (full_name,email,password_hash,role)
                    VALUES ('Fixture',?,'unused','BUSINESS_OWNER') RETURNING id
                ), profile AS (
                    INSERT INTO business_profiles (user_id,business_name) SELECT id,'Fixture' FROM owner RETURNING *
                )
                INSERT INTO verification_applications (user_id,business_profile_id,account_type,status,checklist_version_id)
                SELECT user_id,profile.id,'BUSINESS','DRAFT',v.id FROM profile,verification_checklist_versions v
                WHERE v.status='ACTIVE' RETURNING id
                """, UUID.class, UUID.randomUUID() + "@example.test");
        return applications.findById(id).orElseThrow();
    }

    private VerificationDocumentUploadOperation reserve(VerificationApplication parent, String type, UUID key,
                                                          VerificationDocument previous) {
        return operations.saveAndFlush(new VerificationDocumentUploadOperation(parent, type, key,
                "f".repeat(64), "fixture.pdf", 1200, "a".repeat(64), "fixture/" + UUID.randomUUID(), previous));
    }

    private VerificationDocument publish(VerificationDocument previous) {
        var op = reserve(draft, GST, UUID.randomUUID(), previous);
        op.recordAttempt(OffsetDateTime.now().plusMinutes(1));
        operations.saveAndFlush(op);
        return transaction.execute(status -> {
            if (previous != null) {
                var current = documents.findById(previous.getId()).orElseThrow();
                current.markReplaced();
                documents.flush();
            }
            var document = documents.saveAndFlush(VerificationDocument.stored(op, UUID.randomUUID().toString()));
            op.complete(document);
            operations.saveAndFlush(op);
            return document;
        });
    }

    @Test
    void replacementKeepsBothVersionsButOnlyCountsCurrentEvidence() {
        var original = publish(null);
        var successor = publish(original);
        var previous = documents.findById(original.getId()).orElseThrow();
        assertEquals(VerificationDocumentStatus.REPLACED, previous.getDocumentStatus());
        assertNotNull(previous.getReplacedAt());
        var current = documents.findActive(draft.getId(), GST).orElseThrow();
        assertEquals(successor.getId(), current.getId());
        assertEquals(previous.getId(), current.getReplacesDocument().getId());
        assertEquals("CLOUDINARY", current.getStorageProvider());
        assertEquals("image", current.getResourceType());
        assertEquals("authenticated", current.getDeliveryType());
        assertEquals("application/pdf", current.getContentType());
        assertEquals("a".repeat(64), current.getContentSha256());
        assertEquals(1, documents.countByVerificationApplicationId(draft.getId()));
        assertEquals(1L, documents.countByVerificationApplicationIds(List.of(draft.getId())).getFirst()[1]);
        assertEquals(2, jdbc.queryForObject("""
                SELECT count(*) FROM verification_document_upload_operations
                WHERE verification_application_id=? AND status='COMPLETED' AND completed_at IS NOT NULL
                """, Integer.class, draft.getId()));
    }

    @Test
    void requestKeysAreScopedToApplicationAndOnePendingOperationPerType() {
        UUID key = UUID.randomUUID();
        var op = reserve(draft, GST, key, null);
        assertThrows(DataIntegrityViolationException.class, () -> reserve(draft, BUSINESS, key, null));
        assertThrows(DataIntegrityViolationException.class, () -> reserve(draft, GST, UUID.randomUUID(), null));
        assertNotEquals(op.getId(), reserve(newDraft(), GST, key, null).getId());
        op.fail("PROVIDER", "DECLINED");
        operations.saveAndFlush(op);
        assertThrows(DataIntegrityViolationException.class, () -> reserve(draft, GST, key, null));
        assertEquals(RESERVED, reserve(draft, GST, UUID.randomUUID(), null).getStatus());
    }

    @Test
    void uncertainOperationSurvivesReloadAndCanRecordCleanupAfterDraftCloses() {
        var op = reserve(draft, GST, UUID.randomUUID(), null);
        var retry = OffsetDateTime.now().plusMinutes(5);
        op.recordAttempt(retry);
        operations.saveAndFlush(op);
        op.requireReconciliation("NETWORK", "TIMEOUT", retry);
        operations.saveAndFlush(op);
        var pending = operations.findByVerificationApplicationIdAndIdempotencyKey(
                draft.getId(), op.getIdempotencyKey()).orElseThrow();
        assertEquals(RECONCILIATION_REQUIRED, pending.getStatus());
        assertEquals(op.getObjectKey(), pending.getObjectKey());
        assertEquals(1, pending.getAttemptCount());
        assertNotNull(pending.getNextAttemptAt());
        assertEquals("TIMEOUT", pending.getFailureCode());
        jdbc.update("UPDATE verification_applications SET status='PENDING',submitted_at=now() WHERE id=?", draft.getId());
        assertThrows(DataIntegrityViolationException.class, () -> reserve(draft, BUSINESS, UUID.randomUUID(), null));
        pending.requireCleanup("orphan", "LIFECYCLE", "DRAFT_CLOSED", retry);
        operations.saveAndFlush(pending);
        pending.markCleanedUp();
        operations.saveAndFlush(pending);
        assertEquals(CLEANED_UP, operations.findById(pending.getId()).orElseThrow().getStatus());
        assertEquals(0, documents.countByVerificationApplicationId(draft.getId()));
    }

    @Test
    void invalidReplacementScopeRollsBackBothChanges() {
        var original = publish(null);
        var other = newDraft();
        for (var parent : List.of(draft, other)) {
            String type = parent == draft ? BUSINESS : GST;
            assertThrows(DataIntegrityViolationException.class, () -> transaction.executeWithoutResult(status -> {
                jdbc.update("UPDATE verification_documents SET document_status='REPLACED',replaced_at=now() WHERE id=?",
                        original.getId());
                jdbc.update("""
                        INSERT INTO verification_documents (verification_application_id, document_type, file_name,
                            object_key, content_type, size_bytes, document_status, storage_provider, provider_asset_id,
                            resource_type, delivery_type, content_sha256, replaces_document_id)
                        VALUES (?,?,'file.pdf',gen_random_uuid()::text,'application/pdf',1,'ACTIVE','CLOUDINARY',
                            gen_random_uuid()::text,'image','authenticated',repeat('a',64),?)
                        """, parent.getId(), type, original.getId());
            }));
            assertEquals(original.getId(), documents.findActive(draft.getId(), GST).orElseThrow().getId());
        }
        assertThrows(DataIntegrityViolationException.class,
                () -> reserve(other, GST, UUID.randomUUID(), original));
    }

    @Test
    void failedPublicationLeavesOriginalActiveAndReservationRecoverable() {
        var original = publish(null);
        var op = reserve(draft, GST, UUID.randomUUID(), original);
        op.recordAttempt(OffsetDateTime.now().plusMinutes(1));
        operations.saveAndFlush(op);
        assertThrows(DataIntegrityViolationException.class, () -> transaction.executeWithoutResult(status -> {
            var current = documents.findById(original.getId()).orElseThrow();
            current.markReplaced();
            documents.flush();
            documents.saveAndFlush(VerificationDocument.stored(op, original.getProviderAssetId()));
        }));
        assertEquals(UPLOADING, operations.findById(op.getId()).orElseThrow().getStatus());
        assertEquals(original.getId(), documents.findActive(draft.getId(), GST).orElseThrow().getId());
    }
}
