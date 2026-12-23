package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.businessverification.storage.DocumentStorageService;
import com.creatorcommerce.platform.businessverification.validation.PdfFixture;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.entity.UserRole;
import com.creatorcommerce.platform.identity.repository.UserRepository;
import com.creatorcommerce.platform.identity.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.security.MessageDigest;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"business-verification.documents.enabled=false", "spring.jpa.hibernate.ddl-auto=validate"})
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
public abstract class DecisionFixture {
    @Container
    protected static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName("decisions").withPassword(UUID.randomUUID().toString());

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("jwt.secret", () -> Base64.getEncoder().encodeToString(new byte[32]));
        properties.add("jwt.expiration-ms", () -> 600000L);
        properties.add("social.token-encryption-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
    }

    @Autowired protected MockMvc mvc;
    @Autowired protected JdbcTemplate db;
    @Autowired protected TransactionTemplate tx;
    @Autowired protected UserRepository users;
    @Autowired protected JwtService jwt;
    @MockitoBean protected DocumentStorageService storage;
    protected User admin, owner;
    protected UUID app, submission;
    protected byte[] pdf;
    protected static final String ROOT = "/api/admin/business-verification/applications/";
    protected static final String OWNER = "/api/business/verification";
    protected static final String APPROVE = "{\"decision\":\"APPROVED\"}";
    protected static final String REJECT = "{\"decision\":\"REJECTED\",\"remarks\":\"  Please replace GST  \"}";

    protected User user(UserRole role) {
        return users.saveAndFlush(new User("Fixture", UUID.randomUUID() + "@example.test", "unused", role));
    }

    protected String auth(User actor) {
        return "Bearer " + jwt.generateToken(actor);
    }

    protected String url() {
        return ROOT + app + "/submissions/" + submission + "/decisions";
    }

    protected ResultActions decide(User actor, String body) throws Exception {
        return mvc.perform(post(url()).header("Authorization", auth(actor)).contentType("application/json").content(body));
    }

    @BeforeEach
    protected void prepare() throws Exception {
        try (var connection = db.getDataSource().getConnection()) {
            assertEquals(POSTGRES.getJdbcUrl(), connection.getMetaData().getURL());
            assertEquals(17, connection.getMetaData().getDatabaseMajorVersion());
        }
        admin = user(UserRole.ADMIN);
        owner = user(UserRole.BUSINESS_OWNER);
        pdf = PdfFixture.synthetic(null);
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(pdf));
        app = db.queryForObject("""
                WITH p AS (INSERT INTO business_profiles(user_id,business_name) VALUES (?,'Fixture') RETURNING *)
                INSERT INTO verification_applications(user_id,business_profile_id,account_type,status,checklist_version_id)
                SELECT user_id,p.id,'BUSINESS','DRAFT',v.id FROM p,verification_checklist_versions v
                WHERE v.status='ACTIVE' RETURNING id
                """, UUID.class, owner.getId());
        for (String type : List.of("BUSINESS_CERTIFICATE", "GST_CERTIFICATE")) {
            db.update("""
                    INSERT INTO verification_documents(verification_application_id,document_type,file_name,object_key,
                        content_type,size_bytes,document_status,storage_provider,provider_asset_id,resource_type,
                        delivery_type,content_sha256)
                    VALUES (?,?,'fixture.pdf',?,'application/pdf',?,'ACTIVE','CLOUDINARY',?,'image','authenticated',?)
                    """, app, type, "private_" + UUID.randomUUID(), pdf.length, "asset_" + UUID.randomUUID(), digest);
        }
        mvc.perform(post(OWNER + "/applications/" + app + "/submit").header("Authorization", auth(owner)))
                .andExpect(status().isOk());
        submission = db.queryForObject("SELECT id FROM verification_submissions WHERE verification_application_id=?",
                UUID.class, app);
    }

    protected void assertCounts(int count) {
        assertEquals(count, db.queryForObject("SELECT count(*) FROM verification_decisions WHERE submission_id=?",
                Integer.class, submission));
        assertEquals(count, db.queryForObject("""
                SELECT count(*) FROM audit_events WHERE entity_type='VERIFICATION_DECISION'
                AND metadata->>'submissionId' = ?
                """, Integer.class, submission.toString()));
    }
}
