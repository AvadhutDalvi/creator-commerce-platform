# Development status

**Onboarding Git baseline recorded on 14 December 2026** — branch `develop`, commit `a653f56815f06504afb66b816865e9ddaa53ef61` (`merge: add business verification foundation and APIs`). The local `origin/develop` reference matched HEAD at onboarding. Remote state and live database migration status were not independently checked.

The [project context](../PROJECT_CONTEXT.md) describes the architecture and working conventions. The onboarding baseline predates Milestone 3.1 and later work. It does not establish the current revision, deployment or applied migration versions.

**Historical decision · 17 December 2026** — The owner [accepted the Business Verification document management backend through B6](architecture/business-verification-mvp-closure.md) for MVP development. B6.1 remains deferred and incomplete.

**Current status** — The owner accepted C1, C1-R1 and C2 for MVP backend development. Verified businesses can publish directly. Administrators still approve Business Verification applications, with no separate campaign approval step. Business Verification remains implemented through B7.3, including the accepted owner-read consistency remediation. Frontend integration is incomplete. Staging and production deployment remain unapproved.

## Completed work

| Area | Implemented functionality |
| --- | --- |
| Identity and shared infrastructure | Creator and business registration, BCrypt login, signed JWTs, current user, role checks, API responses, exception handling and health |
| Creator profiles and categories | Owner profile updates, public username lookup, active category listing and multiple category associations |
| Business profiles | Registration creates the profile. Owners can retrieve and update it. |
| YouTube integration | YouTube is the only enabled MVP social provider. OAuth initiation and callback, single-use state, PKCE, channel lookup, encrypted credentials, refresh, reconnect, account listing and local disconnect are implemented. |
| Business Verification | Fixed V1 requirements, owner-authorized drafts, private PDFs and recovery, immutable submission snapshots, administrator review, audited approval or rejection, owner status and history. |
| Campaigns | Active business owners can create multiple complete drafts, list and retrieve their campaigns across statuses, and replace draft fields with an expected version. Verified, eligible owners can publish directly with a mandatory audit event. See the [campaign API and transaction flows](api/campaigns.md). |

## Business Verification milestones

| Completed milestone | Evidence and behavior |
| --- | --- |
| 1. Database foundation | [V11 migration](../backend/src/main/resources/db/migration/V11__add_business_verification_foundation.sql) extends [V2](../backend/src/main/resources/db/migration/V2__create_verification_module.sql), backfills business ownership, permits business drafts and enforces checklist activation and immutability. V11 originally limited each business profile to one `DRAFT` or `PENDING`. |
| 2. Domain and draft creation | Entities and repositories cover applications, checklist versions, checklist items, documents and decisions. The [draft service](../backend/src/main/java/com/creatorcommerce/platform/businessverification/service/BusinessVerificationDraftService.java) resolves an active business owner, locks the profile, rejects active or previously approved applications and pins a nonempty active checklist. |
| 3. Owner APIs and queries | The [controller](../backend/src/main/java/com/creatorcommerce/platform/businessverification/controller/BusinessVerificationController.java) exposes draft creation, current status and history. The [current query](../backend/src/main/java/com/creatorcommerce/platform/businessverification/service/BusinessVerificationQueryService.java) prefers an active application, then the latest record. [History](../backend/src/main/java/com/creatorcommerce/platform/businessverification/service/BusinessVerificationHistoryService.java) loads newest first, batches related data and supports legacy records without checklists. |

### 3.1. Business verification lifecycle alignment

[V12](../backend/src/main/resources/db/migration/V12__align_business_verification_open_application_lifecycle.sql) includes `NEEDS_CHANGES` alongside `DRAFT` and `PENDING` in the business open-application index. The V2 pending index is unchanged. Current status prefers an open application. History and latest selection break equal creation timestamps by descending UUID.

| Status | Current behavior |
| --- | --- |
| `NEEDS_CHANGES` | Historical applications remain open and visible. A new draft returns HTTP 409. B7.3 cannot issue this decision. |
| `REJECTED` | An eligible owner can create a new draft linked to the rejected application. |
| `APPROVED` | Any previous approval blocks ordinary reapplication. |

