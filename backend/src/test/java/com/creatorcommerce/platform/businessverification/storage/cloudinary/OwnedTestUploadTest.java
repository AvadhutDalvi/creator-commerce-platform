package com.creatorcommerce.platform.businessverification.storage.cloudinary;

import com.creatorcommerce.platform.businessverification.storage.DocumentStorageException;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageService;
import com.creatorcommerce.platform.businessverification.storage.StoredDocumentMetadata;
import com.creatorcommerce.platform.businessverification.validation.ValidatedPdf;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.creatorcommerce.platform.businessverification.storage.DocumentStorageException.Reason.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OwnedTestUploadTest {
    private final DocumentStorageService storage = mock(DocumentStorageService.class);
    private final ValidatedPdf pdf = mock(ValidatedPdf.class);
    private final ConcurrentHashMap<String, StoredDocumentMetadata> assets = new ConcurrentHashMap<>();

    private StoredDocumentMetadata asset(String key) {
        return new StoredDocumentMetadata("CLOUDINARY", UUID.randomUUID().toString(), key,
                "image", "authenticated", "pdf", 128);
    }

    @BeforeEach
    void mockProvider() {
        when(pdf.sizeBytes()).thenReturn(128);
        when(storage.inspect(anyString())).thenAnswer(inv -> Optional.ofNullable(assets.get(inv.getArgument(0))));
        when(storage.upload(anyString(), same(pdf))).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            var receipt = asset(key);
            assertNull(assets.putIfAbsent(key, receipt));
            return receipt;
        });
        doAnswer(inv -> {
            StoredDocumentMetadata receipt = inv.getArgument(0);
            assets.remove(receipt.objectKey(), receipt);
            return null;
        }).when(storage).delete(any());
    }

    @Test
    void deletesOnlyTheCreationReceiptIncludingIdempotencyCheck() {
        var upload = OwnedTestUpload.create(storage, pdf);
        try (upload) {
            assertEquals(1, assets.size());
        }
        verify(storage, times(2)).delete(same(upload.receipt()));
        assertTrue(assets.isEmpty());
    }

    @Test
    void rejectedBeforeCreationDoesNotCleanUp() {
        doThrow(new DocumentStorageException(REJECTED)).when(storage).upload(anyString(), any());
        assertThrows(DocumentStorageException.class, () -> OwnedTestUpload.create(storage, pdf));
        verify(storage, times(1)).inspect(anyString());
        verify(storage, never()).delete(any());
    }

    @Test
    void occupiedKeyStopsBeforeDispatch() {
        doAnswer(inv -> Optional.of(asset(inv.getArgument(0)))).when(storage).inspect(anyString());
        assertThrows(AssertionError.class, () -> OwnedTestUpload.create(storage, pdf));
        verify(storage, never()).upload(anyString(), any());
        verify(storage, never()).delete(any());
    }

    @Test
    void collisionAfterPreflightLeavesOtherWriterAlone() {
        failAfterWrite(new DocumentStorageException(CONFLICT));
        assertThrows(DocumentStorageException.class, () -> OwnedTestUpload.create(storage, pdf));
        verifyUnclaimed();
    }

    @Test
    void lostUploadResponseNeverAuthorizesDeletion() {
        failAfterWrite(new DocumentStorageException(TIMEOUT));
        assertThrows(DocumentStorageException.class, () -> OwnedTestUpload.create(storage, pdf));
        verifyUnclaimed();
    }

    @Test
    void simulatedTerminationBeforeReceiptRegistrationLeavesAssetForReconciliation() {
        failAfterWrite(new SimulatedTermination());
        assertThrows(SimulatedTermination.class, () -> OwnedTestUpload.create(storage, pdf));
        verifyUnclaimed();
    }

    private static final class SimulatedTermination extends Error {}

    private void failAfterWrite(Throwable failure) {
        doAnswer(inv -> {
            String key = inv.getArgument(0);
            assets.put(key, asset(key));
            throw failure;
        }).when(storage).upload(anyString(), any());
    }

    private void verifyUnclaimed() {
        assertEquals(1, assets.size());
        verify(storage).inspect(anyString()); // Only the preflight lookup.
        verify(storage, never()).delete(any());
    }

    @Test
    void receiptWithoutImmutableIdentityIsRejected() {
        doAnswer(inv -> new StoredDocumentMetadata("CLOUDINARY", null, inv.getArgument(0),
                "image", "authenticated", "pdf", 128)).when(storage).upload(anyString(), any());
        assertThrows(AssertionError.class, () -> OwnedTestUpload.create(storage, pdf));
        verify(storage, never()).delete(any());
    }

    @Test
    void unrelatedAssetUnderReusedKeyIsNeverAdopted() {
        var upload = OwnedTestUpload.create(storage, pdf);
        String key = upload.receipt().objectKey();
        var other = asset(key);
        assets.put(key, other);
        assertThrows(AssertionError.class, upload::close);
        verify(storage, never()).delete(any());
        assertSame(other, assets.get(key));
    }

    @Test
    void concurrentExecutionsKeepIndependentReceipts() throws Exception {
        var barrier = new CyclicBarrier(2);
        Callable<StoredDocumentMetadata> run = () -> {
            try (var upload = OwnedTestUpload.create(storage, pdf)) {
                barrier.await(10, TimeUnit.SECONDS);
                return upload.receipt();
            }
        };
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(run);
            var second = pool.submit(run);
            var a = first.get(15, TimeUnit.SECONDS);
            var b = second.get(15, TimeUnit.SECONDS);
            assertNotEquals(a.objectKey(), b.objectKey());
            assertNotEquals(a.assetId(), b.assetId());
            verify(storage, times(2)).delete(same(a));
            verify(storage, times(2)).delete(same(b));
            assertTrue(assets.isEmpty());
        }
    }

    @Test
    void failedCleanupIsReportedWithoutLookupBasedRetry() {
        var upload = OwnedTestUpload.create(storage, pdf);
        doThrow(new DocumentStorageException(TIMEOUT)).when(storage).delete(any());
        assertThrows(DocumentStorageException.class, upload::close);
        verify(storage).delete(same(upload.receipt()));
        verify(storage, times(1)).delete(any());
        assertEquals(1, assets.size());
    }

    @Test
    void testFailureAfterConfirmationStillCleansUp() {
        var upload = OwnedTestUpload.create(storage, pdf);
        var failure = new AssertionError("synthetic failure");
        assertSame(failure, assertThrows(AssertionError.class, () -> {
            try (upload) {
                throw failure;
            }
        }));
        verify(storage, times(2)).delete(same(upload.receipt()));
        assertTrue(assets.isEmpty());
    }
}
