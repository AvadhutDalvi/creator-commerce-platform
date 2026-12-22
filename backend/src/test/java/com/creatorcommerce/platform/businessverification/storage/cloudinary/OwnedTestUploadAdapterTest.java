package com.creatorcommerce.platform.businessverification.storage.cloudinary;

import com.cloudinary.Api;
import com.cloudinary.Cloudinary;
import com.cloudinary.Uploader;
import com.cloudinary.api.ApiResponse;
import com.cloudinary.api.exceptions.NotFound;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageException;
import com.creatorcommerce.platform.businessverification.validation.ValidatedPdf;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static com.creatorcommerce.platform.businessverification.storage.DocumentStorageException.Reason.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real helper and adapter, no Spring or provider transport. Gap cases describe current limits. */
@SuppressWarnings({"unchecked", "rawtypes"})
class OwnedTestUploadAdapterTest {
    private static final String ORIGINAL = "fixture_original";
    private static final String OTHER = "fixture_other";
    private final Cloudinary sdk = mock(Cloudinary.class);
    private final Uploader uploader = mock(Uploader.class);
    private final Api api = mock(Api.class);
    private final HttpClient http = mock(HttpClient.class);
    private final CloudinaryDocumentStorageService storage =
            new CloudinaryDocumentStorageService(sdk, http, "fixture", 60, 20);
    private final ValidatedPdf pdf = mock(ValidatedPdf.class);
    private final byte[] payload = {1, 2, 3};
    private String key;

    @BeforeEach
    void setup() throws Exception {
        when(pdf.sizeBytes()).thenReturn(payload.length);
        when(pdf.copyBytes()).thenReturn(payload.clone());
        when(sdk.uploader()).thenReturn(uploader);
        when(sdk.api()).thenReturn(api);
        // Only the preflight lookup is absent until a scenario supplies its inspection sequence.
        when(api.resource(anyString(), anyMap())).thenThrow(new NotFound("absent"));
        uploadResponse(Map.of());
    }

    private Map<String, Object> fields(String id) {
        return new HashMap<>(Map.of("asset_id", id, "public_id", key, "type", "authenticated",
                "resource_type", "image", "format", "pdf", "bytes", payload.length));
    }

    private void uploadResponse(Map<String, Object> overrides) throws Exception {
        doAnswer(call -> {
            Map options = call.getArgument(1);
            key = (String) options.get("public_id");
            assertTrue(key.startsWith("bv3test"));
            assertEquals(false, options.get("overwrite"));
            assertEquals("authenticated", options.get("type"));
            assertEquals("image", options.get("resource_type"));
            assertEquals(List.of("pdf"), options.get("allowed_formats"));
            var response = fields(ORIGINAL);
            response.putAll(overrides);
            return response;
        }).when(uploader).upload(any(byte[].class), anyMap());
    }

    private ApiResponse inspection(String id) {
        var response = mock(ApiResponse.class);
        var values = fields(id);
        when(response.get(any())).thenAnswer(call -> values.get(call.getArgument(0)));
        return response;
    }

    private void noDelete() throws Exception {
        verify(api, never()).deleteResourcesByAssetIds(any(), anyMap());
    }

    private void onlyOriginal() throws Exception {
        verify(api).deleteResourcesByAssetIds(eq(List.of(ORIGINAL)), anyMap());
        verify(api, times(1)).deleteResourcesByAssetIds(any(), anyMap());
    }

    @Test
    void realReceiptFlowsThroughAdapterAndIdempotentCleanup() throws Exception {
        var owned = OwnedTestUpload.create(storage, pdf);
        var current = inspection(ORIGINAL);
        doReturn(current, current).doThrow(new NotFound("absent")).when(api).resource(eq(key), anyMap());
        try (owned) {
            assertEquals(ORIGINAL, owned.receipt().assetId());
            assertEquals(key, owned.receipt().objectKey());
            assertEquals(payload.length, owned.receipt().sizeBytes());
        }
        onlyOriginal();
        verify(api, times(7)).resource(eq(key), argThat(options ->
                "image".equals(options.get("resource_type")) && "authenticated".equals(options.get("type"))));
        verifyNoInteractions(http);
    }

    @Test
    void booleanExistingResponseCannotCreateHandle() throws Exception {
        uploadResponse(Map.of("existing", true));
        var error = assertThrows(DocumentStorageException.class, () -> OwnedTestUpload.create(storage, pdf));
        assertEquals(CONFLICT, error.reason());
        noDelete();
    }