The [application factory](../backend/src/main/java/com/creatorcommerce/platform/businessverification/entity/VerificationApplication.java), draft service and [draft tests](../backend/src/test/java/com/creatorcommerce/platform/businessverification/service/BusinessVerificationDraftServiceTest.java) reflect the current rule. The [database design](database/database-design.md) records the V11/V12 distinction. Document correction and same-application resubmission are still future work.

`GET /api/business/verification/current` reports `hasActiveApplication=true` for all three open states. `canCreateDraft` is true only if there is no open application and no previous approval. The separate `checklistAvailable` field indicates a nonempty active platform checklist, independently of the checklist pinned to a historical application. An eligible business without a usable checklist still receives HTTP 503 on draft creation.

### Fixed business verification requirements

Milestone 4 adds [V13](../backend/src/main/resources/db/migration/V13__provision_fixed_business_verification_requirements.sql) and the read-only [requirements service](../backend/src/main/java/com/creatorcommerce/platform/businessverification/service/BusinessVerificationRequirementsService.java). Show all three options in version 1. GST is a platform requirement regardless of legal registration obligations. No applicability questions or automatic validation apply.

| Order | Document type | Display name | `required` | `requirementType` |
| --- | --- | --- | --- | --- |
| 1 | `BUSINESS_CERTIFICATE` | Business Certificate | true | MANDATORY |
| 2 | `GST_CERTIFICATE` | GST Certificate | true | MANDATORY |
| 3 | `UDYAM_CERTIFICATE` | Udyam Certificate | false | OPTIONAL |

`GET /api/business/verification/requirements` takes no selectors. The authenticated principal identifies the owner. The resolver checks the persisted role and active account, then finds the owner's profile. GET never creates or updates an application.

HTTP 200 uses the standard `success`, `message`, `data`, `timestamp` envelope. The [data contract](../backend/src/main/java/com/creatorcommerce/platform/businessverification/dto/BusinessVerificationRequirementsResponse.java) contains `source`, `applicationId`, `checklistVersionId`, `versionNumber`, `title`, `description` and `items`. Each item includes `documentType`, `displayName`, `description`, `required`, `requirementType` and `displayOrder`. Draft, current and history item summaries also derive `requirementType` from the existing boolean.

Selection proceeds in this order.

1. For `DRAFT`, `PENDING` or `NEEDS_CHANGES`, return `APPLICATION_CHECKLIST` with that application's ID and pinned version, even after retirement.
2. Otherwise any prior approval still blocks a new draft. Return the approved application's pinned version and ID, choosing descending creation time then descending UUID among approvals.
3. With no application or only rejections, return `ACTIVE_CHECKLIST` with a null application ID. History retains the original versions.

HTTP 401 covers unauthenticated requests, 403 covers forbidden actors and 404 covers a missing user or profile. A missing or empty required pin returns 409 without reassignment. A missing or empty active checklist returns 503 when an active version is needed. See [database design](database/database-design.md) for V13 conflict handling.

### Milestone 5 · Document management accepted through B6

