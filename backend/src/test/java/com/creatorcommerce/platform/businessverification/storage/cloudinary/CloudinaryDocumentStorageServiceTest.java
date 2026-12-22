package com.creatorcommerce.platform.businessverification.storage.cloudinary;

import com.cloudinary.Api;
import com.cloudinary.Cloudinary;
import com.cloudinary.Uploader;
import com.cloudinary.api.ApiResponse;
import com.cloudinary.api.exceptions.NotFound;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageException;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageService;
import com.creatorcommerce.platform.businessverification.storage.StoredDocumentMetadata;
import com.creatorcommerce.platform.businessverification.validation.PdfFixture;
import com.creatorcommerce.platform.businessverification.validation.ValidatedPdf;
import com.creatorcommerce.platform.businessverification.validation.VerificationDocumentValidator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static com.creatorcommerce.platform.businessverification.storage.DocumentStorageException.Reason.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SuppressWarnings({"rawtypes", "unchecked"})
class CloudinaryDocumentStorageServiceTest {
    private static final String KEY = "fixture/opaque";
    private static final String ASSET = "fixture_asset";
    private static ValidatedPdf pdf;
    private static StoredDocumentMetadata stored;
    private final Cloudinary sdk = mock(Cloudinary.class);
    private final HttpClient http = mock(HttpClient.class);
    private final DocumentStorageService storage = new CloudinaryDocumentStorageService(sdk, http, "fixture", 60, 20);

    @BeforeAll
    static void fixture() throws Exception {
        pdf = new VerificationDocumentValidator().validate("display.pdf", "application/pdf",
                new ByteArrayInputStream(PdfFixture.synthetic(null)));
        stored = new StoredDocumentMetadata("CLOUDINARY", ASSET, KEY, "image", "authenticated", "pdf", pdf.sizeBytes());
    }

    private Map<String, Object> metadata() {
        return new HashMap<>(Map.of("public_id", KEY, "asset_id", ASSET, "format", "pdf",
                "resource_type", "image", "type", "authenticated", "bytes", pdf.sizeBytes(),
                "secure_url", "sensitive-response-marker"));
    }

    @Test
    void contractContainsNoSdkOrUrlTypes() {
        for (var method : DocumentStorageService.class.getDeclaredMethods()) {
            assertFalse(method.toGenericString().contains("com.cloudinary"));
        }
        for (var component : StoredDocumentMetadata.class.getRecordComponents()) {
            assertFalse(component.getName().toLowerCase().contains("url"));
            assertFalse(component.getType().getName().startsWith("com.cloudinary"));
        }
        assertFalse(stored.toString().contains(KEY));
    }

    @Test
    void uploadUsesReservedKeyAndAuthenticatedPdfOnly() throws Exception {
        Uploader uploader = mock(Uploader.class);
        when(sdk.uploader()).thenReturn(uploader);
        when(uploader.upload(any(byte[].class), anyMap())).thenReturn(metadata());
        assertEquals(stored, storage.upload(KEY, pdf));
        verify(uploader).upload(eq(pdf.copyBytes()), eq(Map.of("resource_type", "image", "type", "authenticated",
                "public_id", KEY, "overwrite", false, "use_filename", false, "allowed_formats", List.of("pdf"),
                "return_error", true)));
    }

    @Test
    void definitiveRejectionDiffersFromUncertainProviderError() throws Exception {
        Uploader uploader = mock(Uploader.class);
        when(sdk.uploader()).thenReturn(uploader);
        when(uploader.upload(any(), anyMap())).thenReturn(Map.of("error", Map.of("http_code", 400)),
                Map.of("error", Map.of("http_code", 503)));
        assertEquals(REJECTED, assertThrows(DocumentStorageException.class, () -> storage.upload(KEY, pdf)).reason());
        assertEquals(UNAVAILABLE, assertThrows(DocumentStorageException.class, () -> storage.upload(KEY, pdf)).reason());
    }

