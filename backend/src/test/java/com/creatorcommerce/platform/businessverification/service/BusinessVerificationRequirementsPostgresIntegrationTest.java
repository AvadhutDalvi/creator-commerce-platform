package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.business.repository.BusinessProfileRepository;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.entity.UserRole;
import com.creatorcommerce.platform.identity.repository.UserRepository;
import com.creatorcommerce.platform.identity.security.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class BusinessVerificationRequirementsPostgresIntegrationTest {
    private static final String BASE = "/api/business/verification";
    private static final String DATABASE = "verification_requirements_test";
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName(DATABASE).withPassword(UUID.randomUUID().toString());

    @DynamicPropertySource
    static void isolatedPostgres(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        String signingKey = Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(64));
        String encryptionKey = Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32));
        properties.add("jwt.secret", () -> signingKey);
        properties.add("jwt.expiration-ms", () -> 3600000L);
        properties.add("social.token-encryption-key", () -> encryptionKey);
    }

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private BusinessProfileRepository profiles;
    @Autowired private JwtService jwt;

    @Test
    void freshCatalogFlowsThroughPreviewDraftCurrentHistoryAndRotation() throws Exception {
        try (var connection = jdbc.getDataSource().getConnection()) {
            assertEquals(POSTGRES.getJdbcUrl(), connection.getMetaData().getURL());
            assertEquals(17, connection.getMetaData().getDatabaseMajorVersion());
            assertEquals(DATABASE, connection.getCatalog());
        }
        User owner = owner();
        JsonNode preview = data(owner, get(BASE + "/requirements"), 200);
        assertEquals("ACTIVE_CHECKLIST", preview.path("source").asString());
        assertTrue(preview.path("applicationId").isNull());
        assertEquals(1, preview.path("versionNumber").asInt());
        assertEquals("Business Verification Requirements", preview.path("title").asString());
        assertFalse(preview.path("description").asString().isBlank());
        assertCatalog(preview.path("items"));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM verification_applications", Integer.class));

        JsonNode draft = data(owner, post(BASE + "/applications"), 201);
        assertEquals(preview.path("checklistVersionId"), draft.path("checklistVersion").path("id"));
        assertCatalog(draft.path("checklistVersion").path("items"));
        assertCatalog(data(owner, get(BASE + "/current"), 200).path("application").path("checklistVersion").path("items"));
        assertCatalog(data(owner, get(BASE + "/applications"), 200).get(0).path("checklistVersion").path("items"));

        jdbc.update("UPDATE verification_checklist_versions SET status='RETIRED', retired_at=now() WHERE status='ACTIVE'");
        assertFalse(data(owner, get(BASE + "/current"), 200).path("checklistAvailable").asBoolean());
        assertEquals(preview.path("items"), data(owner, get(BASE + "/requirements"), 200).path("items"));

        UUID next = UUID.randomUUID();
        jdbc.update("INSERT INTO verification_checklist_versions (id, version_number, title) VALUES (?, 2, 'Next')", next);
        jdbc.update("""
                INSERT INTO verification_checklist_items
                    (checklist_version_id, document_type, display_name, description, is_required, display_order)
                SELECT ?, document_type, display_name, description, is_required, display_order
                FROM verification_checklist_items WHERE checklist_version_id = ?
                """, next, UUID.fromString(preview.path("checklistVersionId").asString()));
        jdbc.update("UPDATE verification_checklist_versions SET status='ACTIVE', activated_at=now() WHERE id=?", next);
        JsonNode pinned = data(owner, get(BASE + "/requirements"), 200);
        assertEquals("APPLICATION_CHECKLIST", pinned.path("source").asString());
        assertEquals(draft.path("id"), pinned.path("applicationId"));
        assertEquals(preview.path("checklistVersionId"), pinned.path("checklistVersionId"));
        assertCatalog(pinned.path("items"));
        assertEquals(next.toString(), data(owner(), get(BASE + "/requirements"), 200).path("checklistVersionId").asString());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM verification_applications", Integer.class));
    }

    private User owner() {
        User owner = new User("Owner", UUID.randomUUID() + "@example.test", "unused", UserRole.BUSINESS_OWNER);
        owner.setActive(true);
        users.saveAndFlush(owner);
        profiles.saveAndFlush(new BusinessProfile(owner, "Fixture", null, null, null, null, null));
        return owner;
    }

    private JsonNode data(User owner, MockHttpServletRequestBuilder request, int expectedStatus) throws Exception {
        var response = mvc.perform(request.header("Authorization", "Bearer " + jwt.generateToken(owner)))
                .andReturn().getResponse();
        assertEquals(expectedStatus, response.getStatus());
        JsonNode body = JsonMapper.builder().build().readTree(response.getContentAsString());
        assertTrue(body.path("success").asBoolean());
        assertFalse(body.path("message").asString().isBlank());
        assertTrue(body.has("timestamp"));
        return body.path("data");
    }

    private void assertCatalog(JsonNode items) {
        assertEquals(3, items.size());
        String[] codes = {"BUSINESS_CERTIFICATE", "GST_CERTIFICATE", "UDYAM_CERTIFICATE"};
        for (int i = 0; i < codes.length; i++) {
            JsonNode item = items.get(i);
            assertEquals(codes[i], item.path("documentType").asString());
            assertEquals(i + 1, item.path("displayOrder").asInt());
            assertTrue(item.path("required").isBoolean());
            assertEquals(i < 2, item.path("required").asBoolean());
            assertEquals(i < 2 ? "MANDATORY" : "OPTIONAL", item.path("requirementType").asString());
            assertFalse(item.path("displayName").asString().isBlank());
            assertFalse(item.path("description").asString().isBlank());
        }
    }
}
