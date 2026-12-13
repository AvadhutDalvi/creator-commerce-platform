package com.creatorcommerce.platform.businessverification.migration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Isolated PostgreSQL 17 Flyway migration test for V11 business verification foundation.
 * Never reads application.properties or connects to the configured application database.
 */
@Testcontainers(disabledWithoutDocker = true)
class BusinessVerificationV11MigrationTest {

    private static final String TEST_DATABASE_NAME = "business_verification_v11_test";
    private static final String TEST_USERNAME = "v11_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final String TEST_PASSWORD = UUID.randomUUID() + "-" + UUID.randomUUID();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName(TEST_DATABASE_NAME)
            .withUsername(TEST_USERNAME)
            .withPassword(TEST_PASSWORD);

    @BeforeAll
    static void verifyIsolatedContainer() throws SQLException {
        try (Connection connection = openConnection("public")) {
            assertEquals(POSTGRES.getJdbcUrl(), connection.getMetaData().getURL());
            assertTrue(connection.getMetaData().getDatabaseProductVersion().startsWith("17."));
            assertEquals(TEST_DATABASE_NAME, connection.getCatalog());
        }
    }

    @Test
    void v11PreservesLegacyCreatorAppsAndBackfillsLegacyBusinessApps() {
        String schema = uniqueSchema("legacy_preserve");
        migrateTo(schema, "10");
        JdbcTemplate jdbc = jdbcForSchema(schema);

        UUID creatorUserId = insertUser(jdbc, "CREATOR");
        UUID businessUserId = insertUser(jdbc, "BUSINESS_OWNER");
        UUID businessProfileId = insertBusinessProfile(jdbc, businessUserId, "Acme Studio");

        Instant creatorRejectedAt = Instant.parse("2026-10-01T10:00:00Z");
        Instant creatorPendingAt = Instant.parse("2026-10-05T12:00:00Z");
        Instant businessRejectedAt = Instant.parse("2026-10-02T09:00:00Z");
        Instant businessPendingAt = Instant.parse("2026-10-06T14:30:00Z");

        UUID creatorRejectedAppId = insertLegacyApplication(
                jdbc, creatorUserId, "CREATOR", null, "REJECTED", creatorRejectedAt, creatorRejectedAt.plusSeconds(3600));
        UUID creatorPendingAppId = insertLegacyApplication(
                jdbc, creatorUserId, "CREATOR", creatorRejectedAppId, "PENDING", creatorPendingAt, null);

        UUID businessRejectedAppId = insertLegacyApplication(
                jdbc, businessUserId, "BUSINESS", null, "REJECTED", businessRejectedAt, businessRejectedAt.plusSeconds(7200));
        UUID businessPendingAppId = insertLegacyApplication(
                jdbc, businessUserId, "BUSINESS", businessRejectedAppId, "PENDING", businessPendingAt, null);

        UUID reviewerId = insertUser(jdbc, "ADMIN");
        insertLegacyDocument(jdbc, creatorPendingAppId, "ID_CARD", "image/jpeg");
        insertLegacyDocument(jdbc, businessPendingAppId, "TAX_CERT", "application/pdf");
        insertLegacyDecision(jdbc, creatorRejectedAppId, reviewerId, "REJECTED", "Blurry photo");
        insertLegacyDecision(jdbc, businessRejectedAppId, reviewerId, "REJECTED", "Expired cert");

        // Apply V11 after legacy records exist
        migrateTo(schema, "11");

        // Verify no checklist rows were invented/seeded
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM verification_checklist_versions", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM verification_checklist_items", Integer.class));

        // Creator applications remain preserved with NULL business_profile_id and checklist_version_id
        Map<String, Object> creatorPendingRow = jdbc.queryForMap(
                "SELECT business_profile_id, checklist_version_id, status, submitted_at, previous_application_id "
                        + "FROM verification_applications WHERE id = ?",
                creatorPendingAppId);
        assertNull(creatorPendingRow.get("business_profile_id"));
        assertNull(creatorPendingRow.get("checklist_version_id"));
        assertEquals("PENDING", creatorPendingRow.get("status"));
        assertEquals(creatorPendingAt, ((Timestamp) creatorPendingRow.get("submitted_at")).toInstant());
        assertEquals(creatorRejectedAppId, creatorPendingRow.get("previous_application_id"));

        // Business applications are backfilled with matching business_profile_id
        Map<String, Object> businessRejectedRow = jdbc.queryForMap(
                "SELECT business_profile_id, checklist_version_id, status, submitted_at "
                        + "FROM verification_applications WHERE id = ?",
                businessRejectedAppId);
        assertEquals(businessProfileId, businessRejectedRow.get("business_profile_id"));
        assertNull(businessRejectedRow.get("checklist_version_id"));
        assertEquals("REJECTED", businessRejectedRow.get("status"));
        assertEquals(businessRejectedAt, ((Timestamp) businessRejectedRow.get("submitted_at")).toInstant());

        Map<String, Object> businessPendingRow = jdbc.queryForMap(
                "SELECT business_profile_id, checklist_version_id, status, submitted_at, previous_application_id "
                        + "FROM verification_applications WHERE id = ?",
                businessPendingAppId);
        assertEquals(businessProfileId, businessPendingRow.get("business_profile_id"));
        assertNull(businessPendingRow.get("checklist_version_id"));
        assertEquals("PENDING", businessPendingRow.get("status"));
        assertEquals(businessPendingAt, ((Timestamp) businessPendingRow.get("submitted_at")).toInstant());
        assertEquals(businessRejectedAppId, businessPendingRow.get("previous_application_id"));

        // Legacy documents (including non-PDF creator documents) and decisions remain intact
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM verification_documents", Integer.class));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM verification_decisions", Integer.class));
    }

    @Test
    void v11EnforcesOwnershipAccountTypeUniquenessTimestampsAndPreviousLinks() {
        String schema = uniqueSchema("constraints");
        migrateTo(schema, "11");
        JdbcTemplate jdbc = jdbcForSchema(schema);

        UUID ownerA = insertUser(jdbc, "BUSINESS_OWNER");
        UUID profileA = insertBusinessProfile(jdbc, ownerA, "Owner A Co");
        UUID ownerB = insertUser(jdbc, "BUSINESS_OWNER");
        UUID profileB = insertBusinessProfile(jdbc, ownerB, "Owner B Co");
        UUID creatorA = insertUser(jdbc, "CREATOR");

        // 1. Mismatched business_profile_id ownership rejected (FK 23503)
        assertSqlState("23503", () -> jdbc.update(
                "INSERT INTO verification_applications "
                        + "(user_id, account_type, business_profile_id, status, submitted_at) "
                        + "VALUES (?, 'BUSINESS', ?, 'DRAFT', NULL)",
                ownerA, profileB));

        // 2. BUSINESS requires business_profile_id; CREATOR forbids business_profile_id (CHECK 23514)
        assertSqlState("23514", () -> jdbc.update(
                "INSERT INTO verification_applications "
                        + "(user_id, account_type, business_profile_id, status, submitted_at) "
                        + "VALUES (?, 'BUSINESS', NULL, 'DRAFT', NULL)",
                ownerA));
        assertSqlState("23514", () -> jdbc.update(
                "INSERT INTO verification_applications "
                        + "(user_id, account_type, business_profile_id, status, submitted_at) "
                        + "VALUES (?, 'CREATOR', ?, 'PENDING', CURRENT_TIMESTAMP)",
                creatorA, profileA));

        // 3. Creator DRAFT rejected (CHECK 23514)
        assertSqlState("23514", () -> jdbc.update(
                "INSERT INTO verification_applications "
                        + "(user_id, account_type, business_profile_id, status, submitted_at, reviewed_at) "
                        + "VALUES (?, 'CREATOR', NULL, 'DRAFT', NULL, NULL)",
                creatorA));

        // 4. Compatibility-safe timestamp/status constraints
        // DRAFT with non-null submitted_at or reviewed_at fails
        assertSqlState("23514", () -> jdbc.update(
                "INSERT INTO verification_applications "
                        + "(user_id, account_type, business_profile_id, status, submitted_at, reviewed_at) "
                        + "VALUES (?, 'BUSINESS', ?, 'DRAFT', CURRENT_TIMESTAMP, NULL)",
                ownerA, profileA));
        assertSqlState("23514", () -> jdbc.update(
                "INSERT INTO verification_applications "
                        + "(user_id, account_type, business_profile_id, status, submitted_at, reviewed_at) "
                        + "VALUES (?, 'BUSINESS', ?, 'DRAFT', NULL, CURRENT_TIMESTAMP)",
                ownerA, profileA));
        // Non-DRAFT with NULL submitted_at fails
        assertSqlState("23514", () -> jdbc.update(
                "INSERT INTO verification_applications "
                        + "(user_id, account_type, business_profile_id, status, submitted_at) "
                        + "VALUES (?, 'BUSINESS', ?, 'PENDING', NULL)",
                ownerA, profileA));
        assertSqlState("23514", () -> jdbc.update(
                "INSERT INTO verification_applications "
                        + "(user_id, account_type, business_profile_id, status, submitted_at) "
                        + "VALUES (?, 'BUSINESS', ?, 'APPROVED', NULL)",
                ownerA, profileA));

        // APPROVED / REJECTED / NEEDS_CHANGES with submitted_at NOT NULL and reviewed_at NULL succeed
        UUID ownerANeedsChangesId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO verification_applications "
                        + "(id, user_id, account_type, business_profile_id, status, submitted_at, reviewed_at) "
                        + "VALUES (?, ?, 'BUSINESS', ?, 'NEEDS_CHANGES', CURRENT_TIMESTAMP, NULL)",
                ownerANeedsChangesId, ownerA, profileA);

        // 5. Business active uniqueness (DRAFT + PENDING)
        UUID ownerADraftId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO verification_applications "
                        + "(id, user_id, account_type, business_profile_id, previous_application_id, status, submitted_at) "
                        + "VALUES (?, ?, 'BUSINESS', ?, ?, 'DRAFT', NULL)",
                ownerADraftId, ownerA, profileA, ownerANeedsChangesId);

        // Second DRAFT or PENDING for same business fails (23505)
        assertSqlState("23505", () -> jdbc.update(
                "INSERT INTO verification_applications "
                        + "(user_id, account_type, business_profile_id, status, submitted_at) "
                        + "VALUES (?, 'BUSINESS', ?, 'DRAFT', NULL)",
                ownerA, profileA));
        assertSqlState("23505", () -> jdbc.update(
                "INSERT INTO verification_applications "
                        + "(user_id, account_type, business_profile_id, status, submitted_at) "
                        + "VALUES (?, 'BUSINESS', ?, 'PENDING', CURRENT_TIMESTAMP)",
                ownerA, profileA));

        // Transition DRAFT -> PENDING succeeds, and still blocks another DRAFT or PENDING
        jdbc.update(
                "UPDATE verification_applications SET status = 'PENDING', submitted_at = CURRENT_TIMESTAMP WHERE id = ?",
                ownerADraftId);
        assertSqlState("23505", () -> jdbc.update(
                "INSERT INTO verification_applications "
                        + "(user_id, account_type, business_profile_id, status, submitted_at) "
                        + "VALUES (?, 'BUSINESS', ?, 'DRAFT', NULL)",
                ownerA, profileA));
        assertSqlState("23505", () -> jdbc.update(
                "INSERT INTO verification_applications "
                        + "(user_id, account_type, business_profile_id, status, submitted_at) "
                        + "VALUES (?, 'BUSINESS', ?, 'PENDING', CURRENT_TIMESTAMP)",
                ownerA, profileA));

        // 6. Creator pending-only uniqueness preserved
        UUID creatorApprovedId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO verification_applications "
                        + "(id, user_id, account_type, status, submitted_at) "
                        + "VALUES (?, ?, 'CREATOR', 'APPROVED', CURRENT_TIMESTAMP)",
                creatorApprovedId, creatorA);
        UUID creatorPendingId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO verification_applications "
                        + "(id, user_id, account_type, previous_application_id, status, submitted_at) "
                        + "VALUES (?, ?, 'CREATOR', ?, 'PENDING', CURRENT_TIMESTAMP)",
                creatorPendingId, creatorA, creatorApprovedId);
        assertSqlState("23505", () -> jdbc.update(
                "INSERT INTO verification_applications "
                        + "(user_id, account_type, status, submitted_at) "
                        + "VALUES (?, 'CREATOR', 'PENDING', CURRENT_TIMESTAMP)",
                creatorA));

        // 7. Same-user and same-type previous_application_id enforcement
        // Cross-user previous_application_id rejected (23503)
        assertSqlState("23503", () -> jdbc.update(
                "INSERT INTO verification_applications "
                        + "(user_id, account_type, business_profile_id, previous_application_id, status, submitted_at) "
                        + "VALUES (?, 'BUSINESS', ?, ?, 'DRAFT', NULL)",
                ownerB, profileB, ownerANeedsChangesId));
        // Cross-account-type previous_application_id rejected (23503)
        assertSqlState("23503", () -> jdbc.update(
                "INSERT INTO verification_applications "
                        + "(user_id, account_type, business_profile_id, previous_application_id, status, submitted_at) "
                        + "VALUES (?, 'BUSINESS', ?, ?, 'DRAFT', NULL)",
                ownerB, profileB, creatorApprovedId));
        // Self-reference rejected (23514)
        UUID selfId = UUID.randomUUID();
        assertSqlState("23514", () -> jdbc.update(
                "INSERT INTO verification_applications "
                        + "(id, user_id, account_type, business_profile_id, previous_application_id, status, submitted_at) "
                        + "VALUES (?, ?, 'BUSINESS', ?, ?, 'DRAFT', NULL)",
                selfId, ownerB, profileB, selfId));
    }

    @Test
    void v11EnforcesChecklistActivationNonEmptyConcurrencyAndImmutability() throws Exception {
        String schema = uniqueSchema("checklists");
        migrateTo(schema, "11");
        JdbcTemplate jdbc = jdbcForSchema(schema);

        UUID owner = insertUser(jdbc, "BUSINESS_OWNER");
        UUID profile = insertBusinessProfile(jdbc, owner, "Checklist Biz");

        // Cannot insert directly in ACTIVE status
        assertSqlState("23514", () -> jdbc.update(
                "INSERT INTO verification_checklist_versions (version_number, status, title, activated_at) "
                        + "VALUES (1, 'ACTIVE', 'V1', CURRENT_TIMESTAMP)"));

        // Create DRAFT version v1
        UUID v1 = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO verification_checklist_versions (id, version_number, status, title) "
                        + "VALUES (?, 1, 'DRAFT', 'Initial Business Checklist')",
                v1);

        // Cannot activate DRAFT version with zero items
        assertSqlState("23514", () -> jdbc.update(
                "UPDATE verification_checklist_versions SET status = 'ACTIVE', activated_at = CURRENT_TIMESTAMP WHERE id = ?",
                v1));

        // Add item, then test concurrent deletion of last item vs activation
        UUID item1 = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO verification_checklist_items "
                        + "(id, checklist_version_id, document_type, display_name, is_required, display_order) "
                        + "VALUES (?, ?, 'BUSINESS_REGISTRATION', 'Business Registration', TRUE, 1)",
                item1, v1);

        CountDownLatch itemDeletedNotCommitted = new CountDownLatch(1);
        CountDownLatch activationWaitingOnLock = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try (Connection deleteConn = openConnection(schema);
             Connection activateConn = openConnection(schema)) {
            deleteConn.setAutoCommit(false);
            activateConn.setAutoCommit(false);

            Future<?> deleteFuture = executor.submit(() -> {
                try (PreparedStatement ps = deleteConn.prepareStatement(
                        "DELETE FROM verification_checklist_items WHERE id = ?")) {
                    ps.setObject(1, item1);
                    ps.executeUpdate();
                    itemDeletedNotCommitted.countDown();
                    assertTrue(activationWaitingOnLock.await(5, TimeUnit.SECONDS));
                    deleteConn.commit();
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            });

            assertTrue(itemDeletedNotCommitted.await(5, TimeUnit.SECONDS));

            Future<?> activateFuture = executor.submit(() -> {
                try (PreparedStatement ps = activateConn.prepareStatement(
                        "UPDATE verification_checklist_versions "
                                + "SET status = 'ACTIVE', activated_at = CURRENT_TIMESTAMP WHERE id = ?")) {
                    ps.setObject(1, v1);
                    ps.executeUpdate();
                    activateConn.commit();
                } catch (SQLException ex) {
                    throw new RuntimeException(ex);
                }
            });

            assertTrue(awaitLockWait(jdbc, schema),
                    "Activation should wait on FOR SHARE lock held by concurrent item deletion");
            activationWaitingOnLock.countDown();

            deleteFuture.get(10, TimeUnit.SECONDS);
            ExecutionException activationFailure = assertThrows(
                    ExecutionException.class,
                    () -> activateFuture.get(10, TimeUnit.SECONDS));
            assertSqlState("23514", () -> {
                throw activationFailure.getCause();
            });
            activateConn.rollback();
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }

        // Version remains DRAFT with 0 items
        assertEquals("DRAFT", jdbc.queryForObject(
                "SELECT status FROM verification_checklist_versions WHERE id = ?", String.class, v1));

        // Add two items and activate v1
        UUID item2 = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO verification_checklist_items "
                        + "(id, checklist_version_id, document_type, display_name, is_required, display_order) "
                        + "VALUES (?, ?, 'TAX_ID', 'Tax Identification PDF', TRUE, 1)",
                item2, v1);
        jdbc.update(
                "UPDATE verification_checklist_versions SET status = 'ACTIVE', activated_at = CURRENT_TIMESTAMP WHERE id = ?",
                v1);

        // Post-activation immutability: items and version metadata cannot be modified or deleted
        assertSqlState("23514", () -> jdbc.update(
                "INSERT INTO verification_checklist_items "
                        + "(checklist_version_id, document_type, display_name, is_required, display_order) "
                        + "VALUES (?, 'BANK_LETTER', 'Bank Letter', FALSE, 2)",
                v1));
        assertSqlState("23514", () -> jdbc.update(
                "UPDATE verification_checklist_items SET display_name = 'Tampered' WHERE id = ?",
                item2));
        assertSqlState("23514", () -> jdbc.update(
                "DELETE FROM verification_checklist_items WHERE id = ?",
                item2));
        assertSqlState("23514", () -> jdbc.update(
                "UPDATE verification_checklist_versions SET title = 'Tampered' WHERE id = ?",
                v1));
        assertSqlState("23514", () -> jdbc.update(
                "DELETE FROM verification_checklist_versions WHERE id = ?",
                v1));

        // Pin an application to v1
        UUID appV1 = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO verification_applications "
                        + "(id, user_id, account_type, business_profile_id, checklist_version_id, status, submitted_at) "
                        + "VALUES (?, ?, 'BUSINESS', ?, ?, 'REJECTED', CURRENT_TIMESTAMP)",
                appV1, owner, profile, v1);

        // Create v2 with item and verify single-active partial unique index blocks concurrent ACTIVE
        UUID v2 = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO verification_checklist_versions (id, version_number, status, title) "
                        + "VALUES (?, 2, 'DRAFT', 'Updated Checklist')",
                v2);
        jdbc.update(
                "INSERT INTO verification_checklist_items "
                        + "(checklist_version_id, document_type, display_name, is_required, display_order) "
                        + "VALUES (?, 'INCORPORATION_CERT', 'Incorporation Certificate', TRUE, 1)",
                v2);
        assertSqlState("23505", () -> jdbc.update(
                "UPDATE verification_checklist_versions SET status = 'ACTIVE', activated_at = CURRENT_TIMESTAMP WHERE id = ?",
                v2));

        // Retire v1 and activate v2; appV1 stays pinned to v1, new resubmission pins v2
        jdbc.update(
                "UPDATE verification_checklist_versions SET status = 'RETIRED', retired_at = CURRENT_TIMESTAMP WHERE id = ?",
                v1);
        jdbc.update(
                "UPDATE verification_checklist_versions SET status = 'ACTIVE', activated_at = CURRENT_TIMESTAMP WHERE id = ?",
                v2);

        UUID appV2 = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO verification_applications "
                        + "(id, user_id, account_type, business_profile_id, previous_application_id, checklist_version_id, status, submitted_at) "
                        + "VALUES (?, ?, 'BUSINESS', ?, ?, ?, 'DRAFT', NULL)",
                appV2, owner, profile, appV1, v2);

        assertEquals(v1, jdbc.queryForObject(
                "SELECT checklist_version_id FROM verification_applications WHERE id = ?", UUID.class, appV1));
        assertEquals(v2, jdbc.queryForObject(
                "SELECT checklist_version_id FROM verification_applications WHERE id = ?", UUID.class, appV2));
    }

    @Test
    void v11FailsSafelyWhenBusinessApplicationLacksBusinessProfile() {
        String schema = uniqueSchema("missing_profile");
        migrateTo(schema, "10");
        JdbcTemplate jdbc = jdbcForSchema(schema);

        UUID businessUserWithoutProfile = insertUser(jdbc, "BUSINESS_OWNER");
        UUID orphanAppId = insertLegacyApplication(
                jdbc, businessUserWithoutProfile, "BUSINESS", null, "PENDING", Instant.now(), null);

        FlywayException exception = assertThrows(FlywayException.class, () -> migrateTo(schema, "11"));
        assertTrue(exception.getMessage().contains("business_profiles")
                || (exception.getCause() != null && exception.getCause().getMessage().contains("business_profiles")));

        // Verify legacy record was not deleted or fabricated
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM verification_applications WHERE id = ?", Integer.class, orphanAppId));
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM business_profiles WHERE user_id = ?", Integer.class, businessUserWithoutProfile));
    }

    @Test
    void v11FailsSafelyOnCrossUserPreviousApplicationLink() {
        String schema = uniqueSchema("invalid_prev");
        migrateTo(schema, "10");
        JdbcTemplate jdbc = jdbcForSchema(schema);

        UUID userA = insertUser(jdbc, "CREATOR");
        UUID userB = insertUser(jdbc, "CREATOR");
        UUID parentA = insertLegacyApplication(jdbc, userA, "CREATOR", null, "REJECTED", Instant.now(), Instant.now());
        UUID childB = insertLegacyApplication(jdbc, userB, "CREATOR", parentA, "PENDING", Instant.now(), null);

        assertThrows(FlywayException.class, () -> migrateTo(schema, "11"));

        // Verify legacy row was preserved intact
        assertEquals(parentA, jdbc.queryForObject(
                "SELECT previous_application_id FROM verification_applications WHERE id = ?", UUID.class, childB));
    }

    private static String uniqueSchema(String prefix) {
        return prefix + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    private static void migrateTo(String schema, String targetVersion) {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas(schema)
                .defaultSchema(schema)
                .locations("classpath:db/migration")
                .target(targetVersion)
                .load()
                .migrate();
    }

    private static JdbcTemplate jdbcForSchema(String schema) {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.postgresql.Driver");
        dataSource.setUrl(POSTGRES.getJdbcUrl());
        dataSource.setUsername(POSTGRES.getUsername());
        dataSource.setPassword(POSTGRES.getPassword());
        Properties connectionProperties = new Properties();
        connectionProperties.setProperty("currentSchema", schema);
        dataSource.setConnectionProperties(connectionProperties);
        return new JdbcTemplate(dataSource);
    }

    private static Connection openConnection(String schema) throws SQLException {
        Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        try (Statement stmt = connection.createStatement()) {
            stmt.execute("SET search_path TO " + schema);
        }
        return connection;
    }

    private static boolean awaitLockWait(JdbcTemplate jdbc, String schema) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            Integer waiters = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM pg_stat_activity "
                            + "WHERE datname = current_database() AND wait_event_type = 'Lock' AND query LIKE ?",
                    Integer.class,
                    "%verification_checklist_versions%");
            if (waiters != null && waiters > 0) {
                return true;
            }
            Thread.sleep(25);
        }
        return false;
    }

    private static UUID insertUser(JdbcTemplate jdbc, String role) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO users (id, full_name, email, password_hash, role) VALUES (?, ?, ?, 'hash', ?)",
                id,
                "Test " + role,
                "user-" + id + "@example.test",
                role);
        return id;
    }

    private static UUID insertBusinessProfile(JdbcTemplate jdbc, UUID userId, String businessName) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO business_profiles (id, user_id, business_name) VALUES (?, ?, ?)",
                id,
                userId,
                businessName);
        return id;
    }

    private static UUID insertLegacyApplication(
            JdbcTemplate jdbc,
            UUID userId,
            String accountType,
            UUID previousAppId,
            String status,
            Instant submittedAt,
            Instant reviewedAt
    ) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO verification_applications "
                        + "(id, user_id, account_type, previous_application_id, status, submitted_at, reviewed_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                id,
                userId,
                accountType,
                previousAppId,
                status,
                Timestamp.from(submittedAt),
                reviewedAt == null ? null : Timestamp.from(reviewedAt));
        return id;
    }

    private static void insertLegacyDocument(
            JdbcTemplate jdbc,
            UUID applicationId,
            String documentType,
            String contentType
    ) {
        jdbc.update(
                "INSERT INTO verification_documents "
                        + "(verification_application_id, document_type, file_name, object_key, content_type, size_bytes) "
                        + "VALUES (?, ?, 'doc.bin', ?, ?, 1024)",
                applicationId,
                documentType,
                "private/verifications/" + applicationId + "/doc.bin",
                contentType);
    }

    private static void insertLegacyDecision(
            JdbcTemplate jdbc,
            UUID applicationId,
            UUID reviewerId,
            String decision,
            String remarks
    ) {
        jdbc.update(
                "INSERT INTO verification_decisions "
                        + "(verification_application_id, reviewed_by_user_id, decision, remarks) "
                        + "VALUES (?, ?, ?, ?)",
                applicationId,
                reviewerId,
                decision,
                remarks);
    }

    private static void assertSqlState(String expectedState, Executable executable) {
        Throwable thrown = assertThrows(Throwable.class, executable);
        Throwable current = thrown;
        while (current != null) {
            if (current instanceof SQLException sqlEx && expectedState.equals(sqlEx.getSQLState())) {
                return;
            }
            current = current.getCause();
        }
        fail("Expected SQLState " + expectedState + " but caught: " + thrown, thrown);
    }
}
