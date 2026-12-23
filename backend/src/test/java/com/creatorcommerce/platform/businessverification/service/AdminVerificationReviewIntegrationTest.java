package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.businessverification.storage.DocumentStorageException;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageService;
import com.creatorcommerce.platform.businessverification.storage.StoredDocumentMetadata;
import com.creatorcommerce.platform.businessverification.validation.PdfFixture;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.entity.UserRole;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.security.MessageDigest;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "business-verification.documents.enabled=false")
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class AdminVerificationReviewIntegrationTest {
    private static final String ROOT = "/api/admin/business-verification/applications";
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName("admin_review").withPassword(UUID.randomUUID().toString());

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("jwt.secret", () -> Base64.getEncoder().encodeToString(new byte[32]));
        properties.add("jwt.expiration-ms", () -> 600000L);
        properties.add("social.token-encryption-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate tx;
    @Autowired JwtService jwt;
    @Autowired UserRepository users;
    @MockitoBean DocumentStorageService storage;
    private User admin;
    private String auth;
    private static byte[] pdf;
    private static String digest;
    private final List<UUID> fixtures = new ArrayList<>();

    record Target(UUID app, UUID submission, UUID document) {
        String detail() { return ROOT + "/" + app; }
        String download() {
            return detail() + "/submissions/" + submission + "/documents/" + document + "/download";
        }
    }

    @BeforeAll
    static void bytes() throws Exception {
        pdf = PdfFixture.synthetic(null);
        digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(pdf));
    }

    @BeforeEach
    void setup() throws Exception {
        try (var connection = db.getDataSource().getConnection()) {
            assertEquals(POSTGRES.getJdbcUrl(), connection.getMetaData().getURL());
            assertEquals(17, connection.getMetaData().getDatabaseMajorVersion());
        }
        admin = user(UserRole.ADMIN);
        auth = "Bearer " + jwt.generateToken(admin);
    }

    @AfterEach
    void retireFixtures() {
        for (UUID id : fixtures) {
            db.update("UPDATE verification_applications SET status='REJECTED', reviewed_at=now() WHERE id=? AND status='PENDING'", id);
        }
    }

    private User user(UserRole role) {
        return users.saveAndFlush(new User("Fixture", UUID.randomUUID() + "@example.test", "unused", role));
    }

    private UUID draft() {
        UUID app = db.queryForObject("""
                WITH u AS (INSERT INTO users(full_name,email,password_hash,role)
                  VALUES ('Owner',?,'unused','BUSINESS_OWNER') RETURNING id),
                p AS (INSERT INTO business_profiles(user_id,business_name) SELECT id,'Original' FROM u RETURNING *)
                INSERT INTO verification_applications(user_id,business_profile_id,account_type,status,checklist_version_id)
                SELECT user_id,p.id,'BUSINESS','DRAFT',v.id FROM p,verification_checklist_versions v
                WHERE v.status='ACTIVE' RETURNING id
                """, UUID.class, UUID.randomUUID()+"@example.test");
        fixtures.add(app);
        return app;
    }

    private UUID document(UUID app, String type, UUID predecessor) {
        UUID id = UUID.randomUUID();
        db.update("""
                INSERT INTO verification_documents(id,verification_application_id,document_type,file_name,object_key,
                     content_type,size_bytes,document_status,storage_provider,provider_asset_id,resource_type,
                     delivery_type,content_sha256,replaces_document_id)
                VALUES (?,?,?,'sensitive-name.pdf',?,'application/pdf',?,'ACTIVE','CLOUDINARY',?,'image',
                        'authenticated',?,?)
                """, id, app, type, "private_" + id, pdf.length, "asset_" + id, digest, predecessor);
        return id;
    }

    private Target pending(int seconds, boolean optional) {
        return tx.execute(status -> {
            var app = draft();
            var doc = document(app, "BUSINESS_CERTIFICATE", null);
            document(app, "GST_CERTIFICATE", null);
            if (optional) document(app, "UDYAM_CERTIFICATE", null);
            UUID submission = db.queryForObject("""
                    INSERT INTO verification_submissions(verification_application_id,submission_number,
                        submitted_by_user_id,checklist_version_id,submitted_at)
                    SELECT id,1,user_id,checklist_version_id,to_timestamp(?) FROM verification_applications
                    WHERE id=? RETURNING id
                    """, UUID.class, seconds, app);
            db.update("""
                    INSERT INTO verification_submission_documents(submission_id,verification_application_id,
                        verification_document_id,document_type)
                    SELECT ?,verification_application_id,id,document_type FROM verification_documents
                    WHERE verification_application_id=?
                    """, submission, app);
            db.update("UPDATE verification_submissions SET finalized=true WHERE id=?", submission);
            db.update("UPDATE verification_applications SET status='PENDING',submitted_at=to_timestamp(?) WHERE id=?", seconds, app);
            return new Target(app, submission, doc);
        });
    }

    private void denied(String url, String bearer, int expected) throws Exception {
        var request = get(url);
        if (bearer != null) request.header("Authorization", bearer);
        var response = mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse();
        safe(response.getContentAsString());
    }

    private void safe(String body) {
        for (String forbidden : List.of("asset_", "private_", "objectKey", "providerAssetId", "CLOUDINARY",
                "sensitive-name", digest, "https://", "SQLException")) {
            assertFalse(body.contains(forbidden));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"anonymous","invalid","creator","owner","inactive","demoted","missing"})
    void allRoutesRequirePersistedActiveAdmin(String scenario) throws Exception {
        var t = pending(100, false);
        String bearer = auth;
        int expected = 403;
        switch (scenario) {
            case "anonymous" -> { bearer = null; expected = 401; }
            case "invalid" -> { bearer = "Bearer invalid"; expected = 401; }
            case "creator" -> bearer = "Bearer " + jwt.generateToken(user(UserRole.CREATOR));
            case "owner" -> bearer = "Bearer " + jwt.generateToken(user(UserRole.BUSINESS_OWNER));
            case "inactive" -> db.update("UPDATE users SET is_active=false WHERE id=?", admin.getId());
            case "demoted" -> db.update("UPDATE users SET role='CREATOR' WHERE id=?", admin.getId());
            case "missing" -> users.deleteById(admin.getId());
        }
        for (String url : List.of(ROOT, t.detail(), t.download())) denied(url, bearer, expected);
        verifyNoInteractions(storage);
        assertEquals(0, db.queryForObject("SELECT count(*) FROM audit_events WHERE entity_id=?", Integer.class, t.document()));
    }

    @Test
    void stablePaginationAndLimits() throws Exception {
        var last = pending(200, false);
        var first = pending(100, true);
        var second = pending(100, false);
        var ordered = new ArrayList<>(List.of(first, second));
        ordered.sort(Comparator.comparing(target -> target.submission().toString()));
        ordered.add(last);
        var body = mvc.perform(get(ROOT).header("Authorization", auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.size").value(20)).andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(jsonPath("$.data.items[2].evidenceCount").value(2))
                .andReturn().getResponse().getContentAsString();
        safe(body);
        for (int page = 0; page < ordered.size(); page++) {
            mvc.perform(get(ROOT).param("size", "1").param("page", Integer.toString(page)).header("Authorization", auth))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalPages").value(3))
                    .andExpect(jsonPath("$.data.items[0].submissionId").value(ordered.get(page).submission().toString()));
        }
        mvc.perform(get(ROOT).param("size","100").header("Authorization", auth)).andExpect(status().isOk());
        for (String invalid : List.of("?size=101","?size=0","?page=-1","?page=bad")) denied(ROOT + invalid, auth, 400);
        verifyNoInteractions(storage);
    }

    @Test
    void excludesNonPendingLegacyAndInconsistentRecords() throws Exception {
        var legacy = draft();
        db.update("UPDATE verification_applications SET status='PENDING',submitted_at=now() WHERE id=?", legacy);
        var inconsistent = pending(200, false);
        db.update("UPDATE verification_applications SET submitted_at=now() WHERE id=?", inconsistent.app());
        var reviewed = pending(300, false);
        db.update("UPDATE verification_applications SET reviewed_at=now() WHERE id=?", reviewed.app());
        var closed = pending(400, false);
        db.update("UPDATE verification_applications SET status='APPROVED',reviewed_at=now() WHERE id=?", closed.app());
        for (var id : List.of(draft(), legacy, inconsistent.app(), reviewed.app(), closed.app(), UUID.randomUUID())) {
            denied(ROOT + "/" + id, auth, 404);
        }
        denied(ROOT + "/bad", auth, 400);
        denied(closed.download(), auth, 404);
        denied(inconsistent.download(), auth, 404);
        mvc.perform(get(ROOT).header("Authorization", auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(0));
        verifyNoInteractions(storage);
    }

    @Test
    void detailSeparatesCurrentProfileAndExactEvidence() throws Exception {
        var t = pending(100, true);
        db.update("""
                UPDATE business_profiles SET business_name='Renamed'
                WHERE id=(SELECT business_profile_id FROM verification_applications WHERE id=?)
                """, t.app());
        var response = mvc.perform(get(t.detail()).header("Authorization", auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentBusinessProfile.businessName").value("Renamed"))
                .andExpect(jsonPath("$.data.submission.submissionId").value(t.submission().toString()))
                .andExpect(jsonPath("$.data.submission.requirements[1].required").value(true))
                .andExpect(jsonPath("$.data.submission.requirements[2].required").value(false))
                .andExpect(jsonPath("$.data.submission.evidence[0].documentId").value(t.document().toString()))
                .andExpect(jsonPath("$.data.submission.evidence[2].documentType").value("UDYAM_CERTIFICATE"))
                .andReturn().getResponse().getContentAsString();
        safe(response);
        var snapshot = JsonMapper.builder().build().readTree(response).path("data").path("submission");
        assertFalse(snapshot.has("businessName"));
        assertEquals(snapshot.path("requirements").get(0).path("id"), snapshot.path("evidence").get(0).path("checklistItemId"));
        verifyNoInteractions(storage);
    }

    private void audit(Target t, String outcome) {
        var values = db.queryForList("""
                SELECT metadata::text FROM audit_events WHERE actor_user_id=? AND entity_id=?
                  AND entity_type='VERIFICATION_DOCUMENT' AND action='ADMIN_VERIFICATION_EVIDENCE_ACCESS'
                  AND metadata->>'applicationId'=? AND metadata->>'submissionId'=? AND created_at IS NOT NULL
                """, String.class, admin.getId(), t.document(), t.app().toString(), t.submission().toString());
        assertEquals(1, values.size());
        assertTrue(values.getFirst().contains(outcome));
        safe(values.getFirst());
    }

    @Test
    void verifiedDownloadAuditedWithoutChangingApplicationOrEvidence() throws Exception {
        var t = pending(100, false);
        var before = db.queryForMap("SELECT * FROM verification_applications WHERE id=?", t.app());
        var snapshot = db.queryForMap("SELECT * FROM verification_submissions WHERE id=?", t.submission());
        var membership = db.queryForList("SELECT * FROM verification_submission_documents WHERE submission_id=? ORDER BY id", t.submission());
        when(storage.openOriginal(any(), eq(digest))).thenAnswer(invocation -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            StoredDocumentMetadata original = invocation.getArgument(0);
            assertEquals("private_" + t.document(), original.objectKey());
            assertEquals(0, db.queryForObject("SELECT count(*) FROM audit_events WHERE entity_id=?", Integer.class, t.document()));
            return new ByteArrayInputStream(pdf);
        });
        mvc.perform(get(t.download()).header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(content().bytes(pdf))
                .andExpect(content().contentType("application/pdf"))
                .andExpect(header().string("Cache-Control", "private, no-store, max-age=0"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"verification-"+t.document()+".pdf\""));
        audit(t,"RETRIEVED");
        assertEquals(before, db.queryForMap("SELECT * FROM verification_applications WHERE id=?", t.app()));
        assertEquals(snapshot, db.queryForMap("SELECT * FROM verification_submissions WHERE id=?", t.submission()));
        assertEquals(membership, db.queryForList("SELECT * FROM verification_submission_documents WHERE submission_id=? ORDER BY id", t.submission()));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM verification_decisions WHERE verification_application_id=?", Integer.class, t.app()));
    }

    @Test
    void mismatchedScopeIsDeniedBeforeRetrieval() throws Exception {
        var a = pending(100, false);
        var b = pending(200, true);
        for (Target t : List.of(new Target(a.app(), b.submission(), b.document()),
                new Target(a.app(), a.submission(), b.document()),
                new Target(a.app(), UUID.randomUUID(), a.document()),
                new Target(a.app(), a.submission(), UUID.randomUUID()))) {
            denied(t.download(), auth, 404);
            audit(t, "OUT_OF_SCOPE");
        }
        verifyNoInteractions(storage);
    }

    @Test
    void snapshotCannotAssociateADocumentWithAnotherRequirement() {
        var app = draft();
        var doc = document(app, "GST_CERTIFICATE", null);
        var failure = assertThrows(DataIntegrityViolationException.class, () -> tx.executeWithoutResult(status -> {
            var submission = db.queryForObject("""
                    INSERT INTO verification_submissions(verification_application_id,submission_number,
                        submitted_by_user_id,checklist_version_id,submitted_at)
                    SELECT id,1,user_id,checklist_version_id,now() FROM verification_applications WHERE id=? RETURNING id
                    """, UUID.class, app);
            db.update("""
                    INSERT INTO verification_submission_documents(submission_id,verification_application_id,
                        verification_document_id,document_type) VALUES (?,?,?,'BUSINESS_CERTIFICATE')
                    """, submission, app, doc);
        }));
        assertTrue(failure.getMostSpecificCause().getMessage().contains("fk_vsd_document"));
        verifyNoInteractions(storage);
    }

    @Test
    void retiredChecklistRemainsPinnedAndAbsentOptionalEvidenceIsNotInvented() throws Exception {
        var t = pending(100, false);
        // Roll back catalog retirement to keep the other fixtures independent.
        tx.executeWithoutResult(status -> {
            db.update("UPDATE verification_checklist_versions SET status='RETIRED',retired_at=now() WHERE status='ACTIVE'");
            try {
                mvc.perform(get(t.detail()).header("Authorization", auth)).andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.submission.checklistVersionNumber").value(1))
                        .andExpect(jsonPath("$.data.submission.requirements[2].required").value(false))
                        .andExpect(jsonPath("$.data.submission.evidence[2]").doesNotExist());
            } catch (Exception failed) {
                throw new AssertionError(failed);
            }
            status.setRollbackOnly();
        });
    }

    @Test
    void replacementCannotSubstituteForSnapshotAndTypeMismatchIsConstrained() throws Exception {
        var t = pending(100, false);
        // V14 only allows replacement in a draft. Simulate later activity in this isolated fixture.
        UUID newer = tx.execute(status -> {
            db.update("UPDATE verification_applications SET status='DRAFT',submitted_at=NULL WHERE id=?", t.app());
            db.update("UPDATE verification_documents SET document_status='REPLACED',replaced_at=now() WHERE id=?", t.document());
            UUID id = document(t.app(), "BUSINESS_CERTIFICATE", t.document());
            db.update("UPDATE verification_applications SET status='PENDING',submitted_at=to_timestamp(100) WHERE id=?", t.app());
            return id;
        });
        assertThrows(DataIntegrityViolationException.class, () -> db.update("""
                UPDATE verification_submission_documents SET document_type='UDYAM_CERTIFICATE'
                WHERE verification_document_id=?
                """, t.document()));
        mvc.perform(get(t.detail()).header("Authorization", auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.submission.evidence[0].documentId").value(t.document().toString()));
        denied(new Target(t.app(), t.submission(), newer).download(), auth, 404);
        denied(t.download(), auth, 502);
        audit(t,"UNAVAILABLE");
        verifyNoInteractions(storage);
    }

    @ParameterizedTest
    @ValueSource(strings = {"unavailable","digest","size","revoked","closed"})
    void failedRetrievalCannotReleaseBytesOrReportSuccess(String scenario) throws Exception {
        var t = pending(100, false);
        when(storage.openOriginal(any(), eq(digest))).thenAnswer(invocation -> {
            var bytes = pdf.clone();
            switch (scenario) {
                case "unavailable" -> throw new DocumentStorageException(DocumentStorageException.Reason.UNAVAILABLE);
                case "digest" -> bytes[0] ^= 1;
                case "size" -> bytes = Arrays.copyOf(bytes, bytes.length + 1);
                case "revoked" -> db.update("UPDATE users SET is_active=false WHERE id=?", admin.getId());
                case "closed" -> db.update("UPDATE verification_applications SET status='REJECTED',reviewed_at=now() WHERE id=?", t.app());
            }
            return new ByteArrayInputStream(bytes);
        });
        int expected = switch (scenario) {
            case "revoked" -> 403;
            case "closed" -> 404;
            default -> 502;
        };
        denied(t.download(), auth, expected);
        audit(t, expected == 403 ? "ACCESS_REVOKED" : expected == 404 ? "OUT_OF_SCOPE" : "UNAVAILABLE");
        verify(storage, times(1)).openOriginal(any(), eq(digest));
    }

    @Test
    void auditWriteFailurePreventsDownload() throws Exception {
        var t = pending(100, false);
        when(storage.openOriginal(any(), eq(digest))).thenReturn(new ByteArrayInputStream(pdf));
        db.execute("ALTER TABLE audit_events ADD CONSTRAINT test_reject_event CHECK (false) NOT VALID");
        try {
            denied(t.download(), auth, 500);
        } finally {
            db.execute("ALTER TABLE audit_events DROP CONSTRAINT test_reject_event");
        }
    }
}