    @Test
    void rejectsForeignMetadataAndExistingKeys() throws Exception {
        var uploader = mock(Uploader.class);
        when(sdk.uploader()).thenReturn(uploader);
        for (String field : List.of("format", "type", "resource_type", "public_id", "bytes", "asset_id")) {
            var wrong = metadata();
            wrong.put(field, "invalid:value");
            when(uploader.upload(any(), anyMap())).thenReturn(wrong);
            assertEquals(INVALID_METADATA, assertThrows(DocumentStorageException.class, () -> storage.upload(KEY, pdf)).reason());
        }
        var existing = metadata();
        existing.put("existing", true);
        when(uploader.upload(any(), anyMap())).thenReturn(existing);
        assertEquals(CONFLICT, assertThrows(DocumentStorageException.class, () -> storage.upload(KEY, pdf)).reason());
    }

    @Test
    void rejectsUnsafeKeyBeforeProviderCall() {
        assertThrows(DocumentStorageException.class, () -> storage.upload("../display.pdf", pdf));
        verifyNoInteractions(sdk, http);
    }

    @Test
    void upstreamExceptionsDoNotEscape() throws Exception {
        var uploader = mock(Uploader.class);
        when(sdk.uploader()).thenReturn(uploader);
        when(uploader.upload(any(), anyMap())).thenThrow(new IOException("sensitive-marker"));
        var error = assertThrows(DocumentStorageException.class, () -> storage.upload(KEY, pdf));
        assertEquals(UNAVAILABLE, error.reason());
        assertNull(error.getCause());
        assertFalse(error.toString().contains("sensitive-marker"));
    }

    private void prepareDownload() throws Exception {
        when(sdk.privateDownload(eq(KEY), eq("pdf"), anyMap())).thenReturn(
                "https://api.cloudinary.com/v1_1/fixture/image/download?fixture=synthetic");
    }

