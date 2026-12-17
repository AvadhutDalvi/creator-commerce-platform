package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.business.repository.BusinessProfileRepository;
import com.creatorcommerce.platform.businessverification.dto.BusinessVerificationApplicationResponse;
import com.creatorcommerce.platform.businessverification.dto.BusinessVerificationCurrentResponse;
import com.creatorcommerce.platform.businessverification.enums.VerificationAccountType;
import com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus;
import com.creatorcommerce.platform.businessverification.exception.ActiveChecklistNotConfiguredException;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.entity.UserRole;
import com.creatorcommerce.platform.identity.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PostgreSQL 17 domain integration tests verifying Hibernate ddl-auto=validate compatibility
 * against V1-V12 and BusinessVerification service/concurrency behavior in an isolated container.
 */
@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
class BusinessVerificationDomainPostgresIntegrationTest {

    private static final String TEST_DATABASE_NAME = "business_verification_domain_it";
    private static final String TEST_USERNAME = "bv_it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String TEST_PASSWORD = UUID.randomUUID() + "-" + UUID.randomUUID();
    private static final String TEST_JWT_KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private static final String TEST_ENCRYPTION_KEY = Base64.getEncoder().encodeToString(new byte[32]);

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName(TEST_DATABASE_NAME)
            .withUsername(TEST_USERNAME)
            .withPassword(TEST_PASSWORD);

    @DynamicPropertySource
    static void isolatedPostgres(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("jwt.secret", () -> TEST_JWT_KEY);
        properties.add("social.token-encryption-key", () -> TEST_ENCRYPTION_KEY);
    }

