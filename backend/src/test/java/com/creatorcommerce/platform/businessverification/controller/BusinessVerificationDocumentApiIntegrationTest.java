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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.ByteArrayInputStream;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static com.creatorcommerce.platform.businessverification.storage.DocumentStorageException.Reason.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "business-verification.documents.enabled=true")
@AutoConfigureMockMvc(print = org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint.NONE)
@DirtiesContext
@Testcontainers(disabledWithoutDocker = true)
class BusinessVerificationDocumentApiIntegrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName("bv_document_api").withPassword(UUID.randomUUID().toString());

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
    private static final String TYPE = "GST_CERTIFICATE";
    private static final String ROOT = "/api/business/verification/applications/";
    @Autowired private MockMvc mvc;
    @Autowired private jakarta.servlet.MultipartConfigElement multipartLimits;
    @Autowired private VerificationApplicationRepository applications;
    @Autowired private VerificationDocumentUploadOperationRepository operations;
    @Autowired private UserRepository users;
    @Autowired private JwtService jwt;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private DocumentStorageService storage;
    private final UUID key = UUID.randomUUID();
    private VerificationApplication app;
    private String bearer;
    private String base;
    private byte[] pdf;

    @BeforeEach
    void setup() throws Exception {
        try (var connection = jdbc.getDataSource().getConnection()) {
            assertEquals(POSTGRES.getJdbcUrl(), connection.getMetaData().getURL());
            assertEquals(17, connection.getMetaData().getDatabaseMajorVersion());
        }
        app = newDraft();
        base = ROOT + app.getId();
        bearer = token(app);
        pdf = PdfFixture.synthetic(null);
        when(storage.upload(anyString(), any())).thenAnswer(inv ->
                new StoredDocumentMetadata("CLOUDINARY", UUID.randomUUID().toString(), inv.getArgument(0),
                        "image", "authenticated", "pdf", pdf.length));
    }

    private String token(VerificationApplication application) {
        return "Bearer " + jwt.generateToken(users.findById(application.getUser().getId()).orElseThrow());
    }

    private MockMultipartHttpServletRequestBuilder upload(UUID id, byte[] bytes) {
        return multipart(base + "/documents").file("file", bytes)
                .param("documentType", TYPE).header("Idempotency-Key", id);
    }

    private MockMultipartHttpServletRequestBuilder request(UUID id, byte[] bytes) {
        return multipart(base + "/documents").file(new MockMultipartFile("file", "proof.pdf", "application/pdf", bytes))
                .param("documentType", TYPE).header("Idempotency-Key", id).header("Authorization", bearer);
    }

    private ResultActions read(String path, String auth) throws Exception {
        return mvc.perform(get(path).header("Authorization", auth));
    }

    private UUID create() throws Exception {
        var response = mvc.perform(request(key, pdf)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETED"))
                .andExpect(jsonPath("$.data.length()").value(3)).andReturn().getResponse().getContentAsString();
        var op = operations.findByVerificationApplicationIdAndIdempotencyKey(app.getId(), key).orElseThrow();
        assertFalse(response.contains(op.getObjectKey()));
        assertFalse(response.contains(op.getProviderAssetId()));
        assertTrue(response.contains(op.getId().toString()));
        return op.getVerificationDocument().getId();
    }

    @Test
    void ownerCanReplayListInspectAndDownloadOriginal() throws Exception {
        UUID document = create();
        var op = operations.findByVerificationApplicationIdAndIdempotencyKey(app.getId(), key).orElseThrow();
        mvc.perform(request(key, pdf)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.documentId").value(document.toString()));
        byte[] changed = java.util.Arrays.copyOf(pdf, pdf.length + 1);
        changed[pdf.length] = '\n';
        mvc.perform(request(key, changed)).andExpect(status().isConflict());
        verify(storage).upload(anyString(), any());
        var list = read(base + "/documents", bearer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].fileName").value("proof.pdf"))
                .andExpect(jsonPath("$.data[0].documentType").value(TYPE))
                .andExpect(jsonPath("$.data[0].sizeBytes").value(pdf.length))
                .andExpect(jsonPath("$.data[0].uploadedAt").exists())
                .andExpect(jsonPath("$.data[0].length()").value(7)).andReturn().getResponse().getContentAsString();
        assertFalse(list.contains(op.getObjectKey()));
        assertFalse(list.contains(op.getProviderAssetId()));
        read(base + "/upload-operations/" + op.getId(), bearer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.documentId").value(document.toString()))
                .andExpect(jsonPath("$.data.length()").value(3));
        when(storage.openOriginal(any(), eq(op.getContentSha256()))).thenAnswer(inv -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            StoredDocumentMetadata asset = inv.getArgument(0);
            assertEquals(op.getObjectKey(), asset.objectKey());
            return new ByteArrayInputStream(pdf);
        });
        read(base + "/documents/" + document + "/download", bearer).andExpect(status().isOk())
                .andExpect(content().bytes(pdf)).andExpect(content().contentType("application/pdf"))
                .andExpect(header().string("Cache-Control", "private, no-store, max-age=0"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"verification-" + document + ".pdf\""))
                .andExpect(header().string("Content-Length", Integer.toString(pdf.length)))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
    }

    @Test
    void rejectsForeignApplicationAndSubstitutedChildIds() throws Exception {
        var doc = create();
        var op = operations.findByVerificationApplicationIdAndIdempotencyKey(app.getId(), key).orElseThrow();
        var other = newDraft();
        var otherToken = token(other);
        for (String path : List.of("/documents/" + doc + "/download", "/upload-operations/" + op.getId())) {
            read(base + path, otherToken).andExpect(status().isNotFound());
            read(ROOT + other.getId() + path, otherToken).andExpect(status().isNotFound());
        }
        read(base + "/documents", otherToken).andExpect(status().isNotFound());
        bearer = otherToken;
        mvc.perform(request(key, pdf)).andExpect(status().isNotFound());
        base = ROOT + other.getId();
        mvc.perform(request(key, pdf).param("expectedDocumentId", doc.toString())).andExpect(status().isConflict());
        verify(storage).upload(anyString(), any());
        verify(storage, never()).openOriginal(any(), anyString());
    }

    @Test
    void jwtRoleAndCurrentAccountAreBothRequired() throws Exception {
        var owner = users.findById(app.getUser().getId()).orElseThrow();
        owner.setRole(UserRole.CREATOR);
        var creator = "Bearer " + jwt.generateToken(owner);
        for (String suffix : List.of("/documents", "/documents/" + key + "/download", "/upload-operations/" + key)) {
            mvc.perform(get(base + suffix)).andExpect(status().isUnauthorized());
            read(base + suffix, creator).andExpect(status().isForbidden());
        }
        mvc.perform(upload(key, pdf)).andExpect(status().isUnauthorized());
        mvc.perform(upload(key, pdf).header("Authorization", creator)).andExpect(status().isForbidden());
        users.saveAndFlush(owner);
        read(base + "/documents", bearer).andExpect(status().isForbidden());
        owner.setRole(UserRole.BUSINESS_OWNER);
        owner.setActive(false);
        users.saveAndFlush(owner);
        mvc.perform(request(key, pdf)).andExpect(status().isForbidden());
        read(base + "/documents/" + key + "/download", bearer).andExpect(status().isForbidden());
        read(base + "/upload-operations/" + key, bearer).andExpect(status().isForbidden());
        verifyNoInteractions(storage);
    }

    @Test
    void failedReplacementPreservesOriginalAndHistoryCannotBeDownloaded() throws Exception {
        UUID original = create();
        doThrow(new DocumentStorageException(REJECTED)).doAnswer(inv ->
                new StoredDocumentMetadata("CLOUDINARY", UUID.randomUUID().toString(), inv.getArgument(0),
                        "image", "authenticated", "pdf", pdf.length)).when(storage).upload(anyString(), any());
        mvc.perform(request(UUID.randomUUID(), pdf).param("expectedDocumentId", original.toString()))
                .andExpect(status().isBadGateway()).andExpect(jsonPath("$.data.status").value("FAILED"));
        read(base + "/documents", bearer).andExpect(jsonPath("$.data[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.data[0].documentId").value(original.toString()));
        mvc.perform(request(UUID.randomUUID(), pdf).param("expectedDocumentId", original.toString()))
                .andExpect(status().isOk());
        read(base + "/documents", bearer).andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].replacesDocumentId").value(original.toString()))
                .andExpect(jsonPath("$.data[1].status").value("REPLACED"));
        read(base + "/documents/" + original + "/download", bearer).andExpect(status().isNotFound());
        verify(storage, never()).openOriginal(any(), anyString());
    }

    @Test
    void closedDraftAndMissingResources() throws Exception {
        jdbc.update("UPDATE verification_applications SET status='PENDING',submitted_at=now() WHERE id=?", app.getId());
        mvc.perform(request(key, pdf)).andExpect(status().isConflict());
        read(base + "/documents/" + key + "/download", bearer).andExpect(status().isNotFound());
        read(base + "/upload-operations/" + key, bearer).andExpect(status().isNotFound());
        read(ROOT + key + "/documents", bearer).andExpect(status().isNotFound());
        verifyNoInteractions(storage);
    }

    @Test
    void storageErrorsDoNotLeak() throws Exception {
        UUID doc = create();
        when(storage.openOriginal(any(), anyString())).thenThrow(new DocumentStorageException(INTEGRITY_FAILURE));
        read(base + "/documents/" + doc + "/download", bearer).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value("Document retrieval unavailable"))
                .andExpect(header().doesNotExist("Content-Disposition"));
        doThrow(new DocumentStorageException(TIMEOUT)).when(storage).upload(anyString(), any());
        UUID retry = UUID.randomUUID();
        mvc.perform(request(retry, pdf).param("expectedDocumentId", doc.toString())).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.status").value("RECONCILIATION_REQUIRED"));
        var op = operations.findByVerificationApplicationIdAndIdempotencyKey(app.getId(), retry).orElseThrow();
        String body = read(base + "/upload-operations/" + op.getId(), bearer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RECONCILIATION_REQUIRED"))
                .andReturn().getResponse().getContentAsString();
        assertFalse(body.contains("TIMEOUT") || body.contains(op.getObjectKey()) || body.contains("http"));
    }

    @Test
    void acceptsFiveMiBWithRoomForMultipartOverhead() throws Exception {
        int limit = 5 * 1024 * 1024;
        assertEquals(limit, multipartLimits.getMaxFileSize());
        assertTrue(multipartLimits.getMaxRequestSize() > limit);
        int trailer = new String(pdf, java.nio.charset.StandardCharsets.ISO_8859_1).lastIndexOf("startxref");
        assertTrue(trailer > 0);
        byte[] padded = java.util.Arrays.copyOf(pdf, limit);
        int tail = limit - (pdf.length - trailer);
        java.util.Arrays.fill(padded, trailer, tail, (byte) ' ');
        padded[tail - 1] = '\n';
        System.arraycopy(pdf, trailer, padded, tail, pdf.length - trailer);
        pdf = padded;
        create();
        read(base + "/documents", bearer).andExpect(jsonPath("$.data[0].sizeBytes").value(limit));
    }

    @Test
    void invalidFilesAndFieldsNeverReachStorage() throws Exception {
        mvc.perform(multipart(base + "/documents").file("file", pdf).param("documentType", TYPE)
                .header("Authorization", bearer).header("Idempotency-Key", "invalid")).andExpect(status().isBadRequest());
        for (byte[] bad : List.of(new byte[0], "%PDF-1.7 broken %%EOF".getBytes(), PdfFixture.synthetic("locked"))) {
            mvc.perform(request(key, bad)).andExpect(status().isBadRequest());
        }
        mvc.perform(request(key, new byte[5242881])).andExpect(status().is(413));
        mvc.perform(upload(key, pdf).header("Authorization", bearer)).andExpect(status().isUnsupportedMediaType());
        mvc.perform(post(base + "/documents").contentType("application/json").header("Authorization", bearer))
                .andExpect(status().isUnsupportedMediaType());
        mvc.perform(multipart(base + "/documents").param("documentType", TYPE)
                .header("Authorization", bearer).header("Idempotency-Key", key)).andExpect(status().isBadRequest());
        mvc.perform(multipart(base + "/documents").file("file", pdf).param("documentType", TYPE)
                .header("Authorization", bearer)).andExpect(status().isBadRequest());
        mvc.perform(request(key, pdf).param("expectedDocumentId", "bad")).andExpect(status().isBadRequest());
        read(ROOT + "bad/documents", bearer).andExpect(status().isBadRequest());
        for (String name : List.of("proof.pdf", "unsafe\r\nX-Injected: yes.pdf")) {
            mvc.perform(multipart(base + "/documents").file(new MockMultipartFile("file", name, "application/pdf", pdf))
                    .param("documentType", name.equals("proof.pdf") ? "OTHER" : TYPE)
                    .header("Authorization", bearer).header("Idempotency-Key", key))
                    .andExpect(status().isBadRequest()).andExpect(header().doesNotExist("X-Injected"));
        }
        verifyNoInteractions(storage);
    }
}
