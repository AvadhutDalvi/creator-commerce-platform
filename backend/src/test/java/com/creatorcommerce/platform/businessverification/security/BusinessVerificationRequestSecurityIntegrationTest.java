package com.creatorcommerce.platform.businessverification.security;

import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.business.repository.BusinessProfileRepository;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.entity.UserRole;
import com.creatorcommerce.platform.identity.repository.UserRepository;
import com.creatorcommerce.platform.identity.security.JwtService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * End-to-end HTTP security integration tests using the real Spring Security filter chain,
 * JWT authentication, GlobalExceptionHandler, services, and an isolated PostgreSQL 17 Testcontainer.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class BusinessVerificationRequestSecurityIntegrationTest {

    private static final String DATABASE_NAME = "bv_security_it";
    private static final String DATABASE_USERNAME = "bv_sec_"
            + UUID.randomUUID().toString().replace("-", "");
    private static final String DATABASE_PASSWORD = UUID.randomUUID() + "-" + UUID.randomUUID();
    private static final String TEST_JWT_KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private static final String TEST_ENCRYPTION_KEY = Base64.getEncoder().encodeToString(new byte[32]);

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName(DATABASE_NAME)
            .withUsername(DATABASE_USERNAME)
            .withPassword(DATABASE_PASSWORD);

    @DynamicPropertySource
    static void isolatedPostgres(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("jwt.secret", () -> TEST_JWT_KEY);
        properties.add("jwt.expiration-ms", () -> 600_000L);
        properties.add("social.token-encryption-key", () -> TEST_ENCRYPTION_KEY);
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository userRepository;
    @Autowired private BusinessProfileRepository businessProfileRepository;
    @Autowired private JwtService jwtService;

    private JsonMapper jsonMapper;

    @BeforeEach
    void setup() throws SQLException {
        assertDisposablePostgresDatasource();
        jsonMapper = JsonMapper.builder().build();
        jdbc.update("UPDATE verification_checklist_versions SET status = 'RETIRED', retired_at = CURRENT_TIMESTAMP "
                + "WHERE status = 'ACTIVE'");
    }

    @Test
    void submitRequiresCurrentOwnerAndEmptyRequest() throws Exception {
        var owner = createUser(UserRole.BUSINESS_OWNER, true);
        var profile = createBusinessProfile(owner, "Submission");
        var other = createUser(UserRole.BUSINESS_OWNER, true);
        createBusinessProfile(other, "Other");
        var app = jdbc.queryForObject("""
                INSERT INTO verification_applications(user_id, business_profile_id, account_type, status)
                VALUES (?, ?, 'BUSINESS', 'DRAFT') RETURNING id
                """, UUID.class, owner.getId(), profile.getId());
        String url = "/api/business/verification/applications/" + app + "/submit";
        assertEquals(401, mockMvc.perform(post(url)).andReturn().getResponse().getStatus());
        assertEquals(401, mockMvc.perform(post(url).header("Authorization", "Bearer invalid"))
                .andReturn().getResponse().getStatus());
        for (var role : List.of(UserRole.CREATOR, UserRole.ADMIN)) {
            assertEquals(403, mockMvc.perform(post(url).header("Authorization",
                    "Bearer " + jwtService.generateToken(createUser(role, true)))).andReturn().getResponse().getStatus());
        }
        assertEquals(404, mockMvc.perform(post(url).header("Authorization", "Bearer " + jwtService.generateToken(other)))
                .andReturn().getResponse().getStatus());
        String auth = "Bearer " + jwtService.generateToken(owner);
        assertEquals(404, mockMvc.perform(post(url.replace(app.toString(), UUID.randomUUID().toString()))
                .header("Authorization", auth)).andReturn().getResponse().getStatus());
        assertEquals(400, mockMvc.perform(post(url.replace(app.toString(), "invalid"))
                .header("Authorization", auth)).andReturn().getResponse().getStatus());
        assertEquals(400, mockMvc.perform(post(url).header("Authorization", auth)
                .contentType("application/json").content("{\"documentIds\":[]}")).andReturn().getResponse().getStatus());
        var invalid = mockMvc.perform(post(url).header("Authorization", auth)).andReturn().getResponse();
        assertEquals(409, invalid.getStatus());
        assertSafeErrorBody(invalid.getContentAsString());
        owner.setActive(false);
        userRepository.saveAndFlush(owner);
        assertEquals(403, mockMvc.perform(post(url).header("Authorization", auth)).andReturn().getResponse().getStatus());
        owner.setActive(true);
        owner.setRole(UserRole.CREATOR);
        userRepository.saveAndFlush(owner);
        assertEquals(403, mockMvc.perform(post(url).header("Authorization", auth)).andReturn().getResponse().getStatus());
    }

    @Test
    void unauthenticatedAndInvalidJwtRequestsReturn401() throws Exception {
        assertEquals(401, mockMvc.perform(post("/api/business/verification/applications"))
                .andReturn().getResponse().getStatus());
        assertEquals(401, mockMvc.perform(get("/api/business/verification/current"))
                .andReturn().getResponse().getStatus());
        assertEquals(401, mockMvc.perform(get("/api/business/verification/applications"))
                .andReturn().getResponse().getStatus());

        User owner = createUser(UserRole.BUSINESS_OWNER, true);
        String malformed = "not-a-jwt";
        String expired = new JwtService(TEST_JWT_KEY, -60_000L).generateToken(owner);
        String roleless = rolelessToken(owner.getId());

        for (String token : List.of(malformed, expired, roleless)) {
            assertEquals(401, mockMvc.perform(post("/api/business/verification/applications")
                            .header("Authorization", "Bearer " + token))
                    .andReturn().getResponse().getStatus());
            assertEquals(401, mockMvc.perform(get("/api/business/verification/current")
                            .header("Authorization", "Bearer " + token))
                    .andReturn().getResponse().getStatus());
            assertEquals(401, mockMvc.perform(get("/api/business/verification/applications")
                            .header("Authorization", "Bearer " + token))
                    .andReturn().getResponse().getStatus());
        }
    }

    @Test
    void nonBusinessOwnerAndStaleInactiveOrDemotedUserTokensReturn403() throws Exception {
        createActiveChecklistVersion("Security Checklist", "REG_CERT");

        User creator = createUser(UserRole.CREATOR, true);
        String creatorToken = jwtService.generateToken(creator);
        assertEquals(403, mockMvc.perform(post("/api/business/verification/applications")
                        .header("Authorization", "Bearer " + creatorToken))
                .andReturn().getResponse().getStatus());
        assertEquals(403, mockMvc.perform(get("/api/business/verification/current")
                        .header("Authorization", "Bearer " + creatorToken))
                .andReturn().getResponse().getStatus());
        assertEquals(403, mockMvc.perform(get("/api/business/verification/applications")
                        .header("Authorization", "Bearer " + creatorToken))
                .andReturn().getResponse().getStatus());

        User admin = createUser(UserRole.ADMIN, true);
        String adminToken = jwtService.generateToken(admin);
        assertEquals(403, mockMvc.perform(post("/api/business/verification/applications")
                        .header("Authorization", "Bearer " + adminToken))
                .andReturn().getResponse().getStatus());

        // Issue a valid BUSINESS_OWNER JWT, then deactivate user in DB -> persisted check must return 403
        User deactivatedOwner = createUser(UserRole.BUSINESS_OWNER, true);
        createBusinessProfile(deactivatedOwner, "Deactivated Co");
        String deactivatedToken = jwtService.generateToken(deactivatedOwner);
        deactivatedOwner.setActive(false);
        userRepository.saveAndFlush(deactivatedOwner);

        MvcResult inactiveResult = mockMvc.perform(post("/api/business/verification/applications")
                        .header("Authorization", "Bearer " + deactivatedToken))
                .andReturn();
        assertEquals(403, inactiveResult.getResponse().getStatus(), inactiveResult.getResponse().getContentAsString());
        assertEquals(403, mockMvc.perform(get("/api/business/verification/current")
                        .header("Authorization", "Bearer " + deactivatedToken))
                .andReturn().getResponse().getStatus());
        assertEquals(403, mockMvc.perform(get("/api/business/verification/applications")
                        .header("Authorization", "Bearer " + deactivatedToken))
                .andReturn().getResponse().getStatus());

        // Issue a valid BUSINESS_OWNER JWT, then demote persisted role in DB to CREATOR -> must return 403
        User demotedOwner = createUser(UserRole.BUSINESS_OWNER, true);
        createBusinessProfile(demotedOwner, "Demoted Co");
        String staleOwnerToken = jwtService.generateToken(demotedOwner);
        demotedOwner.setRole(UserRole.CREATOR);
        userRepository.saveAndFlush(demotedOwner);

        MvcResult demotedResult = mockMvc.perform(post("/api/business/verification/applications")
                        .header("Authorization", "Bearer " + staleOwnerToken))
                .andReturn();
        assertEquals(403, demotedResult.getResponse().getStatus(), demotedResult.getResponse().getContentAsString());
        assertEquals(403, mockMvc.perform(get("/api/business/verification/current")
                        .header("Authorization", "Bearer " + staleOwnerToken))
                .andReturn().getResponse().getStatus());
    }

    @Test
    void draftCreationReturns201AndEnforcesConflictsAnd503MissingChecklist() throws Exception {
        User ownerNoChecklist = createUser(UserRole.BUSINESS_OWNER, true);
        createBusinessProfile(ownerNoChecklist, "No Checklist Biz");
        String noChecklistToken = jwtService.generateToken(ownerNoChecklist);

        MvcResult missingChecklistResult = mockMvc.perform(post("/api/business/verification/applications")
                        .header("Authorization", "Bearer " + noChecklistToken))
                .andReturn();
        assertEquals(503, missingChecklistResult.getResponse().getStatus(),
                missingChecklistResult.getResponse().getContentAsString());
        assertSafeErrorBody(missingChecklistResult.getResponse().getContentAsString());

        UUID checklistId = createActiveChecklistVersion("MVP Business Checklist", "BUSINESS_REG");

        // Owner A creates draft -> 201 Created; second attempt (DRAFT conflict) -> 409 Conflict
        User ownerA = createUser(UserRole.BUSINESS_OWNER, true);
        BusinessProfile profileA = createBusinessProfile(ownerA, "Draft Co");
        String tokenA = jwtService.generateToken(ownerA);

        MvcResult createdResult = mockMvc.perform(post("/api/business/verification/applications")
                        .header("Authorization", "Bearer " + tokenA))
                .andReturn();
        assertEquals(201, createdResult.getResponse().getStatus(), createdResult.getResponse().getContentAsString());

        JsonNode createdJson = jsonMapper.readTree(createdResult.getResponse().getContentAsString());
        assertTrue(createdJson.path("success").asBoolean());
        JsonNode data = createdJson.path("data");
        assertEquals(profileA.getId().toString(), data.path("businessProfileId").asString());
        assertEquals("BUSINESS", data.path("accountType").asString());
        assertEquals("DRAFT", data.path("status").asString());
        assertTrue(data.path("submittedAt").isNull());
        assertEquals(checklistId.toString(), data.path("checklistVersion").path("id").asString());
        assertEquals(1, data.path("checklistVersion").path("items").size());

        MvcResult draftConflict = mockMvc.perform(post("/api/business/verification/applications")
                        .header("Authorization", "Bearer " + tokenA))
                .andReturn();
        assertEquals(409, draftConflict.getResponse().getStatus());
        assertSafeErrorBody(draftConflict.getResponse().getContentAsString());

        // Owner B has PENDING -> 409 Conflict
        User ownerB = createUser(UserRole.BUSINESS_OWNER, true);
        BusinessProfile profileB = createBusinessProfile(ownerB, "Pending Co");
        insertHistoricalApplication(ownerB.getId(), profileB.getId(), checklistId,
                "PENDING", Instant.now().minusSeconds(60), null);
        String tokenB = jwtService.generateToken(ownerB);

        MvcResult pendingConflict = mockMvc.perform(post("/api/business/verification/applications")
                        .header("Authorization", "Bearer " + tokenB))
                .andReturn();
        assertEquals(409, pendingConflict.getResponse().getStatus());
        assertSafeErrorBody(pendingConflict.getResponse().getContentAsString());

        // Owner C is already APPROVED -> 409 Conflict
        User ownerC = createUser(UserRole.BUSINESS_OWNER, true);
        BusinessProfile profileC = createBusinessProfile(ownerC, "Approved Co");
        insertHistoricalApplication(ownerC.getId(), profileC.getId(), checklistId,
                "APPROVED", Instant.now().minusSeconds(120), Instant.now().minusSeconds(60));
        String tokenC = jwtService.generateToken(ownerC);

        MvcResult approvedConflict = mockMvc.perform(post("/api/business/verification/applications")
                        .header("Authorization", "Bearer " + tokenC))
                .andReturn();
        assertEquals(409, approvedConflict.getResponse().getStatus());
        assertSafeErrorBody(approvedConflict.getResponse().getContentAsString());
    }

    @Test
    void currentAndHistoryEndpointsAreOwnerScopedAndHandleEmptyAndLegacyNullChecklists() throws Exception {
        UUID checklistId = createActiveChecklistVersion("Current Checklist", "TAX_CERT");

        User ownerA = createUser(UserRole.BUSINESS_OWNER, true);
        BusinessProfile profileA = createBusinessProfile(ownerA, "Owner A Co");
        String tokenA = jwtService.generateToken(ownerA);

        User ownerB = createUser(UserRole.BUSINESS_OWNER, true);
        BusinessProfile profileB = createBusinessProfile(ownerB, "Owner B Co");
        User admin = createUser(UserRole.ADMIN, true);

        // Seed sensitive/distinct data for Owner B that must never appear in Owner A's responses
        UUID ownerBAppId = insertHistoricalApplication(ownerB.getId(), profileB.getId(), checklistId,
                "REJECTED", Instant.now().minusSeconds(300), Instant.now().minusSeconds(200));
        jdbc.update("INSERT INTO verification_decisions "
                        + "(verification_application_id, reviewed_by_user_id, decision, remarks) "
                        + "VALUES (?, ?, 'REJECTED', 'SECRET-OWNER-B-REMARK')",
                ownerBAppId, admin.getId());

        // 1. Empty state for Owner A (even if client passes Owner B's IDs!)
        MvcResult emptyCurrent = mockMvc.perform(get("/api/business/verification/current")
                        .header("Authorization", "Bearer " + tokenA)
                        .param("userId", ownerB.getId().toString())
                        .param("businessProfileId", profileB.getId().toString()))
                .andReturn();
        assertEquals(200, emptyCurrent.getResponse().getStatus());
        JsonNode emptyCurrentData = jsonMapper.readTree(emptyCurrent.getResponse().getContentAsString()).path("data");
        assertFalse(emptyCurrentData.path("verified").asBoolean());
        assertFalse(emptyCurrentData.path("hasActiveApplication").asBoolean());
        assertTrue(emptyCurrentData.path("canCreateDraft").asBoolean());
        assertTrue(emptyCurrentData.path("checklistAvailable").asBoolean());
        assertTrue(emptyCurrentData.path("application").isNull());

        MvcResult emptyHistory = mockMvc.perform(get("/api/business/verification/applications")
                        .header("Authorization", "Bearer " + tokenA)
                        .param("userId", ownerB.getId().toString())
                        .param("businessProfileId", profileB.getId().toString()))
                .andReturn();
        assertEquals(200, emptyHistory.getResponse().getStatus());
        JsonNode emptyHistoryData = jsonMapper.readTree(emptyHistory.getResponse().getContentAsString()).path("data");
        assertTrue(emptyHistoryData.isArray());
        assertEquals(0, emptyHistoryData.size());

        // 2. Legacy REJECTED application with NULL checklist_version_id for Owner A
        UUID legacyAppId = insertHistoricalApplication(ownerA.getId(), profileA.getId(), null,
                "REJECTED", Instant.now().minusSeconds(500), Instant.now().minusSeconds(400));
        jdbc.update("INSERT INTO verification_documents "
                        + "(verification_application_id, document_type, file_name, object_key, content_type, size_bytes) "
                        + "VALUES (?, 'TAX_CERT', 'legacy.pdf', 'private/a/legacy.pdf', 'application/pdf', 1024)",
                legacyAppId);
        jdbc.update("INSERT INTO verification_decisions "
                        + "(verification_application_id, reviewed_by_user_id, decision, remarks) "
                        + "VALUES (?, ?, 'REJECTED', 'Owner A legacy blur')",
                legacyAppId, admin.getId());

        MvcResult legacyCurrent = mockMvc.perform(get("/api/business/verification/current")
                        .header("Authorization", "Bearer " + tokenA))
                .andReturn();
        assertEquals(200, legacyCurrent.getResponse().getStatus());
        JsonNode legacyCurrentData = jsonMapper.readTree(legacyCurrent.getResponse().getContentAsString()).path("data");
        assertFalse(legacyCurrentData.path("verified").asBoolean());
        assertTrue(legacyCurrentData.path("canCreateDraft").asBoolean());
        assertEquals("REJECTED", legacyCurrentData.path("currentStatus").asString());
        assertTrue(legacyCurrentData.path("application").path("checklistVersion").isNull());
        assertEquals(1, legacyCurrentData.path("application").path("documentCount").asLong());

        // 3. Client-supplied identity override attempt on POST draft creation still uses Owner A
        MvcResult resubmitted = mockMvc.perform(post("/api/business/verification/applications")
                        .header("Authorization", "Bearer " + tokenA)
                        .param("userId", ownerB.getId().toString())
                        .param("businessProfileId", profileB.getId().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + ownerB.getId()
                                + "\",\"businessProfileId\":\"" + profileB.getId()
                                + "\",\"status\":\"APPROVED\"}"))
                .andReturn();
        assertEquals(201, resubmitted.getResponse().getStatus(), resubmitted.getResponse().getContentAsString());
        JsonNode resubmittedData = jsonMapper.readTree(resubmitted.getResponse().getContentAsString()).path("data");
        assertEquals(profileA.getId().toString(), resubmittedData.path("businessProfileId").asString());
        assertEquals("DRAFT", resubmittedData.path("status").asString());
        assertEquals(legacyAppId.toString(), resubmittedData.path("previousApplicationId").asString());

        // 4. Owner A history contains both Owner A applications and zero Owner B leakage
        MvcResult historyResult = mockMvc.perform(get("/api/business/verification/applications")
                        .header("Authorization", "Bearer " + tokenA)
                        .param("businessProfileId", profileB.getId().toString()))
                .andReturn();
        assertEquals(200, historyResult.getResponse().getStatus());
        String rawHistory = historyResult.getResponse().getContentAsString();
        assertFalse(rawHistory.contains("SECRET-OWNER-B-REMARK"));
        assertFalse(rawHistory.contains(profileB.getId().toString()));
        assertFalse(rawHistory.contains(ownerBAppId.toString()));

        JsonNode historyArray = jsonMapper.readTree(rawHistory).path("data");
        assertEquals(2, historyArray.size());
        assertEquals("DRAFT", historyArray.get(0).path("status").asString());
        assertEquals(legacyAppId.toString(), historyArray.get(0).path("previousApplicationId").asString());
        assertEquals(checklistId.toString(), historyArray.get(0).path("checklistVersion").path("id").asString());

        assertEquals(legacyAppId.toString(), historyArray.get(1).path("id").asString());
        assertTrue(historyArray.get(1).path("checklistVersion").isNull());
        assertEquals("Owner A legacy blur",
                historyArray.get(1).path("decisions").get(0).path("remarks").asString());

        // 5. Unsupported HTTP method returns 405 Method Not Allowed rather than 500
        MvcResult methodNotAllowed = mockMvc.perform(delete("/api/business/verification/current")
                        .header("Authorization", "Bearer " + tokenA))
                .andReturn();
        assertEquals(405, methodNotAllowed.getResponse().getStatus(),
                methodNotAllowed.getResponse().getContentAsString());
        assertSafeErrorBody(methodNotAllowed.getResponse().getContentAsString());
    }

    @Test
    void eligibilityIsSeparateFromReadinessAndCorrectionsKeepTheirIdentity() throws Exception {
        User owner = createUser(UserRole.BUSINESS_OWNER, true);
        BusinessProfile profile = createBusinessProfile(owner, "Corrections");
        String authorization = "Bearer " + jwtService.generateToken(owner);
        String base = "/api/business/verification";
        MvcResult initial = mockMvc.perform(get(base + "/current").header("Authorization", authorization)).andReturn();
        assertEquals(200, initial.getResponse().getStatus());
        JsonNode data = jsonMapper.readTree(initial.getResponse().getContentAsString()).path("data");
        assertTrue(data.path("canCreateDraft").asBoolean());
        assertTrue(data.path("checklistAvailable").isBoolean());
        assertFalse(data.path("checklistAvailable").asBoolean());

        UUID id = insertHistoricalApplication(owner.getId(), profile.getId(), null, "NEEDS_CHANGES",
                Instant.now().minusSeconds(300), Instant.now());
        assertEquals(409, mockMvc.perform(post(base + "/applications").header("Authorization", authorization))
                .andReturn().getResponse().getStatus());
        createActiveChecklistVersion("Ready", "TEST");
        assertEquals(409, mockMvc.perform(post(base + "/applications").header("Authorization", authorization))
                .andReturn().getResponse().getStatus());
        MvcResult current = mockMvc.perform(get(base + "/current").header("Authorization", authorization)).andReturn();
        assertEquals(200, current.getResponse().getStatus());
        JsonNode state = jsonMapper.readTree(current.getResponse().getContentAsString()).path("data");
        assertTrue(state.path("hasActiveApplication").asBoolean());
        assertTrue(state.path("canCreateDraft").isBoolean());
        assertFalse(state.path("canCreateDraft").asBoolean());
        assertTrue(state.path("checklistAvailable").asBoolean());
        assertEquals("NEEDS_CHANGES", state.path("currentStatus").asString());
        assertEquals(id.toString(), state.path("application").path("id").asString());
        MvcResult history = mockMvc.perform(get(base + "/applications").header("Authorization", authorization)).andReturn();
        assertEquals(200, history.getResponse().getStatus());
        JsonNode rows = jsonMapper.readTree(history.getResponse().getContentAsString()).path("data");
        assertEquals(1, rows.size());
        assertEquals(id.toString(), rows.get(0).path("id").asString());
    }

    private static final String REQUIREMENTS = "/api/business/verification/requirements";

    @Test
    void requirementsEnforceAuthenticationAndPersistedOwnerStatus() throws Exception {
        assertEquals(401, mockMvc.perform(get(REQUIREMENTS)).andReturn().getResponse().getStatus());
        for (UserRole role : List.of(UserRole.CREATOR, UserRole.ADMIN)) {
            String bearer = "Bearer " + jwtService.generateToken(createUser(role, true));
            assertEquals(403, mockMvc.perform(get(REQUIREMENTS).header("Authorization", bearer))
                    .andReturn().getResponse().getStatus());
        }
        for (boolean deactivate : List.of(true, false)) {
            User owner = createUser(UserRole.BUSINESS_OWNER, true);
            createBusinessProfile(owner, "Former owner");
            String bearer = "Bearer " + jwtService.generateToken(owner);
            if (deactivate) {
                owner.setActive(false);
            } else {
                owner.setRole(UserRole.CREATOR);
            }
            userRepository.saveAndFlush(owner);
            assertEquals(403, mockMvc.perform(get(REQUIREMENTS).header("Authorization", bearer))
                    .andReturn().getResponse().getStatus());
        }
    }

    @Test
    void requirementsReportMissingActiveAndMissingPinSeparately() throws Exception {
        User owner = createUser(UserRole.BUSINESS_OWNER, true);
        BusinessProfile profile = createBusinessProfile(owner, "Legacy");
        String bearer = "Bearer " + jwtService.generateToken(owner);
        var missing = mockMvc.perform(get(REQUIREMENTS).header("Authorization", bearer)).andReturn().getResponse();
        assertEquals(503, missing.getStatus());
        assertSafeErrorBody(missing.getContentAsString());

        createActiveChecklistVersion("Current", "GST_CERTIFICATE");
        insertHistoricalApplication(owner.getId(), profile.getId(), null, "PENDING", Instant.now(), null);
        var conflict = mockMvc.perform(get(REQUIREMENTS).header("Authorization", bearer)).andReturn().getResponse();
        assertEquals(409, conflict.getStatus());
        assertSafeErrorBody(conflict.getContentAsString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "NEEDS_CHANGES", "APPROVED", "REJECTED"})
    void requirementsRespectOwnerAndLifecycleAcrossRotation(String status) throws Exception {
        UUID old = createActiveChecklistVersion("Original", "BUSINESS_CERTIFICATE");
        User owner = createUser(UserRole.BUSINESS_OWNER, true);
        BusinessProfile profile = createBusinessProfile(owner, "Original owner");
        Instant now = Instant.now();
        UUID application = insertHistoricalApplication(owner.getId(), profile.getId(), old, status,
                now, status.equals("PENDING") ? null : now);
        jdbc.update("UPDATE verification_checklist_versions SET status='RETIRED', retired_at=now() WHERE status='ACTIVE'");
        UUID active = createActiveChecklistVersion("Replacement", "GST_CERTIFICATE");
        User other = createUser(UserRole.BUSINESS_OWNER, true);
        BusinessProfile otherProfile = createBusinessProfile(other, "Other owner");
        UUID otherId = insertHistoricalApplication(other.getId(), otherProfile.getId(), active, "PENDING", now, null);
        String snapshot = "SELECT * FROM verification_applications ORDER BY id";
        var before = jdbc.queryForList(snapshot);
        var response = mockMvc.perform(get(REQUIREMENTS)
                        .param("businessProfileId", otherProfile.getId().toString())
                        .param("applicationId", otherId.toString())
                        .param("checklistVersionId", active.toString())
                        .header("Authorization", "Bearer " + jwtService.generateToken(owner)))
                .andReturn().getResponse();
        assertEquals(200, response.getStatus());
        JsonNode data = jsonMapper.readTree(response.getContentAsString()).path("data");
        boolean rejected = status.equals("REJECTED");
        assertEquals((rejected ? active : old).toString(), data.path("checklistVersionId").asString());
        if (rejected) {
            assertTrue(data.path("applicationId").isNull());
        } else {
            assertEquals(application.toString(), data.path("applicationId").asString());
        }
        assertEquals(before, jdbc.queryForList(snapshot));
    }

    @Test
    void approvedHistoryBreaksCreationTimeTiesByDescendingId() throws Exception {
        User owner = createUser(UserRole.BUSINESS_OWNER, true);
        BusinessProfile profile = createBusinessProfile(owner, "Approved history");
        UUID version = createActiveChecklistVersion("Original", "GST_CERTIFICATE");
        Instant now = Instant.now();
        UUID first = insertHistoricalApplication(owner.getId(), profile.getId(), version, "APPROVED", now, now);
        UUID second = insertHistoricalApplication(owner.getId(), profile.getId(), version, "APPROVED", now, now);
        insertHistoricalApplication(owner.getId(), profile.getId(), version, "REJECTED", now.plusSeconds(1), now.plusSeconds(2));
        String expected = first.toString().compareTo(second.toString()) > 0 ? first.toString() : second.toString();
        var response = mockMvc.perform(get(REQUIREMENTS)
                .header("Authorization", "Bearer " + jwtService.generateToken(owner))).andReturn().getResponse();
        assertEquals(200, response.getStatus());
        assertEquals(expected, jsonMapper.readTree(response.getContentAsString()).path("data").path("applicationId").asString());
    }

    private void assertSafeErrorBody(String content) throws Exception {
        JsonNode json = jsonMapper.readTree(content);
        assertFalse(json.path("success").asBoolean());
        assertTrue(json.path("data").isNull());
        assertFalse(json.path("message").asString().isBlank());
        String lower = content.toLowerCase();
        assertFalse(lower.contains("sqlstate"));
        assertFalse(lower.contains("exception"));
        assertFalse(lower.contains("select "));
        assertFalse(lower.contains("insert "));
    }

    private User createUser(UserRole role, boolean active) {
        User user = new User("Test " + role, "bv-sec-" + UUID.randomUUID() + "@example.test", "hash", role);
        user.setActive(active);
        return userRepository.saveAndFlush(user);
    }

    private BusinessProfile createBusinessProfile(User owner, String name) {
        return businessProfileRepository.saveAndFlush(
                new BusinessProfile(owner, name, null, null, null, "Technology", "Pune"));
    }

    private UUID createActiveChecklistVersion(String title, String documentType) {
        UUID versionId = UUID.randomUUID();
        Integer versionNumber = jdbc.queryForObject(
                "SELECT COALESCE(MAX(version_number), 0) + 1 FROM verification_checklist_versions",
                Integer.class);
        assertNotNull(versionNumber);
        jdbc.update(
                "INSERT INTO verification_checklist_versions (id, version_number, status, title) "
                        + "VALUES (?, ?, 'DRAFT', ?)",
                versionId, versionNumber, title);
        jdbc.update(
                "INSERT INTO verification_checklist_items "
                        + "(checklist_version_id, document_type, display_name, is_required, display_order) "
                        + "VALUES (?, ?, ?, TRUE, 1)",
                versionId, documentType, documentType + " Display");
        jdbc.update(
                "UPDATE verification_checklist_versions "
                        + "SET status = 'ACTIVE', activated_at = CURRENT_TIMESTAMP WHERE id = ?",
                versionId);
        return versionId;
    }

    private UUID insertHistoricalApplication(
            UUID userId,
            UUID businessProfileId,
            UUID checklistVersionId,
            String status,
            Instant submittedAt,
            Instant reviewedAt
    ) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO verification_applications "
                        + "(id, user_id, account_type, business_profile_id, checklist_version_id, "
                        + "status, submitted_at, reviewed_at, created_at, updated_at) "
                        + "VALUES (?, ?, 'BUSINESS', ?, ?, ?, ?, ?, ?, ?)",
                id,
                userId,
                businessProfileId,
                checklistVersionId,
                status,
                Timestamp.from(submittedAt),
                reviewedAt == null ? null : Timestamp.from(reviewedAt),
                Timestamp.from(submittedAt),
                Timestamp.from(submittedAt));
        return id;
    }

    private String rolelessToken(UUID userId) {
        Date now = new Date();
        return Jwts.builder()
                .subject("roleless@example.test")
                .claim("userId", userId.toString())
                .issuedAt(now)
                .expiration(new Date(now.getTime() + 60_000L))
                .signWith(Keys.hmacShaKeyFor(Base64.getDecoder().decode(TEST_JWT_KEY)))
                .compact();
    }

    private void assertDisposablePostgresDatasource() throws SQLException {
        assertNotNull(jdbc.getDataSource());
        try (Connection connection = jdbc.getDataSource().getConnection()) {
            assertEquals(POSTGRES.getJdbcUrl(), connection.getMetaData().getURL());
            assertTrue(connection.getMetaData().getDatabaseProductVersion().startsWith("17."));
            assertEquals(DATABASE_NAME, connection.getCatalog());
        }
    }
}