    @Test
    void gapNonBooleanExistingMarkersReachReceiptCreation() throws Exception {
        // Hypothetical response shapes, not assertions about live SDK behavior.
        for (Object marker : List.of("true", 1, List.of(true))) {
            uploadResponse(Map.of("existing", marker));
            var owned = OwnedTestUpload.create(storage, pdf);
            assertEquals(ORIGINAL, owned.receipt().assetId());
            var current = inspection(ORIGINAL);
            doReturn(current, current).doThrow(new NotFound("absent")).when(api).resource(eq(key), anyMap());
            owned.close();
        }
        verify(api, times(3)).deleteResourcesByAssetIds(eq(List.of(ORIGINAL)), anyMap());
    }

    @ParameterizedTest
    @ValueSource(strings = {"public_id", "asset_id", "type", "resource_type", "format", "bytes"})
    void malformedReceiptNeverRegistersCleanup(String field) throws Exception {
        uploadResponse(Map.of(field, field.equals("bytes") ? 99 : "invalid:field"));
        var error = assertThrows(DocumentStorageException.class, () -> OwnedTestUpload.create(storage, pdf));
        assertEquals(field.equals("bytes") ? INTEGRITY_FAILURE : INVALID_METADATA, error.reason());
        noDelete();
    }

    @Test
    void lostUploadResponseLeavesNoCleanupHandle() throws Exception {
        doThrow(new SocketTimeoutException()).when(uploader).upload(any(byte[].class), anyMap());
        var failure = assertThrows(DocumentStorageException.class, () -> OwnedTestUpload.create(storage, pdf));
        assertEquals(TIMEOUT, failure.reason());
        verify(api).resource(anyString(), anyMap());
        noDelete();
    }

    @Test
    void reassignmentBetweenHelperAndAdapterIsRejected() throws Exception {
        var owned = OwnedTestUpload.create(storage, pdf);
        doReturn(inspection(ORIGINAL), inspection(OTHER)).when(api).resource(eq(key), anyMap());
        assertEquals(CONFLICT, assertThrows(DocumentStorageException.class, owned::close).reason());
        noDelete();
    }

    @Test
    void reassignmentAfterFinalLookupCannotRetargetDelete() throws Exception {
        var owned = OwnedTestUpload.create(storage, pdf);
        var current = inspection(ORIGINAL);
        var other = inspection(OTHER);
        var occupant = new AtomicReference<>(current);
        doAnswer(inv -> occupant.get()).when(api).resource(eq(key), anyMap());
        doAnswer(inv -> {
            occupant.set(other); // Original moved and the public ID was reused before provider dispatch.
            assertEquals(List.of(ORIGINAL), inv.getArgument(0));
            return null;
        }).when(api).deleteResourcesByAssetIds(any(), anyMap());
        assertEquals(UNAVAILABLE, assertThrows(DocumentStorageException.class, owned::close).reason());
        onlyOriginal();
        assertSame(other, occupant.get());
    }

    @Test
    void replacementDuringPostDeleteVerificationIsNotAdopted() throws Exception {
        var owned = OwnedTestUpload.create(storage, pdf);
        var current = inspection(ORIGINAL);
        var other = inspection(OTHER);
        doReturn(current, current).doThrow(new NotFound("absent")).doReturn(other)
                .when(api).resource(eq(key), anyMap());
        assertThrows(AssertionError.class, owned::close);
        onlyOriginal();
    }

    @Test
    void gapRenameBeforeCleanupLooksLikeAbsence() throws Exception {
        var owned = OwnedTestUpload.create(storage, pdf);
        // Original now has another public ID. The old lookup continues to report NotFound.
        owned.close();
        verify(api, times(2)).resource(eq(key), anyMap());
        noDelete();
    }

    @Test
    void gapSameSizeContentChangeIsInvisibleToMetadataEquality() throws Exception {
        var owned = OwnedTestUpload.create(storage, pdf);
        byte[] changed = {3, 2, 1};
        assertFalse(java.util.Arrays.equals(payload, changed));
        var current = inspection(ORIGINAL);
        when(current.get("bytes")).thenReturn(changed.length);
        when(current.get("version")).thenReturn(2);
        doReturn(current, current).doThrow(new NotFound("absent")).when(api).resource(eq(key), anyMap());
        owned.close();
        onlyOriginal();
        verifyNoInteractions(http);
    }

