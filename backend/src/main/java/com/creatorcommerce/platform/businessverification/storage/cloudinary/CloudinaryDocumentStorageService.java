package com.creatorcommerce.platform.businessverification.storage.cloudinary;

import com.cloudinary.Cloudinary;
import com.cloudinary.api.exceptions.NotFound;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageException;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageService;
import com.creatorcommerce.platform.businessverification.storage.StoredDocumentMetadata;
import com.creatorcommerce.platform.businessverification.validation.ValidatedPdf;
import com.creatorcommerce.platform.businessverification.validation.VerificationDocumentValidator;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static com.creatorcommerce.platform.businessverification.storage.DocumentStorageException.Reason.*;

final class CloudinaryDocumentStorageService implements DocumentStorageService {
    private final Cloudinary sdk;
    private final HttpClient http;
    private final String downloadPath;
    private final int ttlSeconds;
    private final int timeoutSeconds;

    CloudinaryDocumentStorageService(Cloudinary sdk, HttpClient http, String cloudName,
                                     int ttlSeconds, int timeoutSeconds) {
        this.sdk = sdk;
        this.http = http;
        this.downloadPath = "/v1_1/" + cloudName + "/image/download";
        this.ttlSeconds = ttlSeconds;
        this.timeoutSeconds = timeoutSeconds;
    }

    @Override
    public StoredDocumentMetadata upload(String reservedObjectKey, ValidatedPdf pdf) {
        checkKey(reservedObjectKey);
        return safely(() -> {
            Map<?, ?> result = sdk.uploader().upload(pdf.copyBytes(), Map.of(
                    "resource_type", "image", "type", "authenticated", "public_id", reservedObjectKey,
                    "overwrite", false, "use_filename", false, "allowed_formats", List.of("pdf"),
                    "return_error", true));
            // HTTP5 exposes the status in the structured error only when return_error is enabled.
            if (result.get("error") instanceof Map<?, ?> error) {
                if (error.get("http_code") instanceof Number code && switch (code.intValue()) {
                    case 400, 401, 403, 413, 415, 422 -> true;
                    default -> false;
                }) {
                    throw new DocumentStorageException(REJECTED);
                }
                throw new DocumentStorageException(UNAVAILABLE);
            }
            if (Boolean.TRUE.equals(result.get("existing"))) {
                throw new DocumentStorageException(CONFLICT);
            }
            var metadata = metadata(reservedObjectKey, result);
            if (metadata.sizeBytes() != pdf.sizeBytes()) {
                throw new DocumentStorageException(INTEGRITY_FAILURE);
            }
            return metadata;
        });
    }

    @Override
    public Optional<StoredDocumentMetadata> inspect(String reservedObjectKey) {
        checkKey(reservedObjectKey);
        return safely(() -> {
            try {
                var result = sdk.api().resource(reservedObjectKey,
                        Map.of("resource_type", "image", "type", "authenticated",
                                "timeout", timeoutSeconds, "connect_timeout", 5, "connection_request_timeout", 5));
                return Optional.of(metadata(reservedObjectKey, result));
            } catch (NotFound absent) {
                return Optional.empty();
            }
        });
    }

    @Override
    public InputStream openOriginal(StoredDocumentMetadata document, String expectedSha256) {
        checkMetadata(document);
        if (expectedSha256 == null || !expectedSha256.matches("[0-9a-f]{64}")) {
            throw new DocumentStorageException(INVALID_METADATA);
        }
        return safely(() -> {
            URI access = URI.create(sdk.privateDownload(document.objectKey(), "pdf", Map.of(
                    "type", "authenticated", "resource_type", "image", "attachment", true,
                    "expires_at", Instant.now().plusSeconds(ttlSeconds).getEpochSecond())));
            if (!"https".equals(access.getScheme()) || !"api.cloudinary.com".equals(access.getRawAuthority())
                    || !downloadPath.equals(access.getRawPath()) || access.getRawQuery() == null
                    || access.getFragment() != null) {
                throw new DocumentStorageException(INVALID_METADATA);
            }
            var request = HttpRequest.newBuilder(access).timeout(Duration.ofSeconds(timeoutSeconds)).GET().build();
            var handler = HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), document.sizeBytes());
            var pending = http.sendAsync(request, handler);
            HttpResponse<byte[]> response;
            try {
                response = pending.get(timeoutSeconds, TimeUnit.SECONDS);
            } finally {
                if (!pending.isDone()) {
                    pending.cancel(true);
                }
            }
            if (response.statusCode() != 200) {
                throw new DocumentStorageException(UNAVAILABLE);
            }
            byte[] original = response.body();
            String mime = response.headers().firstValue("Content-Type").orElse("").split(";", 2)[0].strip();
            if (!"application/pdf".equalsIgnoreCase(mime) || original.length != document.sizeBytes()
                    || !MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(original),
                    HexFormat.of().parseHex(expectedSha256))) {
                throw new DocumentStorageException(INTEGRITY_FAILURE);
            }
            return new ByteArrayInputStream(original);
        });
    }

    @Override
    public void delete(StoredDocumentMetadata document) {
        checkMetadata(document);
        var current = inspect(document.objectKey());
        if (current.isEmpty()) {
            return;
        }
        if (!document.equals(current.get())) {
            throw new DocumentStorageException(CONFLICT);
        }
        safely(() -> sdk.api().deleteResourcesByAssetIds(List.of(document.assetId()),
                Map.of("invalidate", true, "timeout", timeoutSeconds, "connect_timeout", 5,
                        "connection_request_timeout", 5)));
        if (inspect(document.objectKey()).isPresent()) {
            throw new DocumentStorageException(UNAVAILABLE);
        }
    }

    private static StoredDocumentMetadata metadata(String key, Map<?, ?> result) {
        if (!key.equals(result.get("public_id")) || !(result.get("bytes") instanceof Number size)
                || !(result.get("asset_id") instanceof String asset)
                || !"image".equals(result.get("resource_type")) || !"authenticated".equals(result.get("type"))
                || !"pdf".equals(result.get("format"))) {
            throw new DocumentStorageException(INVALID_METADATA);
        }
        var document = new StoredDocumentMetadata("CLOUDINARY", asset, key, "image", "authenticated", "pdf",
                size.longValue());
        checkMetadata(document);
        return document;
    }

    private static void checkMetadata(StoredDocumentMetadata document) {
        checkKey(document.objectKey());
        if (!"CLOUDINARY".equals(document.provider()) || !"image".equals(document.resourceType())
                || !"authenticated".equals(document.deliveryType()) || !"pdf".equals(document.format())
                || document.assetId() == null || !document.assetId().matches("[A-Za-z0-9_-]{1,255}")
                || document.sizeBytes() < 1 || document.sizeBytes() > VerificationDocumentValidator.MAX_BYTES) {
            throw new DocumentStorageException(INVALID_METADATA);
        }
    }

    private static void checkKey(String key) {
        if (key == null || key.length() > 255 || !key.matches("[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*")) {
            throw new DocumentStorageException(INVALID_METADATA);
        }
    }

    private static <T> T safely(Callable<T> call) {
        try {
            return call.call();
        } catch (DocumentStorageException safe) {
            throw safe;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new DocumentStorageException(UNAVAILABLE);
        } catch (Exception failure) {
            if (failure instanceof TimeoutException || failure instanceof SocketTimeoutException
                    || failure instanceof HttpTimeoutException || failure.getCause() instanceof HttpTimeoutException) {
                throw new DocumentStorageException(TIMEOUT);
            }
            throw new DocumentStorageException(UNAVAILABLE);
        }
    }
}
