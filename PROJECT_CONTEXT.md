# Creator Commerce Platform (InfluenceBridge)

InfluenceBridge connects businesses with creators. The backend supports registration and onboarding, creator and business profiles, shared categories, YouTube OAuth, Business Verification through manual administrator decisions (B7.3), owner-managed campaign drafts (C1 and C1-R1), direct publication by verified businesses (C2), creator discovery (C3) and creator applications with read-only applicant management (C4 and C4-R1) followed by structured negotiation and collaboration confirmation (C5).

**Onboarding baseline · 14 December 2026** — `develop` at `a653f56` (`merge: add business verification foundation and APIs`). The locally recorded `origin/develop` matched HEAD during onboarding. No fresh remote check was performed.

**Historical decision · 17 December 2026** — The owner [accepted document management through B6](docs/architecture/business-verification-mvp-closure.md) for MVP development. B6.1 live REST-to-Cloudinary verification remains deferred and incomplete.

**Integrated into `develop`** — Business Verification through B7.3 includes the accepted owner-read consistency fix. C1 and C1-R1 were accepted and merged through PR #9. The independent C1-R1 review returned **PASS**. C2 was accepted and merged through PR #10 after a **PASS WITH CONCERNS** review. The owner deferred [all eight C2 findings](docs/development-status.md#c2-independent-review-findings). See [recorded integration references](docs/development-status.md#campaigns-and-roadmap). The owner confirmed C3 integration into `develop` through PR #11, feature `241e5ab0cfd77e8fa379edb441290d2e1365eca6`, merge `9537e8fd09b6d5649e0571d400f6e93fe63cffb3`. The owner accepted the C3 **PASS WITH CONCERNS** review and [eight dispositions](docs/development-status.md#c3-independent-review-findings). No fresh Git verification was performed.

**Current checkpoint · 2 January 2027** — The owner confirmed C4 and C4-R1 merged into `develop` through PR #12 (feature `19aa1fc`, merge `4b6f52f`). The owner formally accepted C5, C5-R1 and C5-R2 following independent **PASS WITH CONCERNS**. All mandatory fixes are closed. Only documentation alignment was authorized at this checkpoint. The six aligned documents await owner approval. Separate owner-controlled Git verification and integration remain pending. C6 is unstarted and unauthorized. Frontend integration, packaged startup, staging and release readiness remain unverified.

## Where to start

- The owner controls scope and all Git operations. Preserve and exclude local `Agents.md`, `B7.1-review.patch`, `B7.2-source-review.txt`, `docs/architecture/business-verification-b7-3-independent-review.md` and unrelated root `src/` from integration. Leave root `src/` untouched. [Agents.md](Agents.md) is a local working agreement and may be absent in another checkout. Never inspect secrets or `.env`.
- [README.md](README.md) describes the product vision. [CONTRIBUTING.md](CONTRIBUTING.md) describes the contribution workflow. The README includes future functionality and a planned frontend.
- `backend/` contains the Maven wrapper, [build definition](backend/pom.xml), production code under `src/main/java`, configuration and migrations under `src/main/resources`, and tests under `src/test/java`.
- `docs/` contains engineering references. Check implementation claims against source, migrations and tests. Some [database design notes](docs/database/database-design.md), the [ERD](docs/database/erd.md) and [social lifecycle notes](docs/database/state-transitions.md) predate V10 or V11.

## Architecture and implemented modules

The backend is a modular monolith built with Java 25, Spring Boot 4.1.2, Spring MVC, Spring Security, Spring Data JPA/Hibernate, Flyway and PostgreSQL 17. [CreatorCommerceApiApplication](backend/src/main/java/com/creatorcommerce/platform/CreatorCommerceApiApplication.java) starts the application. Packages under `com.creatorcommerce.platform` group code by domain.

| Package | Implemented responsibilities |
| --- | --- |
| `identity` | Creator and business registration, login, current user, JWT authentication and role checks |
| `creator` | Owner profile management, public username lookup and category associations |
| `business` | Business owner profile retrieval and updates |
| `category` | Active category listing |
| `social` | YouTube OAuth, channel identity, encrypted credentials, refresh, listing and local disconnect |
| `businessverification` | Owner authorization, requirements, drafts, private PDFs and recovery, submission snapshots, administrator review and decisions, owner status and history |
| `campaign` | Complete-form draft creation, owner-scoped listing and detail retrieval across statuses, version-checked draft replacement and audited direct publication for owners. Creator discovery, audited applications and private creator and owner history. Structured offers, participant assent, aggregate commitment checks and audited collaboration confirmation. See the [campaign API](docs/api/campaigns.md). |
| `common` | API response envelope, exception handling and application health |

