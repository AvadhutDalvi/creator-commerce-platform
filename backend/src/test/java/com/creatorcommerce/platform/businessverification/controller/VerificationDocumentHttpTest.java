package com.creatorcommerce.platform.businessverification.controller;

import com.creatorcommerce.platform.businessverification.entity.VerificationApplication;
import com.creatorcommerce.platform.businessverification.repository.VerificationApplicationRepository;
import com.creatorcommerce.platform.businessverification.repository.VerificationDocumentUploadOperationRepository;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageException;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageService;
import com.creatorcommerce.platform.businessverification.storage.StoredDocumentMetadata;
import com.creatorcommerce.platform.businessverification.validation.PdfFixture;
import com.creatorcommerce.platform.identity.entity.UserRole;
import com.creatorcommerce.platform.identity.repository.UserRepository;
import com.creatorcommerce.platform.identity.security.JwtService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.net.http.*;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static com.creatorcommerce.platform.businessverification.storage.DocumentStorageException.Reason.*;
import static java.net.http.HttpRequest.BodyPublishers;
import static java.net.http.HttpResponse.BodyHandlers;
import static java.nio.charset.StandardCharsets.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"business-verification.documents.enabled=true", "server.address=127.0.0.1"})
@DirtiesContext
@Testcontainers(disabledWithoutDocker = true)
class VerificationDocumentHttpTest {
    private static final String JWT_KEY = randomBase64(64);
    private static final int LIMIT = 5 * 1024 * 1024;
    private static final String TYPE = "GST_CERTIFICATE";
    private static final String PDF = "application/pdf";
    private static final String DOCS = "/documents";
    private static final String OPS = "/upload-operations/";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName("bv_http").withPassword(UUID.randomUUID().toString());

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("jwt.secret", () -> JWT_KEY);
        properties.add("jwt.expiration-ms", () -> 3600000L);
        properties.add("social.token-encryption-key", () -> randomBase64(32));
    }

    private static String randomBase64(int size) {
        byte[] bytes = new byte[size];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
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

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired Flyway flyway;
    @Autowired VerificationApplicationRepository applications;
    @Autowired VerificationDocumentUploadOperationRepository operations;
    @Autowired UserRepository users;
    @Autowired JwtService jwt;
    @MockitoBean DocumentStorageService storage;

    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();
    private final String key = UUID.randomUUID().toString();
    private String root;
    private String base;
    private String auth;
    private VerificationApplication app;
    private byte[] pdf;

    @BeforeEach
    void setup() throws Exception {
        try (var connection = jdbc.getDataSource().getConnection()) {
            assertEquals(POSTGRES.getJdbcUrl(), connection.getMetaData().getURL());
            assertEquals(17, connection.getMetaData().getDatabaseMajorVersion());
        }
        root = "http://127.0.0.1:" + port + "/api/business/verification/applications/";
        app = newDraft();
        base = root + app.getId();
        auth = token(app);
        pdf = PdfFixture.synthetic(null);
        when(storage.upload(anyString(), any())).thenAnswer(inv -> new StoredDocumentMetadata(
                "CLOUDINARY", UUID.randomUUID().toString(), inv.getArgument(0),
                "image", "authenticated", "pdf", pdf.length));
    }

    @org.junit.jupiter.api.AfterEach
    void stopClient() {
        client.shutdownNow();
    }

    private String token(VerificationApplication draft) {
        return "Bearer " + jwt.generateToken(users.findById(draft.getUser().getId()).orElseThrow());
    }

    private HttpRequest.Builder request(String url, String bearer) {
        var builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30));
        return bearer == null ? builder : builder.header("Authorization", bearer);
    }

    private HttpRequest upload(byte[] data, String mime, String type, String id, String previous) throws IOException {
        String boundary = "test-" + UUID.randomUUID();
        String part = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"";
        var body = new ByteArrayOutputStream();
        if (type != null) {
            body.write((part + "documentType\"\r\n\r\n" + type + "\r\n").getBytes(US_ASCII));
        }
        if (previous != null) {
            body.write((part + "expectedDocumentId\"\r\n\r\n" + previous + "\r\n").getBytes(US_ASCII));
        }
        if (data != null) {
            body.write((part + "file\"; filename=\"fixture.pdf\"\r\nContent-Type: " + mime + "\r\n\r\n")
                    .getBytes(US_ASCII));
            body.write(data);
            body.write("\r\n".getBytes(US_ASCII));
        }
        body.write(("--" + boundary + "--\r\n").getBytes(US_ASCII));
        var builder = request(base + DOCS, auth).header("Content-Type", "multipart/form-data; boundary=" + boundary);
        if (id != null) builder.header("Idempotency-Key", id);
        return builder.POST(BodyPublishers.ofByteArray(body.toByteArray())).build();
    }

    private JsonNode check(HttpRequest req, int status) throws Exception {
        var response = client.send(req, BodyHandlers.ofByteArray());
        assertEquals(status, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("application/json"));
        String body = new String(response.body(), UTF_8);
        assertFalse(body.matches("(?is).*(https?://|cloudinary|bv_|objectKey|providerAsset|sha256|stacktrace|exception|%PDF|Bearer ).*"));
        JsonNode envelope = JSON.readTree(body);
        assertEquals(4, envelope.size());
        assertEquals(status < 400, envelope.get("success").asBoolean());
        assertTrue(envelope.get("message").isString());
        if (status >= 400 && status != 502) assertTrue(envelope.get("data").isNull());
        return envelope.get("data");
    }

    private JsonNode create() throws Exception {
        var data = check(upload(pdf, PDF, TYPE, key, null), 200);
        assertEquals("COMPLETED", data.get("status").asString());
        assertEquals(3, data.size());
        return data;
    }

    private String download(String document) {
        return DOCS + "/" + document + "/download";
    }

    private void verifyOriginal(String path) throws Exception {
        var response = client.send(request(base + path, auth).build(), BodyHandlers.ofInputStream());
        try (var stream = response.body()) {
            assertEquals(200, response.statusCode());
            assertEquals(PDF, response.headers().firstValue("Content-Type").orElse(""));
            assertEquals(pdf.length, response.headers().firstValueAsLong("Content-Length").orElseThrow());
            var digest = MessageDigest.getInstance("SHA-256");
            try (var input = new java.security.DigestInputStream(stream, digest)) {
                assertEquals(pdf.length, input.transferTo(java.io.OutputStream.nullOutputStream()));
            }
            assertTrue(MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(pdf), digest.digest()));
        }
    }

    @Test
    void roundTripAndReplacement() throws Exception {
        flyway.validate();
        assertEquals(16, flyway.info().applied().length);
        var result = create();
        String doc = result.get("documentId").asString();
        var op = operations.findByVerificationApplicationIdAndIdempotencyKey(app.getId(), UUID.fromString(key)).orElseThrow();
        assertEquals(op.getId().toString(), result.get("operationId").asString());
        assertEquals(op.getVerificationDocument().getId().toString(), doc);
        assertEquals(result, create());
        assertEquals(result, check(request(base + OPS + op.getId(), auth).build(), 200));
        assertEquals(doc, check(request(base + DOCS, auth).build(), 200).get(0).get("documentId").asString());
        verify(storage).upload(anyString(), any());
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(pdf));
        when(storage.openOriginal(any(), eq(sha))).thenAnswer(inv -> {
            StoredDocumentMetadata asset = inv.getArgument(0);
            assertEquals(op.getObjectKey(), asset.objectKey());
            assertEquals(op.getProviderAssetId(), asset.assetId());
            return new ByteArrayInputStream(pdf);
        });
        verifyOriginal(download(doc));
        doThrow(new DocumentStorageException(REJECTED)).doAnswer(inv -> new StoredDocumentMetadata(
                "CLOUDINARY", UUID.randomUUID().toString(), inv.getArgument(0),
                "image", "authenticated", "pdf", pdf.length)).when(storage).upload(anyString(), any());
        check(upload(pdf, PDF, TYPE, UUID.randomUUID().toString(), doc), 502);
        verifyOriginal(download(doc));
        String replacement = UUID.randomUUID().toString();
        var next = check(upload(pdf, PDF, TYPE, replacement, doc), 200);
        assertNotEquals(doc, next.get("documentId").asString());
        assertEquals(next, check(upload(pdf, PDF, TYPE, replacement, doc), 200));
        check(upload(pdf, PDF, TYPE, UUID.randomUUID().toString(), doc), 409);
        check(request(base + download(doc), auth).build(), 404);
        assertEquals(1, jdbc.update("UPDATE verification_documents SET asset_deleted_at=now() WHERE id=?", UUID.fromString(doc)));
        check(request(base + download(doc), auth).build(), 404);
        verify(storage, times(2)).openOriginal(any(), anyString());
    }

    @Test
    void invalidParts() throws Exception {
        check(upload(null, PDF, TYPE, key, null), 400);
        check(upload(pdf, PDF, null, key, null), 400);
        check(upload(pdf, "text/plain", TYPE, key, null), 415);
        check(upload("%PDF-1.7 invalid %%EOF".getBytes(US_ASCII), PDF, TYPE, key, null), 400);
        check(upload(PdfFixture.synthetic("locked"), PDF, TYPE, key, null), 400);
        check(upload(new byte[0], PDF, TYPE, key, null), 400);
        check(upload(pdf, PDF, TYPE, null, null), 400);
        check(upload(pdf, PDF, TYPE, "invalid", null), 400);
        verifyNoInteractions(storage);
    }

    @Test
    void excessiveFile() throws Exception {
        check(upload(new byte[LIMIT + 1], PDF, TYPE, key, null), 413);
        verifyNoInteractions(storage);
    }

    @Test
    void excessiveRequest() throws Exception {
        check(upload(new byte[LIMIT], PDF, "A".repeat(1024 * 1024), key, null), 413);
        verifyNoInteractions(storage);
    }

    @Test
    void signedPrincipalsAndScopedIds() throws Exception {
        var result = create();
        var other = newDraft();
        var foreign = token(other);
        var user = users.findById(app.getUser().getId()).orElseThrow();
        String expired = "Bearer " + new JwtService(JWT_KEY, -60000).generateToken(user);
        user.setRole(UserRole.CREATOR);
        String creator = "Bearer " + jwt.generateToken(user);
        for (var path : List.of(DOCS, download(result.get("documentId").asString()), OPS + result.get("operationId").asString())) {
            check(request(base + path, null).build(), 401);
            check(request(base + path, "Bearer invalid").build(), 401);
            check(request(base + path, expired).build(), 401);
            check(request(base + path, creator).build(), 403);
            check(request(base + path, foreign).build(), 404);
            if (!path.equals(DOCS)) check(request(root + other.getId() + path, foreign).build(), 404);
        }
        var owner = auth;
        auth = foreign;
        check(upload(pdf, PDF, TYPE, key, null), 404);
        auth = owner;
        user.setRole(UserRole.BUSINESS_OWNER);
        user.setActive(false);
        users.saveAndFlush(user);
        check(request(base + DOCS, auth).build(), 403);
        check(upload(pdf, PDF, TYPE, key, null), 403);
        verify(storage, never()).openOriginal(any(), anyString());
    }

    @Test
    void legacyAndClosedApplication() throws Exception {
        jdbc.update("UPDATE verification_applications SET status='PENDING',submitted_at=now() WHERE id=?", app.getId());
        UUID old = jdbc.queryForObject("""
                INSERT INTO verification_documents(verification_application_id,document_type,file_name,object_key,
                    content_type,size_bytes) VALUES (?,?,'legacy.pdf',?,'application/pdf',30) RETURNING id
                """, UUID.class, app.getId(), TYPE, UUID.randomUUID().toString());
        check(upload(pdf, PDF, TYPE, key, null), 409);
        check(request(base + download(old.toString()), auth).build(), 404);
        verifyNoInteractions(storage);
    }

    private void maximumPdf() {
        int start = new String(pdf, ISO_8859_1).lastIndexOf("startxref");
        assertTrue(start > 0);
        byte[] padded = Arrays.copyOf(pdf, LIMIT);
        int tail = LIMIT - (pdf.length - start);
        Arrays.fill(padded, start, tail, (byte) ' ');
        padded[tail - 1] = '\n';
        System.arraycopy(pdf, start, padded, tail, pdf.length - start);
        pdf = padded;
    }

    @Test
    void simultaneousVerifiedDownloadsCloseAllStreams() throws Exception {
        maximumPdf();
        String path = download(create().get("documentId").asString());
        int count = 4;
        var barrier = new CyclicBarrier(count);
        var closed = new AtomicInteger();
        when(storage.openOriginal(any(), anyString())).thenAnswer(inv -> {
            byte[] copy = pdf.clone();
            barrier.await(15, TimeUnit.SECONDS);
            return new ByteArrayInputStream(copy) {
                @Override public void close() { closed.incrementAndGet(); }
            };
        });
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var work = new java.util.ArrayList<Future<Void>>();
            for (int i = 0; i < count; i++) {
                work.add(pool.submit(() -> { verifyOriginal(path); return null; }));
            }
            for (var future : work) future.get(35, TimeUnit.SECONDS);
        }
        assertEquals(count, closed.get());
    }

    @Test
    void disconnectedClientClosesProviderStream() throws Exception {
        maximumPdf();
        String path = URI.create(base + download(create().get("documentId").asString())).getPath();
        var started = new CountDownLatch(1);
        var disconnected = new CountDownLatch(1);
        var closed = new CountDownLatch(1);
        when(storage.openOriginal(any(), anyString())).thenAnswer(inv -> {
            started.countDown();
            assertTrue(disconnected.await(10, TimeUnit.SECONDS));
            return new ByteArrayInputStream(pdf.clone()) {
                @Override public void close() { closed.countDown(); }
            };
        });
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoLinger(true, 0);
            socket.getOutputStream().write(("GET " + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + port
                    + "\r\nAuthorization: " + auth + "\r\n\r\n").getBytes(US_ASCII));
            assertTrue(started.await(10, TimeUnit.SECONDS));
        } finally {
            disconnected.countDown();
        }
        assertTrue(closed.await(15, TimeUnit.SECONDS));
    }
}