[V14](database/database-design.md#v14-managed-documents) tracks PDF metadata, replacement history and upload operations. With storage enabled, the [owner APIs](architecture/private-business-pdfs.md#owner-document-api) allow draft-only upload and replacement, history, operation polling and private downloads of active, undeleted originals. Validation rejects malformed, encrypted or oversized PDFs (5 MiB maximum). B6 hardened oversized-request handling and download disconnects.

Idempotency keys identify upload retries. [Recovery](../backend/src/main/java/com/creatorcommerce/platform/businessverification/service/BusinessVerificationDocumentRecoveryService.java) inspects uncertain operations and checks the private original against its expected digest before publication. It avoids automatic redispatch. An unconfirmed operation can block another upload for that type and prevent submission, even for optional evidence.

### B7.1–B7.3 · Submission, review and decisions

| Stage | Implemented behavior |
| --- | --- |
| B7.1 · Submission | The authenticated owner submits a draft without selecting evidence IDs. The service checks the pinned checklist, mandatory documents and unfinished operations. [V15](../backend/src/main/resources/db/migration/V15__add_business_verification_submission_snapshots.sql) seals the first submission and its exact evidence membership, including active optional evidence. The application becomes `PENDING`. |
| B7.2 · Review | Persisted active administrators can page through eligible pending submissions, view current profile details and inspect the pinned requirements and submitted evidence. [Private retrieval](../backend/src/main/java/com/creatorcommerce/platform/businessverification/service/AdminVerificationEvidenceService.java) verifies the original, rechecks administrator access and snapshot membership after transfer, and records access before releasing bytes. Historical pending applications without snapshots are excluded. |
| B7.3 · Decisions | The [decision service](../backend/src/main/java/com/creatorcommerce/platform/businessverification/service/AdminVerificationDecisionService.java) locks the application and revalidates the persisted administrator under lock. [V16](../backend/src/main/resources/db/migration/V16__add_business_verification_submission_decisions.sql) allows one immutable managed decision per submission. Approval or rejection, the review timestamp and the audit event commit together. Remarks are owner-visible, optional for approval and mandatory for rejection, with a 1,000-character limit after trimming. |

Current status and history include decision outcomes, remarks, timestamps and submission IDs and numbers. Historical decisions without a known submission retain null attribution. Decided applications leave the pending queue.

**Independent review and accepted remediation.** The [B7.3 review](architecture/business-verification-b7-3-independent-review.md) returned **PASS WITH CONCERNS** and identified mixed snapshots during concurrent decisions. Both owner reads now use read-only PostgreSQL `REPEATABLE_READ` transactions. Each response reflects one snapshot. A decision committed during a read may first appear in the next request.

**Current MVP scope.** Administrator decisions are limited to approval and rejection. B7.4 requests for changes, same-application correction and resubmission, Checklist V2 and conditional GST or Udyam declarations remain deferred.

### Outstanding verification and deployment requirements

- **Frontend and staging configuration.** Complete the owner and administrator journeys. Decide how browser origins will be handled through CORS or a same-origin proxy, configure document storage explicitly and validate packaged PDF parser execution and capacity under staging limits.
- **B6.1 · Live storage.** Verify the REST workflow with synthetic PDFs in a confirmed isolated Cloudinary environment with safe cleanup. Resolve [ambiguous upload responses and per-asset deletion acknowledgements](architecture/business-verification-b6-1-adapter-remediation.md). A missing public ID alone cannot confirm a dispatched deletion. Account for concurrent mutation and orphaned assets.
- **Recovery.** Provide escalation and a reliable operator resolution path for persistently uncertain uploads. Reconcile already published documents against missing or changed provider objects. Review any snapshotless pending records before using historical data.
- **Production.** Malware scanning and quarantine are unimplemented. Define monitoring and alerts, retention and deletion policy, backup and recovery procedures, access controls, secret rotation and production security checks. See the [document management backlog](architecture/business-verification-mvp-closure.md#deferred-backlog-and-production-readiness-requirements).

## Campaigns and roadmap

| Milestone or activity | Owner decision and current scope |
| --- | --- |
| Business Verification | Document management accepted through B6. B6.1 remains deferred and incomplete. B7.1–B7.3 are implemented with the accepted owner-read fix. B7.4 remains deferred. |
| C1 — Campaign Foundation and Draft Management | **Accepted** for MVP backend development, including [V17](database/database-design.md#71-campaigns) and the four owner endpoints. |
| C1-R1 — Campaign Security, Consistency and Regression Hardening | **Accepted**. The independent remediation review returned **PASS**. Final owner approval received. No mandatory production remediation remains. |
| C1 integration | C1 and C1-R1 merged through PR #9. Recorded `develop` merge commit `493f4583e085bd90da0ec47f6b255bcb0e1dde3a`. |
| C2 — Direct Campaign Publication | **Accepted**. The owner accepted the independent **PASS WITH CONCERNS** verdict and deferred all eight findings. No mandatory production remediation was identified. |
| C2 documentation and Git integration | Documentation alignment complete, pending owner review. Git operations remain pending separate owner authorization. |
| C3 — Creator Campaign Discovery | Proposed next milestone. Scope has not been finalized. Work has not started. |
| Later marketplace work | Creator applications, selection, negotiation, collaboration and payments remain future work. |

### Accepted C2 verification baseline

The independent review reconciled **70 Surefire class reports** against their text summaries. All 535 previously accepted test-case identities were represented, with zero missing. All 54 additional C2 cases passed. These are recorded results from implementation and review. Documentation alignment did not rerun verification.

| Backend total | Passed | Failures | Errors | Skipped |
| ---: | ---: | ---: | ---: | ---: |
| 589 | 578 | 0 | 0 | 11 |

All skips were existing Instagram cases. All **115 campaign tests** passed. The **87 PostgreSQL 17-backed cases** include 29 concurrency cases and 6 embedded HTTP cases. Real HTTP transport covered declared and unknown-length chunked bodies. PostgreSQL tests exercised competing writers, managed verification approval, midnight lock waits and rollback after audit failures.

The recorded isolated clean Maven verification succeeded from `backend/`. It required synthetic process-local settings, live integrations disabled and a disposable PostgreSQL 17 Testcontainers default datasource named `c2_regression`, including for the social refresh-lock test. Campaign fixtures used their own disposable containers. **The command alone does not establish isolation.**

```powershell
.\mvnw.cmd --offline "-Dspring.datasource.driver-class-name=" clean verify
```

Spring Boot repackaging and independent archive inspection succeeded. The eight affected production class hashes matched their compiled counterparts. All 17 packaged migration hashes matched source. Packaged startup, staging and release readiness remain unverified.

### C2 independent review findings

The owner approved all eight deferrals below. These IDs identify review findings, separate from the C2 technical decisions. No C2-R1 remediation cycle is authorized.

| Finding | Severity | Owner-approved disposition |
| --- | --- | --- |
| C2-01 · Earlier Business Verification pools | Medium · test infrastructure | Investigate and clean up pool and container lifecycles under separate authorization before release-readiness verification. |
| C2-02 · Publication versus PUT | Low | Isolate the non-draft conflict by using the resulting version or checking the specific error. The waiting PUT also has a stale version. |
| C2-03 · Raw database comparisons | Low | Extend rollback and denial assertions beyond DTOs or partial rows to include ownership, legacy label, content, lifecycle, timestamps and version. |
| C2-04 · Generated SQL observation | Low | Require observation of the eligibility query in both approval interleavings. SQL formatting changes can bypass one PID assertion. |
| C2-05 · Shared test clock | Low | Protect the mutable clock or explicitly serialize these cases before enabling parallel test methods. |
| C2-06 · Verification revocation | Informational | Reassess synchronization of approval checks if revocation, suspension or expiry is introduced. |
| C2-07 · Publication audit uniqueness | Informational | Accepted design limitation. Campaign locking and state checks prevent duplicates through the supported path. V7 has no publication-specific uniqueness constraint. |
| C2-08 · Non-Git inventory | Informational | Accepted evidence limitation. Exclusions and metadata-only entries limit preservation claims to the inventoried scope. |

**C2-01 remains open.** The reviewer traced 15 background PostgreSQL connection refusals to seven earlier Business Verification application contexts. No identified originating pool belonged to the new C2 publication tests. No associated failed active campaign database operation, missing case or additional skip was identified. The strongest explanation is that Spring contexts and their Hikari pools outlived class-scoped disposable PostgreSQL containers. The exact shutdown sequence remains unproven. This warrants test-infrastructure maintenance. No C2 production defect was established.

### Accepted C1-R1 verification baseline

The independent review reconciled **66 Surefire class reports** from the isolated clean build. These are recorded results. Documentation alignment involved no new build or test execution.

| Backend total | Passed | Failures | Errors | Skipped |
| ---: | ---: | ---: | ---: | ---: |
| 535 | 524 | 0 | 0 | 11 |

All 11 skips were existing Instagram cases. All **61 campaign tests** passed, including **38 PostgreSQL 17-backed cases**. Those 38 include [14 concurrency cases](../backend/src/test/java/com/creatorcommerce/platform/campaign/integration/CampaignConcurrencyTest.java) and [4 real embedded HTTP cases](../backend/src/test/java/com/creatorcommerce/platform/campaign/integration/CampaignHttpTest.java) covering declared-length and chunked bodies.

Both detail regressions reproduced mixed snapshots before the fix. Afterward, an in-flight GET retained the earlier state across deactivation or demotion and a campaign change. A new request returned 403. The listing test observed completed content and count queries on opposite sides of a committed insert. Lock tests checked the specific PostgreSQL holder and waiter PIDs.

**Isolation prerequisite.** The recorded command below ran from `backend/` with synthetic process-local settings, live providers disabled and the default datasource explicitly routed to disposable PostgreSQL 17 Testcontainers database `c1_r1_regression`. The social refresh locking test used that isolated database. Confirm those safeguards before any repeat execution. The command alone does not establish isolation.

```powershell
.\mvnw.cmd --offline "-Dspring.datasource.driver-class-name=" clean verify
```

Clean compilation, verification and Spring Boot repackaging succeeded. Independent archive inspection of `creator-commerce-api-0.0.1-SNAPSHOT.jar` confirmed the launcher, both remediated classes and V17. Packaged application startup remains unverified. A runtime smoke test requires separate approval.

### Owner-approved deferrals

The owner deferred these non-blocking findings without starting C1-R2.

| Finding | Severity | Deferred work |
| --- | --- | --- |
| C1-03 | Low | Rehearse [V17 lock acquisition](database/database-design.md#71-campaigns) at representative volume before deployment. |
| R1-01 | Low | Isolate title overflow in the supplementary Unicode regression. Its replacement also overflows the description, so either field can cause rejection. No production validation defect was established. |
| R1-02 | Informational | Add a dedicated regression for a request stream throwing `IOException`. |
| R1-03 | Informational | Revisit SQL observation when changing persistence providers or generated statement formatting. |

### Remaining campaign scope

The approved MVP flow is `DRAFT` → `PUBLISHED`. The previous campaign submission and administrator approval proposal is superseded. Campaign reporting, administrative moderation, pause, closure, deletion, republication and published editing are unsupported. Partial drafts, autosave and draft creation idempotency are deferred. A retry after a lost create response may produce another draft. Platform-wide request limits, rate limiting and slow-client protection remain separate infrastructure work.

## Other unfinished work

| Status | Scope |
| --- | --- |
| Partial | YouTube refresh logic exists. Automated refresh scheduling is absent. [Disconnect](api/social-accounts.md) removes local credentials and retains profile history. It does not revoke access at Google. |
| Schema foundations | Creator portfolios, creator verification, campaign applications, offers, collaborations, deliverables, disputes, reviews, payments, notifications and outbox processing lack complete workflows. Business Verification writes evidence-access and decision events. C2 records publication events. |
| Planned and unimplemented | Creator and campaign discovery, applications, applicant selection and ranking, communication and invitations, negotiation and collaboration workflows, mutual acceptance of immutable final terms, budget reservations and aggregate commitment enforcement, Razorpay processing and settlement, versioned fee accounting and the frontend. |
| Explicitly deferred | Instagram OAuth/API activation, platform fee activation, OCR, AI verification and automatic government registry checks. |

## Historical verification after the B7.3 owner-read fix · 23 December 2026

The [PostgreSQL 17 consistency tests](../backend/src/test/java/com/creatorcommerce/platform/businessverification/service/BusinessVerificationOwnerReadConsistencyIntegrationTest.java) reproduced the defect before remediation. Six concurrent cases failed and two sequential controls passed. After the fix, all eight passed. The concurrent tests checked actual isolation through the transaction-bound JPA session, paused after real queries, confirmed an independent administrator commit and compared the in-flight and fresh responses.

The recorded full backend run had **474 tests, 463 passed, zero failures or errors and 11 disabled Instagram cases skipped**. All 329 Business Verification tests passed, including the eight consistency tests. These historical results do not verify live Cloudinary delivery, deployment or release approval.

## Milestone 5 test evidence · 17 December 2026

These are historical runs with overlapping coverage. Do not add the counts together.

**B6 — document management acceptance baseline.** The [full backend regression](architecture/business-verification-b6.md) recorded 311 tests across 43 suites. All 166 Business Verification tests passed. Overall, 300 passed, 11 Instagram cases were skipped and there were no failures or errors. The targeted rerun passed 22 cases after fixes. Real loopback HTTP and disposable PostgreSQL 17 exercised the owner workflow with mocked storage.

**B6.1 — deferred.** The [live preflight](architecture/business-verification-b6-1.md) stopped before provider execution. The [initial offline run](architecture/business-verification-b6-1-safety-review.md) passed 14 mocked cases. The [final offline run](architecture/business-verification-b6-1-final-hardening.md) passed 35, including those 14. Five passing cases reproduced known limitations. The later adapter investigation made no production changes and ran no tests.

### B5 owner document API verification

The final [targeted run](architecture/private-business-pdfs.md#verification) passed all 15 cases. Seven standalone controller cases checked the operation states. Eight [MockMvc integration tests](../backend/src/test/java/com/creatorcommerce/platform/businessverification/controller/BusinessVerificationDocumentApiIntegrationTest.java) used signed JWTs, PostgreSQL 17, synthetic PDFs and mocked storage. Coverage includes account and resource authorization, replay, replacement history, private delivery headers, upload limits and safe errors. MockMvc exercised the 5 MiB boundary and checked servlet configuration. A real HTTP multipart transfer and live Cloudinary calls were outside this run.

From `backend/`, `.\mvnw.cmd clean test` succeeded across 42 suites with 299 tests, 288 passes, zero failures or errors and 11 skipped Instagram cases. All 154 Business Verification tests passed. The disposable default database reached V14 and was removed.

### B4 upload and recovery verification

The [targeted run](architecture/private-business-pdfs.md#verification) passed 30 tests, including 11 PostgreSQL 17 [upload integration tests](../backend/src/test/java/com/creatorcommerce/platform/businessverification/service/BusinessVerificationDocumentUploadTest.java). These use synthetic PDFs and mocked storage. They cover replay, concurrent uploads and replacements, draft closure during transfer, stale attempts, provider failures, digest mismatch, cleanup and recovery after a forced PostgreSQL insert failure. No live Cloudinary run was enabled in the B4 test process.

From `backend/`, `.\mvnw.cmd clean test` succeeded across 40 suites. Of 284 tests, 273 passed and 11 Instagram tests were skipped, with zero failures or errors. All 139 Business Verification tests ran. The isolated default database reached V14 and was removed. Earlier test connection pools logged closed connections during later suites. The application context test passed using a separate pool.

### B3 PDF and storage verification

The [validation and storage checks](architecture/private-business-pdfs.md#verification) passed 15 validator and 16 adapter/configuration tests. The standalone live Cloudinary adapter test passed twice, including a repeat after timeout changes. Those runs did not verify the full REST workflow or establish account isolation. Each run used a new synthetic PDF, checked metadata and identical original bytes via `privateDownload()`, repeated deletion and confirmed absence. The packaged parser also accepted a synthetic PDF and rejected malformed input.

From `backend/`, `.\mvnw.cmd clean test` passed with 270 tests across 38 suites, 259 passes, no failures or errors and 11 disabled Instagram cases. All 125 Business Verification tests ran. The live test is separate. All ten PostgreSQL Testcontainers classes ran and the disposable default datasource reached V14. Malware scanning, real-certificate testing, production provider verification and application-level file access are outside this evidence.

### B2 database verification

From `backend/`, `.\mvnw.cmd clean test` succeeded with 239 tests across 36 suites. There were 228 passes, zero failures, zero errors and 11 disabled Instagram cases. All 94 Business Verification tests ran, including 44 PostgreSQL tests. The earlier targeted run passed 92 before two additional repository checks were added. All ten PostgreSQL 17 Testcontainers classes ran. The separate disposable default datasource had a successful V14 migration before cleanup.

The [migration tests](../backend/src/test/java/com/creatorcommerce/platform/businessverification/migration/BusinessVerificationV14MigrationTest.java) cover clean installation, V13 upgrade, preservation of legacy business and creator rows, managed metadata and size boundaries. The [repository tests](../backend/src/test/java/com/creatorcommerce/platform/businessverification/repository/BusinessVerificationDocumentPersistenceTest.java) cover JPA round trips, concurrent reservations, operation transitions, idempotency, current counts, replacement scope and transaction rollback. These checks use synthetic metadata. No file contents or live provider transfers were tested in B2.

## Milestone 4 verification · 14 December 2026

From `backend/`, both builds succeeded. The full run includes the targeted tests.

| Command | Total | Passed | Failed | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: | ---: |
| `.\mvnw.cmd "-Dtest=BusinessVerification*Test,VerificationApplicationTest,ChecklistItemTest" test` | 85 | 85 | 0 | 0 | 0 |
| `.\mvnw.cmd clean test` | 230 | 219 | 0 | 0 | 11 |

Surefire recorded 34 suites, with 22 more passing tests than the historical 3.1 run. All 11 skips were disabled Instagram cases. All eight PostgreSQL 17 Testcontainers classes ran, including 35 Business Verification migration and integration tests. A separate empty PostgreSQL 17 container served the default datasource. V13 success was confirmed before cleanup.

[V13 tests](../backend/src/test/java/com/creatorcommerce/platform/businessverification/migration/BusinessVerificationV13MigrationTest.java) covered clean installation, upgrade from V12, immutability and conflicting configurations. Failure preserved checklist and application rows, leaving V12 current and V13 pending without a failed entry. After manual completion and activation of a matching draft in a disposable fixture, retry succeeded without repair. A repeat run applied zero migrations. No deployed catalog was checked or reconciled.

[Owner HTTP tests](../backend/src/test/java/com/creatorcommerce/platform/businessverification/security/BusinessVerificationRequestSecurityIntegrationTest.java) checked role changes, owner isolation, selection and errors. The [seeded catalog test](../backend/src/test/java/com/creatorcommerce/platform/businessverification/service/BusinessVerificationRequirementsPostgresIntegrationTest.java) followed preview, draft, current status and history through checklist retirement and replacement.

## Milestone 3.1 verification · 14 December 2026

From `backend/`, `.\mvnw.cmd "-Dtest=BusinessVerification*Test,VerificationApplicationTest" test` passed all 63 verification tests. The full `.\mvnw.cmd clean test` build succeeded with 30 suites. The verification subset is included in the full totals.

| Scope | Total | Passed | Failed | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: | ---: |
| Full backend | 208 | 197 | 0 | 0 | 11 |
| Verification unit and direct controller | 40 | 40 | 0 | 0 | 0 |
| Verification PostgreSQL 17 Testcontainers | 23 | 23 | 0 | 0 | 0 |

All 11 skips were disabled Instagram provider cases. The full run used a separate empty PostgreSQL 17 container for the default datasource and confirmed a successful V12 entry before removing that container.

[V12 tests](../backend/src/test/java/com/creatorcommerce/platform/businessverification/migration/BusinessVerificationV12MigrationTest.java) verified the open-state matrix, creator pending uniqueness and conflict diagnostics. Failure preserved application, document and decision rows and both indexes. Flyway remained at V11 with V12 pending and no failed entry. After simulated manual resolution in disposable fixtures, retry succeeded without repair and the next run applied zero migrations. No deployed data was inspected or reconciled.

## Historical test evidence

The onboarding audit inspected 28 local Maven Surefire XML reports dated **13 December 2026** in `backend/target/surefire-reports/`. These figures describe a prior run. The original onboarding review did not rerun Maven.

| Historical result | Total | Passed | Failed | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: | ---: |
| All suites | 179 | 168 | 0 | 0 | 11 |
| Business Verification subset | 34 | 34 | 0 | 0 | 0 |

The 11 skips correspond to disabled Instagram provider tests. The verification subset includes 19 service and controller tests plus 15 PostgreSQL tests covering [V11 migration integrity](../backend/src/test/java/com/creatorcommerce/platform/businessverification/migration/BusinessVerificationV11MigrationTest.java), [domain behavior and concurrent drafts](../backend/src/test/java/com/creatorcommerce/platform/businessverification/service/BusinessVerificationDomainPostgresIntegrationTest.java) and [HTTP authorization](../backend/src/test/java/com/creatorcommerce/platform/businessverification/security/BusinessVerificationRequestSecurityIntegrationTest.java).

### Evidence limitations and technical risks

- The December 13 reports alone cannot establish their exact producing commit, command or overall Maven build outcome.
- PostgreSQL 17 Testcontainers classes can skip when Docker is unavailable. Confirm their execution separately from the overall Maven result.
- [SocialTokenRefreshLockIntegrationTest](../backend/src/test/java/com/creatorcommerce/platform/social/service/SocialTokenRefreshLockIntegrationTest.java) writes fixtures through the configured datasource. Ensure it points to a disposable test database before running the full suite from `backend/` with `.\mvnw.cmd clean test`.
- Dedicated identity, creator profile and category test suites are absent. Request-security integration tests exercise some JWT paths. Persisted role and active-account checks vary by service.
- The [ERD](database/erd.md) includes six verification tables through V14. Some unrelated social integration labels predate V10. Use the migrations for the physical schema.

## Working boundary

Follow [Agents.md](../Agents.md) for Git safety. The owner controls Git operations and further scope. Leave the unrelated root-level `src/` directory untouched.
