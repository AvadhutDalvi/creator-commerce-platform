package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.businessverification.storage.StoredDocumentMetadata;
import com.creatorcommerce.platform.businessverification.validation.PdfFixture;
import com.creatorcommerce.platform.businessverification.validation.ValidatedPdf;
import com.creatorcommerce.platform.businessverification.validation.VerificationDocumentValidator;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.identity.repository.UserRepository;
import com.creatorcommerce.platform.identity.security.JwtService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.ByteArrayInputStream;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "business-verification.documents.enabled=false")
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class BusinessVerificationSubmissionPostgresIntegrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName("bv_submission").withPassword(UUID.randomUUID().toString());

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("jwt.secret", () -> Base64.getEncoder().encodeToString(new byte[32]));
        properties.add("jwt.expiration-ms", () -> 600000L);
        properties.add("social.token-encryption-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
    }

    private static final String BUSINESS = "BUSINESS_CERTIFICATE";
    private static final String GST = "GST_CERTIFICATE";
    private static final String OPTIONAL = "UDYAM_CERTIFICATE";
    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate tx;
    @Autowired BusinessVerificationSubmissionService service;
    @Autowired BusinessVerificationQueryService queries;
    @Autowired DocumentUploadTransactions uploads;
    @Autowired UserRepository users;
    @Autowired JwtService jwt;
    @Autowired MockMvc mvc;
    private UUID app;
    private UUID user;
    private static ValidatedPdf pdf;

    @BeforeAll
    static void fixture() throws Exception {
        pdf = new VerificationDocumentValidator().validate("fixture.pdf", "application/pdf",
                new ByteArrayInputStream(PdfFixture.synthetic(null)));
    }

    @BeforeEach
    void setup() throws Exception {
        try (var connection = db.getDataSource().getConnection()) {
            assertEquals(POSTGRES.getJdbcUrl(), connection.getMetaData().getURL());
            assertEquals(17, connection.getMetaData().getDatabaseMajorVersion());
        }
        app = db.queryForObject("""
                WITH u AS (INSERT INTO users(full_name,email,password_hash,role)
                  VALUES ('Owner',?,'unused','BUSINESS_OWNER') RETURNING id),
                p AS (INSERT INTO business_profiles(user_id,business_name) SELECT id,'Test' FROM u RETURNING *)
                INSERT INTO verification_applications(user_id,business_profile_id,account_type,status,checklist_version_id)
                SELECT user_id,p.id,'BUSINESS','DRAFT',v.id FROM p,verification_checklist_versions v
                WHERE v.status='ACTIVE' RETURNING id
                """, UUID.class, UUID.randomUUID()+"@example.test");
        user = db.queryForObject("SELECT user_id FROM verification_applications WHERE id=?", UUID.class, app);
        login();
    }

    private void login() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user.toString(), null, List.of()));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private DocumentUploadRequest request(String type, UUID predecessor) {
        return new DocumentUploadRequest(app, type, UUID.randomUUID(), predecessor);
    }

    private UUID publish(DocumentUploadTransactions.Claim claim) {
        return uploads.publish(claim, new StoredDocumentMetadata("CLOUDINARY", UUID.randomUUID().toString(),
                claim.objectKey(), "image", "authenticated", "pdf", claim.size())).documentId();
    }

    private UUID store(String type) {
        return publish(uploads.reserve(request(type, null), pdf).claim());
    }

    private List<UUID> captured() {
        return db.queryForList("""
                SELECT verification_document_id FROM verification_submission_documents
                WHERE verification_application_id=? ORDER BY document_type
                """, UUID.class, app);
    }

    private void conflict() {
        assertThrows(ResourceConflictException.class, () -> service.submit(app));
        assertTrue(captured().isEmpty());
    }

    @Test
    void endpointSubmitsMandatoryOnlyAndCurrentHistoryReflectSameInstant() throws Exception {
        UUID business = store(BUSINESS);
        var original = request(GST, null);
        UUID gst = publish(uploads.reserve(original, pdf).claim());
        String auth = "Bearer " + jwt.generateToken(users.findById(user).orElseThrow());
        String base = "/api/business/verification";
        String path = base + "/applications/" + app + "/submit";
        var response = mvc.perform(post(path).header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.applicationId").value(app.toString()))
                .andExpect(jsonPath("$.data.submissionId").isNotEmpty())
                .andExpect(jsonPath("$.data.submissionNumber").value(1))
                .andExpect(jsonPath("$.data.documentCount").value(2))
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        for (var field : List.of("objectKey","provider","assetId","sha256","https://","storage")) {
            assertFalse(response.contains(field));
        }
        mvc.perform(post(path).header("Authorization", auth)).andExpect(status().isConflict());
        mvc.perform(get(base + "/current").header("Authorization", auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.verified").value(false))
                .andExpect(jsonPath("$.data.hasActiveApplication").value(true))
                .andExpect(jsonPath("$.data.canCreateDraft").value(false))
                .andExpect(jsonPath("$.data.currentStatus").value("PENDING"))
                .andExpect(jsonPath("$.data.application.submittedAt").isNotEmpty());
        mvc.perform(get(base + "/applications").header("Authorization", auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].status").value("PENDING"));
        login();
        var timestamp = db.queryForObject("""
                SELECT submitted_at FROM verification_submissions WHERE verification_application_id=?
                  AND submitted_by_user_id=? AND finalized
                """, java.time.OffsetDateTime.class, app, user).toInstant();
        assertEquals(timestamp, queries.getCurrentApplication().application().submittedAt().toInstant());
        assertEquals(gst, uploads.reserve(original, pdf).result().documentId());
        assertEquals(List.of(business,gst), captured());
        assertThrows(ResourceConflictException.class, () -> uploads.reserve(request(GST, gst), pdf));
    }

    @Test
    void failedUploadsOnlyBlockWhenRequiredEvidenceIsMissing() {
        UUID business = store(BUSINESS);
        uploads.recordFailure(uploads.reserve(request(GST, null), pdf).claim(), "REJECTED", true);
        conflict();
        UUID gst = store(GST);
        uploads.recordFailure(uploads.reserve(request(GST, gst), pdf).claim(), "REJECTED", true);
        uploads.recordFailure(uploads.reserve(request(OPTIONAL, null), pdf).claim(), "REJECTED", true);
        assertEquals(2, service.submit(app).documentCount());
        assertEquals(List.of(business,gst), captured());
    }

    @ParameterizedTest
    @ValueSource(strings = {"RESERVED","UPLOADING","RECONCILIATION_REQUIRED","CLEANUP_PENDING"})
    void unfinishedOptionalOperationBlocks(String state) {
        store(BUSINESS);
        store(GST);
        if (state.equals("RESERVED")) {
            db.update("""
                    INSERT INTO verification_document_upload_operations(verification_application_id,document_type,
                        idempotency_key,request_fingerprint,file_name,size_bytes,content_sha256,storage_provider,object_key)
                    VALUES (?,'UDYAM_CERTIFICATE',gen_random_uuid(),repeat('a',64),'test.pdf',42,repeat('a',64),
                        'CLOUDINARY',gen_random_uuid()::text)
                    """, app);
        } else {
            var claim = uploads.reserve(request(OPTIONAL, null), pdf).claim();
            if (state.equals("RECONCILIATION_REQUIRED")) {
                uploads.recordFailure(claim, "TIMEOUT", false);
            } else if (state.equals("CLEANUP_PENDING")) {
                db.update("""
                        UPDATE verification_document_upload_operations SET status='CLEANUP_PENDING',
                            provider_asset_id=gen_random_uuid()::text,failure_category='PROCESS',failure_code='CLEANUP'
                        WHERE id=?
                        """, claim.operation());
            }
        }
        conflict();
        if (state.equals("CLEANUP_PENDING")) {
            db.update("""
                    UPDATE verification_document_upload_operations SET status='CLEANED_UP',completed_at=now(),
                        locked_until=NULL,next_attempt_at=NULL WHERE verification_application_id=? AND completed_at IS NULL
                    """, app);
            assertEquals(2, service.submit(app).documentCount());
        }
    }

    // Keep the first transaction open until PostgreSQL confirms the second is waiting for it.
    private Future<?> race(ExecutorService executor, Runnable first, Runnable second) {
        var waiting = new AtomicReference<Future<?>>();
        tx.executeWithoutResult(status -> {
            first.run();
            waiting.set(executor.submit(() -> {
                login();
                try {
                    second.run();
                } finally {
                    clear();
                }
            }));
            long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!Boolean.TRUE.equals(db.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM pg_stat_activity
                       WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid)))
                    """, Boolean.class))) {
                if (waiting.get().isDone() || System.nanoTime() > limit) {
                    fail("Expected competing PostgreSQL transaction to wait on this session");
                }
                db.execute("SELECT pg_stat_clear_snapshot()");
            }
        });
        return waiting.get();
    }

    @ParameterizedTest
    @ValueSource(strings = {"submit","reserve","replace"})
    void submissionWinsLockRace(String competitor) {
        UUID business = store(BUSINESS);
        UUID gst = store(GST);
        Runnable second = switch (competitor) {
            case "submit" -> () -> service.submit(app);
            case "reserve" -> () -> uploads.reserve(request(OPTIONAL, null), pdf);
            default -> () -> uploads.reserve(request(GST, gst), pdf);
        };
        try (var pool = Executors.newSingleThreadExecutor()) {
            var blocked = race(pool, () -> service.submit(app), second);
            var failure = assertThrows(ExecutionException.class, () -> blocked.get(10, TimeUnit.SECONDS));
            assertInstanceOf(ResourceConflictException.class, failure.getCause());
        }
        assertEquals(List.of(business,gst), captured());
        assertEquals(1, db.queryForObject("SELECT count(*) FROM verification_submissions WHERE verification_application_id=?",
                Integer.class, app));
    }

    @Test
    void recoveryWinsAndOnlyTheNewDocumentIsCaptured() throws Exception {
        UUID business = store(BUSINESS);
        UUID old = store(GST);
        UUID optional = store(OPTIONAL);
        var claim = uploads.reserve(request(GST, old), pdf).claim();
        uploads.recordFailure(claim, "TIMEOUT", false);
        db.update("UPDATE verification_document_upload_operations SET next_attempt_at=now() WHERE id=?", claim.operation());
        var recovered = uploads.recover(claim.operation());
        var current = new AtomicReference<UUID>();
        try (var pool = Executors.newSingleThreadExecutor()) {
            race(pool, () -> current.set(publish(recovered)), () -> service.submit(app)).get(10, TimeUnit.SECONDS);
        }
        assertNotEquals(old, current.get());
        assertEquals(List.of(business,current.get(),optional), captured());
        assertEquals(current.get(), publish(claim));
        assertEquals(List.of(business,current.get(),optional), captured());
    }

    @Test
    void ownerDeactivationObservedAfterWaiting() {
        store(BUSINESS);
        store(GST);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var blocked = race(pool, () -> db.update("UPDATE users SET is_active=false WHERE id=?", user),
                    () -> service.submit(app));
            var failure = assertThrows(ExecutionException.class, () -> blocked.get(10, TimeUnit.SECONDS));
            assertInstanceOf(AccessDeniedException.class, failure.getCause());
        }
        assertTrue(captured().isEmpty());
    }

    @Test
    void evidenceFailureRollsBackEntireSubmission() {
        store(BUSINESS);
        store(GST);
        db.execute("ALTER TABLE verification_submission_documents ADD CONSTRAINT test_reject_snapshot "
                + "CHECK (document_type <> 'GST_CERTIFICATE') NOT VALID");
        try {
            assertThrows(DataIntegrityViolationException.class, () -> service.submit(app));
        } finally {
            db.execute("ALTER TABLE verification_submission_documents DROP CONSTRAINT test_reject_snapshot");
        }
        assertEquals(0, db.queryForObject("SELECT count(*) FROM verification_submissions WHERE verification_application_id=?",
                Integer.class, app));
        assertTrue(captured().isEmpty());
        assertEquals("DRAFT", db.queryForObject("SELECT status FROM verification_applications WHERE id=?", String.class, app));
        assertEquals(2, service.submit(app).documentCount());
    }
}
