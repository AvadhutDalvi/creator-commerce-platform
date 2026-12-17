package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.businessverification.dto.DocumentUploadResult;
import com.creatorcommerce.platform.businessverification.entity.VerificationApplication;
import com.creatorcommerce.platform.businessverification.entity.VerificationDocumentUploadOperation;
import com.creatorcommerce.platform.businessverification.enums.VerificationDocumentStatus;
import com.creatorcommerce.platform.businessverification.repository.VerificationApplicationRepository;
import com.creatorcommerce.platform.businessverification.repository.VerificationDocumentRepository;
import com.creatorcommerce.platform.businessverification.repository.VerificationDocumentUploadOperationRepository;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageException;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageService;
import com.creatorcommerce.platform.businessverification.storage.StoredDocumentMetadata;
import com.creatorcommerce.platform.businessverification.validation.PdfFixture;
import com.creatorcommerce.platform.businessverification.validation.ValidatedPdf;
import com.creatorcommerce.platform.businessverification.validation.VerificationDocumentValidator;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import java.io.ByteArrayInputStream;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static com.creatorcommerce.platform.businessverification.enums.VerificationUploadOperationStatus.*;
import static com.creatorcommerce.platform.businessverification.storage.DocumentStorageException.Reason.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = "business-verification.documents.enabled=true")
@Testcontainers(disabledWithoutDocker = true)
class BusinessVerificationDocumentUploadTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName("bv_upload").withPassword(UUID.randomUUID().toString());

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
    @Autowired private BusinessVerificationDocumentService service;
    @Autowired private BusinessVerificationDocumentRecoveryService recovery;
    @Autowired private DocumentUploadTransactions transactions;
    @Autowired private VerificationDocumentValidator validator;
    @MockitoBean private DocumentStorageService storage;
    private byte[] bytes;
    private final UUID key = UUID.randomUUID();
    private VerificationApplication draft;

    @BeforeEach
    void setup() throws Exception {
        try (var connection = jdbc.getDataSource().getConnection()) {
            assertEquals(POSTGRES.getJdbcUrl(), connection.getMetaData().getURL());
            assertEquals(17, connection.getMetaData().getDatabaseMajorVersion());
        }
        draft = newDraft();
        login(draft);
        bytes = PdfFixture.synthetic(null);
        when(storage.upload(anyString(), any())).thenAnswer(inv -> asset(inv.getArgument(0)));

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


    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void login(VerificationApplication app) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                app.getUser().getId().toString(), null, List.of()));
    }

    private StoredDocumentMetadata asset(String objectKey) {
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        return new StoredDocumentMetadata("CLOUDINARY", UUID.randomUUID().toString(), objectKey,
                "image", "authenticated", "pdf", bytes.length);
    }

    private DocumentUploadResult send(UUID requestKey, UUID previous) {
        return service.upload(draft.getId(), GST, requestKey, previous,
                "fixture.pdf", "application/pdf", new ByteArrayInputStream(bytes));
    }

    private void due(UUID id) {
        jdbc.update("""
                UPDATE verification_document_upload_operations
                SET locked_until=now()-interval '1 second', next_attempt_at=now()-interval '1 second' WHERE id=?
                """, id);
    }

    private void closeDraft() {
        jdbc.update("UPDATE verification_applications SET status='PENDING',submitted_at=now() WHERE id=?", draft.getId());
    }

    @Test
    void replayDoesNotRepublishAndReplacementPreservesHistory() {
        var first = send(key, null);
        assertEquals(COMPLETED, first.status());
        assertEquals(first, send(key, null));
        assertThrows(ResourceConflictException.class, () -> send(key, first.documentId()));
        assertThrows(ResourceConflictException.class, () -> service.upload(draft.getId(), BUSINESS, key, null,
                "fixture.pdf", "application/pdf", new ByteArrayInputStream(bytes)));
        var next = send(UUID.randomUUID(), first.documentId());
        assertEquals(COMPLETED, next.status());
        assertEquals(first, send(key, null));
        assertEquals(VerificationDocumentStatus.REPLACED,
                documents.findById(first.documentId()).orElseThrow().getDocumentStatus());
        assertEquals(next.documentId(), documents.findActive(draft.getId(), GST).orElseThrow().getId());
        verify(storage, times(2)).upload(anyString(), any());
    }

    @Test
    void rejectsUnauthorizedClosedOrInvalidRequestsBeforeReservation() {
        login(newDraft());
        assertThrows(ResourceNotFoundException.class, () -> send(key, null));
        login(draft);
        for (var invalid : List.of(new byte[0], new byte[5242881], "%PDF-1.7 invalid %%EOF".getBytes())) {
            bytes = invalid;
            assertThrows(IllegalArgumentException.class, () -> send(key, null));
        }
        closeDraft();
        assertThrows(ResourceConflictException.class, () -> send(key, null));
        assertTrue(operations.findByVerificationApplicationIdAndIdempotencyKey(draft.getId(), key).isEmpty());
        verifyNoInteractions(storage);
    }

    @Test
    void rejectionDuringReplacementKeepsCurrentAndRequiresNewKey() {
        var first = send(key, null);
        UUID retry = UUID.randomUUID();
        doThrow(new DocumentStorageException(REJECTED)).when(storage).upload(anyString(), any());
        var rejected = send(retry, first.documentId());
        assertEquals(FAILED, rejected.status());
        assertEquals(rejected, send(retry, first.documentId()));
        assertEquals(first.documentId(), documents.findActive(draft.getId(), GST).orElseThrow().getId());
        verify(storage, times(2)).upload(anyString(), any());
        verify(storage, never()).delete(any());
    }

    @Test
    void sameAndDifferentKeyRacesDoNotDispatchDuplicates() throws Exception {
        race(null);
    }

    @Test
    void concurrentReplacementHasOneWinner() throws Exception {
        var original = send(key, null);
        race(original.documentId());
        assertEquals(VerificationDocumentStatus.REPLACED,
                documents.findById(original.documentId()).orElseThrow().getDocumentStatus());
    }

    private void race(UUID target) throws Exception {
        UUID idempotency = UUID.randomUUID();
        var started = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        doAnswer(inv -> {
            started.countDown();
            assertTrue(finish.await(35, TimeUnit.SECONDS));
            return asset(inv.getArgument(0));
        }).when(storage).upload(anyString(), any());
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var worker = pool.submit(() -> {
                login(draft);
                try {
                    return send(idempotency, target);
                } finally {
                    clear();
                }
            });
            try {
                assertTrue(started.await(15, TimeUnit.SECONDS));
                assertEquals(UPLOADING, send(idempotency, target).status());
                assertThrows(ResourceConflictException.class, () -> send(UUID.randomUUID(), target));
            } finally {
                finish.countDown();
            }
            var result = worker.get(15, TimeUnit.SECONDS);
            assertEquals(COMPLETED, result.status());
            assertEquals(result.documentId(), documents.findActive(draft.getId(), GST).orElseThrow().getId());
            verify(storage, times(target == null ? 1 : 2)).upload(anyString(), any());
        }
    }

    @Test
    void lifecycleChangeDuringTransferLeavesOnlyNewAssetEligibleForCleanup() {
        var original = send(key, null);
        var uploaded = new java.util.concurrent.atomic.AtomicReference<StoredDocumentMetadata>();
        doAnswer(inv -> {
            closeDraft();
            uploaded.set(asset(inv.getArgument(0)));
            return uploaded.get();
        }).when(storage).upload(anyString(), any());
        var pending = send(UUID.randomUUID(), original.documentId());
        assertEquals(CLEANUP_PENDING, pending.status());
        var asset = uploaded.get();
        when(storage.inspect(asset.objectKey())).thenReturn(Optional.of(asset));
        when(storage.openOriginal(eq(asset), anyString())).thenReturn(new ByteArrayInputStream(bytes));
        doThrow(new DocumentStorageException(TIMEOUT)).doNothing().when(storage).delete(asset);
        recovery.reconcile(pending.operationId());
        assertEquals(CLEANUP_PENDING, operations.findById(pending.operationId()).orElseThrow().getStatus());
        due(pending.operationId());
        recovery.reconcile(pending.operationId());
        verify(storage, times(2)).delete(asset);
        assertEquals(CLEANED_UP, operations.findById(pending.operationId()).orElseThrow().getStatus());
        assertEquals(original.documentId(), documents.findActive(draft.getId(), GST).orElseThrow().getId());
    }

    @Test
    void providerKeyCollisionNeverAdoptsExistingEvidence() {
        doThrow(new DocumentStorageException(CONFLICT)).when(storage).upload(anyString(), any());
        var result = send(key, null);
        assertEquals(FAILED, result.status());
        recovery.reconcile(result.operationId());
        assertEquals(result, send(key, null));
        verify(storage).upload(anyString(), any());
        verifyNoMoreInteractions(storage);
    }

    @Test
    void wrongDigestDuringReconciliationNeverPublishesOrDeletes() {
        doThrow(new DocumentStorageException(TIMEOUT)).when(storage).upload(anyString(), any());
        var result = send(key, null);
        var op = operations.findById(result.operationId()).orElseThrow();
        var found = asset(op.getObjectKey());
        when(storage.inspect(op.getObjectKey())).thenReturn(Optional.of(found));
        when(storage.openOriginal(found, op.getContentSha256())).thenThrow(new DocumentStorageException(INTEGRITY_FAILURE));
        due(op.getId());
        recovery.reconcile(op.getId());
        verify(storage).openOriginal(found, op.getContentSha256());
        assertEquals(RECONCILIATION_REQUIRED, operations.findById(op.getId()).orElseThrow().getStatus());
        assertTrue(documents.findActive(draft.getId(), GST).isEmpty());
        verify(storage, never()).delete(any());
    }

    @Test
    void staleDispatchFencesTheOriginalWorker() {
        ValidatedPdf pdf = validator.validate("fixture.pdf", "application/pdf", new ByteArrayInputStream(bytes));
        var reservation = transactions.reserve(new DocumentUploadRequest(draft.getId(), GST, key, null), pdf);
        var claim = reservation.claim();
        due(claim.operation());
        var found = asset(claim.objectKey());
        when(storage.inspect(claim.objectKey())).thenReturn(Optional.of(found));
        when(storage.openOriginal(found, pdf.sha256())).thenReturn(new ByteArrayInputStream(bytes));
        recovery.reconcileDue();
        var late = transactions.publish(claim, found);
        assertEquals(COMPLETED, late.status());
        assertEquals(late, send(key, null));
        assertEquals(1L, documents.countByVerificationApplicationId(draft.getId()));
        verify(storage, never()).upload(anyString(), any());
    }

    @Test
    void timeoutAndConcurrentRecoveryNeverRedispatch() throws Exception {
        doThrow(new DocumentStorageException(TIMEOUT)).when(storage).upload(anyString(), any());
        var pending = send(key, null);
        assertEquals(RECONCILIATION_REQUIRED, pending.status());
        var op = operations.findById(pending.operationId()).orElseThrow();
        due(op.getId());
        recovery.reconcile(op.getId());
        assertEquals(RECONCILIATION_REQUIRED, operations.findById(op.getId()).orElseThrow().getStatus());
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var asset = asset(op.getObjectKey());
        when(storage.inspect(op.getObjectKey())).thenAnswer(inv -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            entered.countDown();
            assertTrue(release.await(20, TimeUnit.SECONDS));
            return Optional.of(asset);
        });
        when(storage.openOriginal(asset, op.getContentSha256())).thenReturn(new ByteArrayInputStream(bytes));
        due(op.getId());
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var worker = pool.submit(() -> recovery.reconcile(op.getId()));
            try {
                assertTrue(entered.await(10, TimeUnit.SECONDS));
                assertEquals(pending, send(key, null));
                recovery.reconcile(op.getId());
            } finally {
                release.countDown();
            }
            worker.get(10, TimeUnit.SECONDS);
        }
        assertEquals(COMPLETED, send(key, null).status());
        verify(storage).upload(anyString(), any());
        verify(storage).openOriginal(asset, op.getContentSha256());
    }

    @Test
    void reservedWithoutDispatchFailsAndFreshKeyCanProceed() {
        var pdf = validator.validate("fixture.pdf", "application/pdf", new ByteArrayInputStream(bytes));
        var request = new DocumentUploadRequest(draft.getId(), GST, key, null);
        var fingerprint = request.fingerprint(draft.getUser().getId(), draft.getBusinessProfile().getId(), pdf);
        var op = operations.saveAndFlush(new VerificationDocumentUploadOperation(draft, GST, key, fingerprint,
                pdf.fileName(), pdf.sizeBytes(), pdf.sha256(), "bv_" + UUID.randomUUID(), null));
        assertEquals(RESERVED, op.getStatus());
        recovery.reconcile(op.getId());
        assertEquals(FAILED, send(key, null).status());
        verifyNoInteractions(storage);
        assertEquals(COMPLETED, send(UUID.randomUUID(), null).status());
    }

    @Test
    void unexpectedProviderMetadataStaysPendingWithoutDownloadOrDeletion() {
        doThrow(new DocumentStorageException(TIMEOUT)).when(storage).upload(anyString(), any());
        var pending = send(key, null);
        var op = operations.findById(pending.operationId()).orElseThrow();
        when(storage.inspect(op.getObjectKey())).thenReturn(Optional.of(asset("bv_" + UUID.randomUUID())));
        due(op.getId());
        recovery.reconcile(op.getId());
        assertEquals(RECONCILIATION_REQUIRED, operations.findById(op.getId()).orElseThrow().getStatus());
        verify(storage).inspect(op.getObjectKey());
        verify(storage, never()).openOriginal(any(), anyString());
        verify(storage, never()).delete(any());
        assertTrue(documents.findActive(draft.getId(), GST).isEmpty());
    }

    @Test
    void cleanupProtectsActiveAndHistoricalReferencesAcrossApplications() {
        var pdf = validator.validate("fixture.pdf", "application/pdf", new ByteArrayInputStream(bytes));
        var reservation = transactions.reserve(new DocumentUploadRequest(draft.getId(), GST, key, null), pdf);
        var asset = asset(reservation.claim().objectKey());
        closeDraft();
        var pending = transactions.publish(reservation.claim(), asset);
        assertEquals(CLEANUP_PENDING, pending.status());
        // Simulate independent evidence referencing the asset after cleanup was queued.
        draft = newDraft();
        login(draft);
        var reference = jdbc.queryForObject("""
                INSERT INTO verification_documents(verification_application_id, document_type, file_name,
                    object_key, content_type, size_bytes, document_status, storage_provider, provider_asset_id,
                    resource_type, delivery_type, content_sha256)
                VALUES (?, ?, 'fixture.pdf', ?, 'application/pdf', ?, 'ACTIVE', 'CLOUDINARY', ?,
                    'image', 'authenticated', ?) RETURNING id
                """, UUID.class, draft.getId(), GST, asset.objectKey(), bytes.length, asset.assetId(), pdf.sha256());
        when(storage.inspect(asset.objectKey())).thenReturn(Optional.of(asset));
        when(storage.openOriginal(asset, pdf.sha256())).thenAnswer(inv -> new ByteArrayInputStream(bytes));
        recovery.reconcile(pending.operationId());
        verify(storage, never()).delete(any());
        assertEquals(COMPLETED, send(UUID.randomUUID(), reference).status());
        assertEquals(VerificationDocumentStatus.REPLACED, documents.findById(reference).orElseThrow().getDocumentStatus());
        due(pending.operationId());
        recovery.reconcile(pending.operationId());
        verify(storage, times(2)).openOriginal(asset, pdf.sha256());
        verify(storage, never()).delete(any());
        assertEquals(CLEANUP_PENDING, operations.findById(pending.operationId()).orElseThrow().getStatus());
    }

    @Test
    void postTransferDatabaseFailureRollsBackReplacementThenRecovers() {
        var old = send(key, null);
        UUID second = UUID.randomUUID();
        jdbc.execute("""
                CREATE FUNCTION fail_publication() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'synthetic failure' USING ERRCODE='23514'; END $$;
                CREATE TRIGGER fail_publication BEFORE INSERT ON verification_documents
                FOR EACH ROW EXECUTE FUNCTION fail_publication()
                """);
        DocumentUploadResult result;
        try {
            result = send(second, old.documentId());
        } finally {
            jdbc.execute("DROP TRIGGER fail_publication ON verification_documents; DROP FUNCTION fail_publication()");
        }
        assertEquals(RECONCILIATION_REQUIRED, result.status());
        assertEquals(old.documentId(), documents.findActive(draft.getId(), GST).orElseThrow().getId());
        var op = operations.findById(result.operationId()).orElseThrow();
        var found = asset(op.getObjectKey());
        when(storage.inspect(op.getObjectKey())).thenReturn(Optional.of(found));
        when(storage.openOriginal(found, op.getContentSha256())).thenReturn(new ByteArrayInputStream(bytes));
        due(op.getId());
        recovery.reconcile(op.getId());
        assertEquals(COMPLETED, send(second, old.documentId()).status());
        assertEquals(found.assetId(), documents.findActive(draft.getId(), GST).orElseThrow().getProviderAssetId());
        verify(storage, times(2)).upload(anyString(), any());
        verify(storage, never()).delete(any());
    }
}