    @Test
    void gapConcurrentSameIdentityMutationAfterLastCheckStillAllowsDelete() throws Exception {
        var owned = OwnedTestUpload.create(storage, pdf);
        var current = inspection(ORIGINAL);
        doReturn(current, current).doThrow(new NotFound("absent")).when(api).resource(eq(key), anyMap());
        var dispatch = new CountDownLatch(1);
        var changed = new CountDownLatch(1);
        var bytes = new AtomicReference<>(payload);
        doAnswer(inv -> {
            dispatch.countDown();
            assertTrue(changed.await(5, TimeUnit.SECONDS));
            assertFalse(java.util.Arrays.equals(payload, bytes.get()));
            assertEquals(payload.length, bytes.get().length);
            Map options = inv.getArgument(1);
            assertEquals(java.util.Set.of("invalidate", "timeout", "connect_timeout", "connection_request_timeout"),
                    options.keySet());
            return null;
        }).when(api).deleteResourcesByAssetIds(any(), anyMap());
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var cleanup = pool.submit(owned::close);
            try {
                assertTrue(dispatch.await(5, TimeUnit.SECONDS));
                bytes.set(new byte[] {3, 2, 1});
            } finally {
                changed.countDown();
            }
            cleanup.get(10, TimeUnit.SECONDS);
        }
        onlyOriginal();
    }

    private ApiResponse partialResponse() {
        // Adversarial sample, not a claim about the provider's response schema.
        var response = mock(ApiResponse.class);
        when(response.get("partial")).thenReturn(true);
        when(response.get("deleted")).thenReturn(Map.of(ORIGINAL, "failed"));
        return response;
    }

    @Test
    void partialDeletionWithVisibleAssetFailsWithoutAnotherDelete() throws Exception {
        var owned = OwnedTestUpload.create(storage, pdf);
        var current = inspection(ORIGINAL);
        var partial = partialResponse();
        doReturn(current).when(api).resource(eq(key), anyMap());
        doReturn(partial).when(api).deleteResourcesByAssetIds(any(), anyMap());
        assertEquals(UNAVAILABLE, assertThrows(DocumentStorageException.class, owned::close).reason());
        onlyOriginal();
    }

    @Test
    void gapPartialDeletionWithMissingPublicIdLooksSuccessful() throws Exception {
        var owned = OwnedTestUpload.create(storage, pdf);
        var current = inspection(ORIGINAL);
        var partial = partialResponse();
        doReturn(current, current).doThrow(new NotFound("absent")).when(api).resource(eq(key), anyMap());
        doReturn(partial).when(api).deleteResourcesByAssetIds(any(), anyMap());
        owned.close();
        onlyOriginal();
        verifyNoInteractions(partial);
    }

    @Test
    void deleteTimeoutNeverRetriesOrAdoptsAnotherAsset() throws Exception {
        var owned = OwnedTestUpload.create(storage, pdf);
        doReturn(inspection(ORIGINAL)).when(api).resource(eq(key), anyMap());
        doThrow(new SocketTimeoutException()).when(api).deleteResourcesByAssetIds(any(), anyMap());
        assertEquals(TIMEOUT, assertThrows(DocumentStorageException.class, owned::close).reason());
        onlyOriginal();
    }

    @Test
    void inspectionTimeoutPreventsDeletion() throws Exception {
        var owned = OwnedTestUpload.create(storage, pdf);
        doThrow(new SocketTimeoutException()).when(api).resource(eq(key), anyMap());
        assertEquals(TIMEOUT, assertThrows(DocumentStorageException.class, owned::close).reason());
        noDelete();
    }

    @Test
    void cleanupFailureIsSuppressedOnPrimaryFailure() throws Exception {
        var owned = OwnedTestUpload.create(storage, pdf);
        doReturn(inspection(ORIGINAL)).when(api).resource(eq(key), anyMap());
        doThrow(new SocketTimeoutException()).when(api).deleteResourcesByAssetIds(any(), anyMap());
        var primary = new AssertionError("synthetic assertion");
        var failure = assertThrows(AssertionError.class, () -> {
            try (owned) {
                throw primary;
            }
        });
        assertSame(primary, failure);
        assertEquals(1, failure.getSuppressed().length);
        assertEquals(TIMEOUT, assertInstanceOf(DocumentStorageException.class, failure.getSuppressed()[0]).reason());
        onlyOriginal();
    }
}