Controllers validate requests and delegate business rules to services. Services define transaction boundaries, use repositories for persistence and map results to DTOs. Keep controllers thin, use Bean Validation and route domain errors through the shared exception handler.

### Identity and access

[SecurityConfig](backend/src/main/java/com/creatorcommerce/platform/identity/security/SecurityConfig.java) configures stateless bearer authentication, BCrypt password hashing and method security. The JWT filter uses the user UUID as principal and maps the role claim to a Spring authority. Roles are `CREATOR`, `BUSINESS_OWNER` and `ADMIN`.

Derive ownership from the principal. For sensitive actions, reload the persisted user and check current role and active status. [BusinessVerificationActorResolver](backend/src/main/java/com/creatorcommerce/platform/businessverification/service/BusinessVerificationActorResolver.java) demonstrates this pattern. Keep credentials, private documents, storage paths and internal errors out of public responses.

### Persistence and concurrency

The repository contains Flyway migrations V1–V18. V13 provisions the initial checklist, V14 tracks document history and upload operations, V15 seals submission evidence and V16 links decisions to submissions. [V17](docs/database/database-design.md#71-campaigns) links campaigns to the shared category master, backfills only unambiguous matches and preserves historical labels. It adds a nonnegative optimistic version starting at zero, prevents owner reassignment and indexes owner listings.

C2 reuses V3 campaign status and publication time, V17 ownership, category and version protections, and the [V7 audit table](docs/database/database-design.md#112-audit_events). C3 reads these existing relationships without a new table, column, index, extension or migration. [V18](docs/database/database-design.md#72-applications) allows paired null compensation on the existing application table. C4 writes both fields null and preserves historical proposals. There is no V19.

Migration files describe the intended schema. Verify the applied versions separately for each environment. Preserve applied migrations and add new ones for changes. Hibernate validates mappings with `ddl-auto=validate` and Open Session in View is disabled. Load relationships within transactions, lock competing writes explicitly and protect invariants with database constraints.

### Campaign drafts and publication

Active persisted business owners can create multiple complete drafts without completed Business Verification. Creation sets `DRAFT` and only drafts are editable. Each write requires one active category, an INR budget of 1–1,000,000,000 paise (maximum INR 10,000,000), 1–100 creators and valid ISO dates. The end date may equal or follow the start date. Past dates are allowed for drafts. Create, update and publish requests enforce a 65,536-byte body limit before strict JSON parsing and return HTTP 413 for overflow.

Detail and listing use read-only `REPEATABLE_READ` transactions. Each GET uses one snapshot for authorization, profile and campaign data, including listing totals. An in-flight GET can finish on its original snapshot after revocation. Draft writes refresh the account, profile and selected category under shared locks. PUT first locks the owned campaign, then rechecks eligibility, ownership, draft status and the expected version before validating the category. Stale edits return HTTP 409. Unchanged valid updates preserve the version and update timestamp.

**Direct publication (C2).** Administrators must approve Business Verification. The owner then publishes an eligible draft directly, without a campaign review step. Any committed `APPROVED` application of type `BUSINESS` for the same profile qualifies, including historical approvals. See the [publication contract](docs/api/campaigns.md#publish-a-campaign) for eligibility, validation and retries.

1. After JWT and role checks, `BusinessCampaignController` bounds the body and parses the version-only `PublishCampaignRequest`.
2. In an ordinary read-write transaction (PostgreSQL `READ COMMITTED` in the isolated test run), `CampaignPublicationService` resolves the persisted owner and profile, write-locks and refreshes the owned campaign, then refreshes the account and profile under compatible shared locks. It rechecks eligibility and ownership before querying approval without locking verification rows.
3. The service checks draft status, null publication time, expected version and increment capacity. The shared `CampaignCategoryGuard` locks and refreshes the category and requires it to be active. The service revalidates saved fields without normalizing historical text.
4. After locking, `CampaignPublicationTime` samples one UTC instant at microsecond precision. The start must be today or later in `Asia/Kolkata`. `Campaign.publish` changes `DRAFT` to `PUBLISHED` immediately, even for future work dates.
5. Hibernate flushes the single version increment. `CampaignPublicationAudit` records the transition in the same transaction. The service maps the response before commit. Audit failure rolls back publication. Published campaigns remain readable and cannot be edited.

### Creator campaign discovery

Within `campaign`, `CreatorCampaignController` authorizes and parses the [two creator GETs](docs/api/campaigns.md#creator-campaign-discovery) under singular `/api/creator/`. Public profile lookup uses plural `/api/creators/`. The owner controller and write services remain separate.

1. `CampaignDiscoveryService` opens one read-only PostgreSQL `REPEATABLE_READ` transaction. `CampaignCreatorResolver` requires an authenticated JWT, `CREATOR` authority and a valid principal UUID. Existing JPA repositories check the persisted account still exists, is active, has role `CREATOR` and has a creator profile. No creator approval, social connection, categories, optional fields or metrics are required.
2. The service captures one India date via `CampaignPublicationTime.businessDate()`. `CampaignDiscoveryRepository` uses parameterized `JdbcTemplate` projections and maps creator DTOs within the same snapshot. Listing and count share filters. Detail adds a campaign UUID to the same [visibility rules](docs/database/database-design.md#creator-discovery-reads). A later request can see changes committed during an earlier read.
3. Only canonical, eligible `PUBLISHED` campaigns with a publication time, a shared category and a nonblank business name qualify. Each request checks the active owning `BUSINESS_OWNER` and any approved `BUSINESS` application matching both profile and owner. A later rejection does not cancel an earlier approval. Deactivation or demotion hides campaigns on subsequent snapshots. Reactivation can restore visibility.
4. Future starts are visible immediately. Inactive categories remain eligible. The end date is inclusive in `Asia/Kolkata`. Expiry changes visibility without changing campaign, verification or audit records. Creators see the full budget in paise and configured capacity. Successful reads are private and use `no-store`.

### Campaign applications and applicant management

- `CreatorCampaignApplicationController` and `BusinessCampaignApplicationController` enforce their respective roles. [Five application routes](docs/api/campaigns.md#campaign-applications) use `CampaignApplicationPageRequest` for IDs and paging and immutable `CampaignApplicationResponses` projections. The repositories use parameterized `JdbcTemplate` without a new JPA application entity.
- After method authorization, `CampaignRequestBodyReader` bounds the POST at 65,536 bytes (413 on overflow). C4-R1 changes only `CreateCampaignApplicationRequest` in production. It strictly decodes all bytes with UTF-8 REPORT, rejects literal NUL before shared JSON parsing and preserves valid UTF-8 BOM input. Invalid encoding returns 400 before service invocation. Only an optional plain-text message of up to 1,000 normalized code points is accepted in the required object.
- `CampaignApplicationSubmissionService` resolves the active creator and profile in read-write `READ_COMMITTED`. `CampaignApplicationRepository` takes shared campaign and ordered participant locks and rechecks eligibility. One UTC microsecond instant supplies the India date and all submission timestamps. Conditional insertion reuses C3’s complete `CampaignVisibility` predicate. Prior discovery grants no access. Hidden campaigns return 404 before duplicate handling (409). One application per profile and campaign across statuses, initially `PENDING`. No compensation, applicant cap or slot reservation. `CampaignApplicationAudit` must record exactly one submission event in the same transaction.
- `CampaignApplicationQueryService` and `CampaignApplicationQueryRepository` use a read-only `REPEATABLE_READ` snapshot per GET for persisted actor, profile, ownership, data and totals. Creators see their applications even after loss of publisher eligibility. Active business owners see only their campaigns’ applicants without renewed verification. Expiry or changed campaign status does not erase history. Presentation uses limited current fields that may become null.

### Structured negotiation and confirmation

The [13 negotiation routes](docs/api/campaigns.md#structured-negotiation) use the existing campaign package, parameterized JDBC and V4, V7 and V18. Only an owner can initiate against an existing `PENDING` applicant on their campaign. One collaboration per application, with no reopening. Each version records positive integer INR paise within budget, 1–10 deliverables, a required revision limit of 0–2 for each and an optional note. Method authorization precedes bounded body reading (65,536 bytes, 413 on overflow). Preserve strict UTF-8, literal NUL rejection and strict nested JSON validation.

- Submission records the author's assent. Only the recipient may counter or accept a live offer. Require the exact current UUID. Counteroffers append immutable versions. At seven calendar days in `Asia/Kolkata` acceptance closes and either eligible participant can replace an expired offer. Initiation, new offers and confirmation require both active participants and fresh C3 eligibility.
- On exact-version agreement, atomically set `CONFIRMED` and `ACCEPTED`. Before confirmation either authorized participant may decline even after campaign or counterparty eligibility loss. This ends the negotiation as `CANCELLED` with the application still `PENDING`. Historical GETs use participant ownership and a read-only `REPEATABLE_READ` snapshot per request.
- Writes use `READ_COMMITTED`. Resolve scoped binding, lock the campaign exclusively, then ordered users, creator and business profiles, application, existing collaboration and current offer. Recheck actor and binding before sampling UTC decision time at microsecond precision. A separate post-lock query counts `CONFIRMED`, `IN_PROGRESS` and `COMPLETED` once each against budget and capacity. No open-offer reservation. Each write requires one V7 event in the transaction (`NEGOTIATION_INITIATED`, `NEGOTIATION_OFFER_CREATED`, `COLLABORATION_CONFIRMED` or `NEGOTIATION_DECLINED`). Failure rolls back the write.
- [Historical integrity](docs/database/database-design.md#84-confirmation-and-campaign-budget-transaction) checks exact proposer timing, ancestry, participants, application and terminal evidence. Check both current campaign and retained C4 submission associations without multiplying commitments. Reject contradictions while allowing absent legacy submission evidence. Open negotiations and supported declines require null confirmation and completion times. Contradictory completion blocks mutations (409) and yields `HISTORICAL` offer presentation without rewriting status. Valid completed agreements count with or without a completion timestamp.

## Business Verification MVP

**Owner and draft.** The backend resolves the authenticated principal, checks the active persisted business-owner account and scopes access to its business profile. Draft creation locks the profile, checks eligibility and pins a nonempty active checklist. [V11](backend/src/main/resources/db/migration/V11__add_business_verification_foundation.sql) introduced business ownership, drafts and versioned checklists.

**Milestone 4 policy.** [V13](backend/src/main/resources/db/migration/V13__provision_fixed_business_verification_requirements.sql) lists Business Certificate and GST Certificate as mandatory for every business under platform policy. Udyam Certificate is optional. All three appear without legal or registration questions. The platform makes no claim about legal GST obligations or certificate authenticity.

**Lifecycle.** [V12](backend/src/main/resources/db/migration/V12__align_business_verification_open_application_lifecycle.sql) permits one open application per business profile. Historical `NEEDS_CHANGES` records remain open alongside the supported open states `DRAFT` and `PENDING`. After rejection, an eligible owner can create a new draft linked to the rejected application. Any previous approval blocks ordinary reapplication.

On the current-status API, `canCreateDraft` reports business eligibility. `checklistAvailable` independently reports an active checklist with at least one item. Eligible owners can receive HTTP 503 on creation if no usable active checklist is available.

**Documents · B1–B6.** With storage enabled, the [owner APIs](docs/architecture/private-business-pdfs.md#owner-document-api) validate unencrypted PDFs up to 5 MiB and allow upload and replacement only on drafts. Owners can view history, poll operations and download active, undeleted originals through the backend. Recovery checks uncertain uploads without automatically resending them. Unresolved operations can block submission.

**Submission and review · B7.1–B7.3**

1. Submission checks required evidence and unfinished uploads. The server seals the first submission and its exact active evidence membership, including any optional certificate, then moves the application to `PENDING`.
2. Active administrators can list pending submissions, inspect application details and download private submitted evidence. The backend rechecks access after retrieval and audits evidence access.
3. An active administrator can approve or reject the exact finalized submission. The immutable decision, application transition and audit event commit together. Owner-visible remarks are optional for approval and mandatory for rejection.

**Owner reads.** Current status and history include decision summaries with submission attribution where known. Each request uses a read-only PostgreSQL `REPEATABLE_READ` transaction so a concurrent decision cannot mix earlier flags or application state with later decision data. A fresh request sees a decision committed before its snapshot.

**Scope.** B7.4 requests for changes, same-application correction and resubmission, Checklist V2 and conditional GST or Udyam declarations remain deferred.

## Other product decisions and limits

- **Implemented integration.** YouTube is the only enabled MVP social provider. Preserve its OAuth flow and tests. [Social accounts](docs/api/social-accounts.md) explains listing and local disconnect. Instagram integration is deferred.
- **Unimplemented marketplace workflows.** Application editing, withdrawal, independent acceptance or rejection, shortlisting, automated ranking, chat, invitations, notifications, collaboration execution, deliverable submission and revision processing, payments, escrow and settlement remain future work. Campaign reporting, moderation, pause, closure, deletion and republication are outside the accepted scope.
- **Campaign limitations.** Draft creation idempotency is deferred, so retries can create separate drafts. Platform-wide request limits, rate limiting and slow-client protection remain separate deployment work. [Owner-approved deferrals](docs/development-status.md#owner-approved-deferrals) cover V17 lock contention and deployment rehearsal (C1-03), Unicode title-overflow test precision (R1-01), a missing stream `IOException` regression (R1-02) and SQL observation tied to generated formatting (R1-03).
- **Approved marketplace rules.** Offers and counteroffers must create immutable versions. Confirmation requires both parties to accept the same final version. Campaign budgets must have a hard cap.
- **Deferred work.** Platform fees remain inactive for the MVP. Future accounting must support configurable, versioned fee policies, gross amounts, fees, creator net amounts, refunds and adjustments. OCR, AI verification and automated registry checks are outside the initial MVP.

## Testing conventions

**Accepted C5-R2 baseline** — [Historical verification](docs/development-status.md#accepted-c5-verification) recorded 88 reports, 796 cases, 785 passed, zero failures or errors and 11 existing Instagram skips. All 322 campaign cases passed, including 245 PostgreSQL, 72 concurrency and 13 embedded HTTP cases. The [C5 findings](docs/development-status.md#c5-findings) retain optional test precision work and evidence limitations. C2-01 datasource lifecycle maintenance still needs separate authorization before release-readiness verification.

**Historical accepted C4-R1 baseline** — [Independent reconciliation](docs/development-status.md#accepted-c4-r1-verification-baseline) covered 81 reports and 694 cases, 683 passed, zero failures or errors and 11 unchanged Instagram skips. All 220 campaign cases passed, including 163 PostgreSQL cases, 52 concurrency and 11 embedded HTTP cases. Preserve separate owner-local manifests, testcase identities and execution evidence. Archive comparisons do not establish startup or full build provenance. [C4 findings](docs/development-status.md#c4-independent-review-findings) retain coverage and performance limitations. Additional application indexes await representative measurements.

**Historical accepted C3 baseline** — The [independently reconciled verification](docs/development-status.md#accepted-c3-verification-baseline) covers 75 suites and 641 tests, with 630 passes, zero failures or errors and 11 existing Instagram skips. All 167 campaign cases passed, including 132 PostgreSQL 17 cases, 39 concurrency cases and 7 embedded HTTP cases. Repackaging and archive checks succeeded. The original C2 testcase inventory and pre-C3 filesystem fingerprints were lost. Final inventories cannot establish complete historical preservation. See C3-01 and C3-02.

**Historical accepted C2 baseline** — [Isolated clean verification](docs/development-status.md#accepted-c2-verification-baseline) recorded 589 tests across 70 suites, 578 passed, zero failures or errors and 11 existing Instagram skips. All 115 campaign cases passed, including 87 PostgreSQL 17 cases covering 29 concurrency and 6 embedded HTTP cases. Independent artifact inspection succeeded. Investigate the deferred Business Verification pool lifecycle issue before release-readiness verification.

**Historical accepted C1-R1 baseline** — [Isolated clean Maven verification](docs/development-status.md#accepted-c1-r1-verification-baseline) succeeded with 535 backend tests, 524 passed, zero failures or errors and 11 existing Instagram skips. All 61 campaign tests passed, including 38 PostgreSQL 17-backed cases covering 14 concurrency and 4 embedded HTTP cases. Spring Boot packaging and independent archive inspection succeeded. Packaged startup remains unverified pending a separately approved smoke test.

Use JUnit and Mockito for business rules, controller tests and MockMvc for HTTP behavior, and PostgreSQL 17 Testcontainers for migrations, constraints, transactions and concurrency. Include failure paths and ownership checks. Review [test isolation and evidence](docs/development-status.md) before running the full suite against a disposable test database.

From `backend/` on Windows, the full backend test command is `.\mvnw.cmd clean test`. Record actual commands, build outcome, totals, failures, errors, skips and integration coverage. Identify any Docker-dependent tests that did not run.