    private void respond(int status, byte[] body) {
        HttpResponse<byte[]> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body);
        when(response.headers()).thenReturn(HttpHeaders.of(Map.of("Content-Type", List.of("application/pdf")), (k,v) -> true));
        when(http.sendAsync(any(), any(HttpResponse.BodyHandler.class))).thenReturn(CompletableFuture.completedFuture(response));
    }

    @Test
    void originalUsesOnlyExpiringPrivateDownload() throws Exception {
        prepareDownload();
        respond(200, pdf.copyBytes());
        long before = Instant.now().getEpochSecond();
        try (var original = storage.openOriginal(stored, pdf.sha256())) {
            assertArrayEquals(pdf.copyBytes(), original.readAllBytes());
        }
        verify(sdk).privateDownload(eq(KEY), eq("pdf"), argThat(options ->
                options.get("resource_type").equals("image") && options.get("type").equals("authenticated")
                && Boolean.TRUE.equals(options.get("attachment")) && (long) options.get("expires_at") >= before + 60
                && (long) options.get("expires_at") <= Instant.now().getEpochSecond() + 60));
        verify(http).sendAsync(argThat((HttpRequest req) -> req.timeout().orElseThrow().equals(Duration.ofSeconds(20))),
                any(HttpResponse.BodyHandler.class));
        verifyNoMoreInteractions(sdk, http);
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 401, 403, 503})
    void noFallbackOnRetrievalFailure(int status) throws Exception {
        prepareDownload();
        respond(status, new byte[0]);
        assertThrows(DocumentStorageException.class, () -> storage.openOriginal(stored, pdf.sha256()));
        verify(sdk).privateDownload(eq(KEY), eq("pdf"), anyMap());
        verify(http).sendAsync(any(), any(HttpResponse.BodyHandler.class));
        verifyNoMoreInteractions(sdk, http);
    }

    @Test
    void refusesUnexpectedDownloadHost() throws Exception {
        when(sdk.privateDownload(anyString(), anyString(), anyMap())).thenReturn("https://example.invalid/fixture");
        assertThrows(DocumentStorageException.class, () -> storage.openOriginal(stored, pdf.sha256()));
        verifyNoInteractions(http);
    }

    @Test
    void checksIndependentDigestBeforeReturningStream() throws Exception {
        prepareDownload();
        respond(200, pdf.copyBytes());
        assertEquals(INTEGRITY_FAILURE, assertThrows(DocumentStorageException.class,
                () -> storage.openOriginal(stored, "0".repeat(64))).reason());
    }

    @Test
    void deadlineCancelsUnfinishedPrivateTransfer() throws Exception {
        prepareDownload();
        var pending = new CompletableFuture<HttpResponse<byte[]>>() {
            @Override
            public HttpResponse<byte[]> get(long timeout, java.util.concurrent.TimeUnit unit)
                    throws java.util.concurrent.TimeoutException {
                assertEquals(20, unit.toSeconds(timeout));
                throw new java.util.concurrent.TimeoutException();
            }
        };
        when(http.sendAsync(any(), any(HttpResponse.BodyHandler.class))).thenReturn(pending);
        var error = assertThrows(DocumentStorageException.class, () -> storage.openOriginal(stored, pdf.sha256()));
        assertEquals(TIMEOUT, error.reason());
        assertTrue(pending.isCancelled());
        assertNull(error.getCause());
    }

    @Test
    void sanitizesTimeout() throws Exception {
        prepareDownload();
        when(http.sendAsync(any(), any(HttpResponse.BodyHandler.class))).thenReturn(
                CompletableFuture.failedFuture(new HttpTimeoutException("sensitive-marker")));
        var failure = assertThrows(DocumentStorageException.class, () -> storage.openOriginal(stored, pdf.sha256()));
        assertEquals(TIMEOUT, failure.reason());
        assertNull(failure.getCause());
    }

    @Test
    void deletionChecksIdentityAndIsIdempotent() throws Exception {
        Api api = mock(Api.class);
        when(sdk.api()).thenReturn(api);
        ApiResponse response = mock(ApiResponse.class);
        metadata().forEach((k,v) -> when(response.get(k)).thenReturn(v));
        when(api.resource(eq(KEY), anyMap())).thenReturn(response).thenThrow(new NotFound("absent"));
        storage.delete(stored);
        storage.delete(stored);
        verify(api).deleteResourcesByAssetIds(List.of(ASSET), Map.of("invalidate", true, "timeout", 20,
                "connect_timeout", 5, "connection_request_timeout", 5));
    }

    @Test
    void deletionRefusesChangedAsset() throws Exception {
        Api api = mock(Api.class);
        when(sdk.api()).thenReturn(api);
        ApiResponse response = mock(ApiResponse.class);
        metadata().forEach((k,v) -> when(response.get(k)).thenReturn(v));
        when(response.get("asset_id")).thenReturn("changed");
        when(api.resource(eq(KEY), anyMap())).thenReturn(response);
        assertThrows(DocumentStorageException.class, () -> storage.delete(stored));
        verify(api, never()).deleteResourcesByAssetIds(any(), anyMap());
    }

    @Test
    void configurationRequiresExplicitEnablementAndValidSettings() {
        String prefix = "business-verification.documents.";
        var runner = new ApplicationContextRunner().withUserConfiguration(CloudinaryDocumentStorageConfiguration.class);
        runner.run(ctx -> assertTrue(ctx.getBeansOfType(DocumentStorageService.class).isEmpty()));
        var enabled = runner.withPropertyValues(prefix + "enabled=true");
        enabled.run(ctx -> assertNotNull(ctx.getStartupFailure()));
        var configured = enabled.withPropertyValues(prefix + "cloudinary.cloud-name=fixture",
                prefix + "cloudinary.api-key=123456789", prefix + "cloudinary.api-secret=unused_test_marker");
        configured.run(ctx -> {
            assertNotNull(ctx.getBean(DocumentStorageService.class));
            assertEquals(HttpClient.Redirect.NEVER, ctx.getBean(HttpClient.class).followRedirects());
            assertEquals(Duration.ofSeconds(5), ctx.getBean(HttpClient.class).connectTimeout().orElseThrow());
        });
        configured.withPropertyValues(prefix + "timeout-seconds=0").run(ctx -> {
            assertNotNull(ctx.getStartupFailure());
            assertFalse(ctx.getStartupFailure().toString().contains("unused_test_marker"));
        });
    }
}