    @Autowired private BusinessVerificationDraftService draftService;
    @Autowired private BusinessVerificationQueryService queryService;
    @Autowired private BusinessVerificationHistoryService historyService;
    @Autowired private UserRepository userRepository;
    @Autowired private BusinessProfileRepository businessProfileRepository;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void verifyDatasourceAndResetChecklists() throws SQLException {
        assertDisposablePostgresDatasource();
        jdbc.update("UPDATE verification_checklist_versions SET status = 'RETIRED', retired_at = CURRENT_TIMESTAMP "
                + "WHERE status = 'ACTIVE'");
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void createsDraftPinningActiveChecklistAcrossChecklistRotation() {
        UUID v1 = createActiveChecklistVersion("Checklist V1", "BUSINESS_REG");
        User owner = createUser(UserRole.BUSINESS_OWNER, true);
        BusinessProfile profile = createBusinessProfile(owner, "Pinned Studio");

        BusinessVerificationApplicationResponse created = runAs(owner.getId(), () -> draftService.createDraft());

        assertEquals(profile.getId(), created.businessProfileId());
        assertEquals(VerificationAccountType.BUSINESS, created.accountType());
        assertEquals(VerificationApplicationStatus.DRAFT, created.status());
        assertEquals(v1, created.checklistVersion().id());
        assertEquals(1, created.checklistVersion().items().size());
        assertNull(created.submittedAt());

        // Rotate active checklist to v2; existing draft remains pinned to v1
        retireChecklist(v1);
        BusinessVerificationCurrentResponse between = runAs(owner.getId(), queryService::getCurrentApplication);
        assertFalse(between.checklistAvailable());
        assertEquals(v1, between.application().checklistVersion().id());
        createActiveChecklistVersion("Checklist V2", "TAX_CERT");

        BusinessVerificationCurrentResponse current = runAs(owner.getId(), () -> queryService.getCurrentApplication());
        assertFalse(current.verified());
        assertTrue(current.hasActiveApplication());
        assertFalse(current.canCreateDraft());
        assertTrue(current.checklistAvailable());
        assertEquals(v1, current.application().checklistVersion().id());
    }

    @Test
    void failsSafelyWhenNoActiveChecklistExists() {
        User owner = createUser(UserRole.BUSINESS_OWNER, true);
        createBusinessProfile(owner, "No Checklist Co");
        BusinessVerificationCurrentResponse result = runAs(owner.getId(), queryService::getCurrentApplication);
        assertTrue(result.canCreateDraft());
        assertFalse(result.checklistAvailable());

        assertThrows(
                ActiveChecklistNotConfiguredException.class,
                () -> runAs(owner.getId(), () -> draftService.createDraft()));

        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM verification_applications WHERE user_id = ?",
                Integer.class,
                owner.getId()));
    }

    @Test
    void rejectsNonBusinessOwnerInactiveUserAndMissingProfile() {
        createActiveChecklistVersion("Checklist Role Check", "REG_CERT");

        User creator = createUser(UserRole.CREATOR, true);
        assertThrows(AccessDeniedException.class, () -> runAs(creator.getId(), () -> draftService.createDraft()));

        User inactiveOwner = createUser(UserRole.BUSINESS_OWNER, false);
        createBusinessProfile(inactiveOwner, "Inactive Co");
        assertThrows(AccessDeniedException.class, () -> runAs(inactiveOwner.getId(), () -> draftService.createDraft()));

        User ownerWithoutProfile = createUser(UserRole.BUSINESS_OWNER, true);
        assertThrows(
                ResourceNotFoundException.class,
                () -> runAs(ownerWithoutProfile.getId(), () -> draftService.createDraft()));
    }

    @Test
    void enforcesSingleActiveAndAlreadyApprovedConflicts() {
        createActiveChecklistVersion("Checklist Conflicts", "REG_CERT");

        User ownerWithDraft = createUser(UserRole.BUSINESS_OWNER, true);
        createBusinessProfile(ownerWithDraft, "Draft Co");
        runAs(ownerWithDraft.getId(), () -> draftService.createDraft());
        assertThrows(
                ResourceConflictException.class,
                () -> runAs(ownerWithDraft.getId(), () -> draftService.createDraft()));

        User ownerWithPending = createUser(UserRole.BUSINESS_OWNER, true);
        BusinessProfile pendingProfile = createBusinessProfile(ownerWithPending, "Pending Co");
        insertHistoricalApplication(
                ownerWithPending.getId(), pendingProfile.getId(), null, "PENDING",
                Instant.now().minusSeconds(60), null);
        assertThrows(
                ResourceConflictException.class,
                () -> runAs(ownerWithPending.getId(), () -> draftService.createDraft()));

        User approvedOwner = createUser(UserRole.BUSINESS_OWNER, true);
        BusinessProfile approvedProfile = createBusinessProfile(approvedOwner, "Verified Co");
        insertHistoricalApplication(
                approvedOwner.getId(), approvedProfile.getId(), null, "APPROVED",
                Instant.now().minusSeconds(120), Instant.now().minusSeconds(60));
        assertThrows(
                ResourceConflictException.class,
                () -> runAs(approvedOwner.getId(), () -> draftService.createDraft()));

        BusinessVerificationCurrentResponse current =
                runAs(approvedOwner.getId(), () -> queryService.getCurrentApplication());
        assertTrue(current.verified());
        assertFalse(current.hasActiveApplication());
        assertFalse(current.canCreateDraft());
    }

    @Test
    void supportsResubmissionLinkageAndPreservesLegacyNullChecklistHistory() {
        UUID activeChecklistId = createActiveChecklistVersion("Current Checklist", "TAX_ID");
        User owner = createUser(UserRole.BUSINESS_OWNER, true);
        BusinessProfile profile = createBusinessProfile(owner, "Resubmit Co");
        User admin = createUser(UserRole.ADMIN, true);

        Instant priorTime = Instant.now().minusSeconds(600);
        UUID priorRejectedId = insertHistoricalApplication(
                owner.getId(), profile.getId(), null, "REJECTED", priorTime, priorTime.plusSeconds(60));
        jdbc.update(
                "INSERT INTO verification_documents "
                        + "(verification_application_id, document_type, file_name, object_key, content_type, size_bytes) "
                        + "VALUES (?, 'TAX_ID', 'legacy.pdf', 'private/legacy.pdf', 'application/pdf', 2048)",
                priorRejectedId);
        jdbc.update(
                "INSERT INTO verification_decisions "
                        + "(verification_application_id, reviewed_by_user_id, decision, remarks) "
                        + "VALUES (?, ?, 'REJECTED', 'Document unreadable')",
                priorRejectedId, admin.getId());

        var before = applicationHistoryRows(priorRejectedId);
        BusinessVerificationCurrentResponse prior = runAs(owner.getId(), queryService::getCurrentApplication);
        assertNull(prior.application().checklistVersion());
        assertTrue(prior.checklistAvailable());
        BusinessVerificationApplicationResponse resubmission =
                runAs(owner.getId(), () -> draftService.createDraft());

        assertEquals(before, applicationHistoryRows(priorRejectedId));
        assertEquals(priorRejectedId, resubmission.previousApplicationId());
        assertEquals(activeChecklistId, resubmission.checklistVersion().id());

        List<BusinessVerificationApplicationResponse> history =
                runAs(owner.getId(), () -> historyService.getApplicationHistory());
        assertEquals(2, history.size());
        assertEquals(resubmission.id(), history.get(0).id());
        assertEquals(priorRejectedId, history.get(0).previousApplicationId());

        assertEquals(priorRejectedId, history.get(1).id());
        assertNull(history.get(1).checklistVersion());
        assertEquals(1L, history.get(1).documentCount());
        assertEquals(1, history.get(1).decisions().size());
        assertEquals("Document unreadable", history.get(1).decisions().getFirst().remarks());
    }

    private List<?> applicationHistoryRows(UUID id) {
        return List.of(jdbc.queryForMap("SELECT * FROM verification_applications WHERE id = ?", id),
                jdbc.queryForList("SELECT * FROM verification_documents WHERE verification_application_id = ? ORDER BY id", id),
                jdbc.queryForList("SELECT * FROM verification_decisions WHERE verification_application_id = ? ORDER BY id", id));
    }

    @Test
    void correctionRemainsCurrentEvenWithNewerHistoryAndBlocksAnotherApplication() {
        User owner = createUser(UserRole.BUSINESS_OWNER, true);
        BusinessProfile profile = createBusinessProfile(owner, "Correction");
        UUID id = insertHistoricalApplication(owner.getId(), profile.getId(), null, "NEEDS_CHANGES",
                Instant.now().minusSeconds(300), Instant.now().minusSeconds(200));
        insertHistoricalApplication(owner.getId(), profile.getId(), null, "REJECTED",
                Instant.now().minusSeconds(100), Instant.now());
        jdbc.update("""
                INSERT INTO verification_documents
                    (verification_application_id, document_type, file_name, object_key, content_type, size_bytes)
                VALUES (?, 'TEST', 'fixture.pdf', 'fixture', 'application/pdf', 100)
                """, id);
        jdbc.update("""
                INSERT INTO verification_decisions (verification_application_id, reviewed_by_user_id, decision)
                VALUES (?, ?, 'NEEDS_CHANGES')
                """, id, createUser(UserRole.ADMIN, true).getId());
        var before = applicationHistoryRows(id);
        assertThrows(ResourceConflictException.class, () -> runAs(owner.getId(), draftService::createDraft));
        createActiveChecklistVersion("Checklist", "TEST");
        assertThrows(ResourceConflictException.class, () -> runAs(owner.getId(), draftService::createDraft));
        BusinessVerificationCurrentResponse result = runAs(owner.getId(), queryService::getCurrentApplication);
        assertTrue(result.hasActiveApplication());
        assertFalse(result.canCreateDraft());
        assertEquals(id, result.application().id());
        assertEquals(VerificationApplicationStatus.NEEDS_CHANGES, result.currentStatus());
        assertEquals(1, result.application().documentCount());
        assertEquals(1, result.application().decisions().size());
        var history = runAs(owner.getId(), historyService::getApplicationHistory);
        assertEquals(2, history.size());
        assertEquals(result.application(), history.getLast());
        assertEquals(before, applicationHistoryRows(id));
    }

    @Test
    void tiedRejectionsUseSamePostgresUuidOrderingForCurrentHistoryAndNewPredecessor() {
        User owner = createUser(UserRole.BUSINESS_OWNER, true);
        BusinessProfile profile = createBusinessProfile(owner, "Tied");
        createActiveChecklistVersion("Checklist", "TEST");
        Instant time = Instant.now().minusSeconds(3600);
        UUID a = insertHistoricalApplication(owner.getId(), profile.getId(), null, "REJECTED", time, time);
        UUID b = insertHistoricalApplication(owner.getId(), profile.getId(), null, "REJECTED", time, time);
        // PostgreSQL compares UUID bytes unsigned, unlike Java UUID.compareTo.
        UUID expected = a.toString().compareTo(b.toString()) > 0 ? a : b;
        assertEquals(expected, runAs(owner.getId(), queryService::getCurrentApplication).application().id());
        assertEquals(expected, runAs(owner.getId(), historyService::getApplicationHistory).getFirst().id());
        assertEquals(expected, runAs(owner.getId(), draftService::createDraft).previousApplicationId());
    }

    @Test
    void concurrentDraftCreationAllowsExactlyOneSuccess() throws Exception {
        createActiveChecklistVersion("Concurrency Checklist", "REG_CERT");
        User owner = createUser(UserRole.BUSINESS_OWNER, true);
        createBusinessProfile(owner, "Concurrent Co");
        raceDraftCreation(owner);
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM verification_applications WHERE user_id = ?",
                Integer.class, owner.getId()));
    }

    @Test
    void concurrentReapplicationCreatesExactlyOneLinkedDraft() throws Exception {
        createActiveChecklistVersion("Checklist", "TEST");
        User owner = createUser(UserRole.BUSINESS_OWNER, true);
        BusinessProfile profile = createBusinessProfile(owner, "Reapply");
        UUID rejected = insertHistoricalApplication(owner.getId(), profile.getId(), null, "REJECTED",
                Instant.now().minusSeconds(600), Instant.now().minusSeconds(300));
        var before = applicationHistoryRows(rejected);
        UUID winner = raceDraftCreation(owner);
        var history = runAs(owner.getId(), historyService::getApplicationHistory);
        assertEquals(2, history.size());
        assertEquals(winner, history.getFirst().id());
        assertEquals(VerificationApplicationStatus.DRAFT, history.getFirst().status());
        assertEquals(rejected, history.getFirst().previousApplicationId());
        assertEquals(rejected, history.getLast().id());
        assertEquals(before, applicationHistoryRows(rejected));
    }

    private UUID raceDraftCreation(User owner) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Callable<AttemptOutcome> task = () -> {
                ready.countDown();
                assertTrue(start.await(5, TimeUnit.SECONDS));
                try {
                    BusinessVerificationApplicationResponse created =
                            runAs(owner.getId(), () -> draftService.createDraft());
                    return new AttemptOutcome(true, created.id(), null);
                } catch (Throwable failure) {
                    return new AttemptOutcome(false, null, failure);
                }
            };

            Future<AttemptOutcome> first = workers.submit(task);
            Future<AttemptOutcome> second = workers.submit(task);
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            AttemptOutcome outcome1 = first.get(15, TimeUnit.SECONDS);
            AttemptOutcome outcome2 = second.get(15, TimeUnit.SECONDS);

            int successes = (outcome1.success() ? 1 : 0) + (outcome2.success() ? 1 : 0);
            assertEquals(1, successes);

            AttemptOutcome failed = outcome1.success() ? outcome2 : outcome1;
            assertInstanceOf(ResourceConflictException.class, failed.failure());

            return outcome1.success() ? outcome1.applicationId() : outcome2.applicationId();
        } finally {
            workers.shutdownNow();
            workers.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    private void assertDisposablePostgresDatasource() throws SQLException {
        assertNotNull(jdbc.getDataSource());
        try (Connection connection = jdbc.getDataSource().getConnection()) {
            assertEquals(POSTGRES.getJdbcUrl(), connection.getMetaData().getURL());
            assertTrue(connection.getMetaData().getDatabaseProductVersion().startsWith("17."));
            assertEquals(TEST_DATABASE_NAME, connection.getCatalog());
        }
    }

    private User createUser(UserRole role, boolean active) {
        User user = new User("Test " + role, "bv-" + UUID.randomUUID() + "@example.test", "hash", role);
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

    private void retireChecklist(UUID versionId) {
        jdbc.update(
                "UPDATE verification_checklist_versions "
                        + "SET status = 'RETIRED', retired_at = CURRENT_TIMESTAMP WHERE id = ?",
                versionId);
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

    private <T> T runAs(UUID userId, Callable<T> action) {
        // Deliberately grant ROLE_BUSINESS_OWNER in SecurityContext to prove services check persisted DB role/active state.
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        userId.toString(),
                        null,
                        List.of(new SimpleGrantedAuthority("ROLE_BUSINESS_OWNER"))));
        try {
            return action.call();
        } catch (RuntimeException runtimeException) {
            throw runtimeException;
        } catch (Exception exception) {
            throw new RuntimeException(exception);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private record AttemptOutcome(boolean success, UUID applicationId, Throwable failure) {
    }
}
