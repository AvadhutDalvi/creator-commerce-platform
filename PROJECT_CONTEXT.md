# Creator Commerce Platform (InfluenceBridge)

InfluenceBridge connects businesses with content creators. The intended marketplace lets businesses publish campaigns, creators discover and apply for work, and both parties negotiate terms, manage deliverables and settle payments. The backend implements accounts, profiles, YouTube connections and business verification through manual administrator approval or rejection (B7.3).

**Onboarding baseline · 14 December 2026** — `develop` at `a653f56` (`merge: add business verification foundation and APIs`). The locally recorded `origin/develop` matched HEAD during onboarding. No fresh remote check was performed.

**Historical decision · 17 December 2026** — The owner [accepted document management through B6](docs/architecture/business-verification-mvp-closure.md) for MVP development. B6.1 live REST-to-Cloudinary verification remains deferred and incomplete.

**Current readiness** — The backend through B7.3 includes the accepted owner-read consistency fix. Frontend integration can begin with controlled fixtures and remains incomplete. Live-provider staging and production release are not approved. See [development status](docs/development-status.md) for review findings, test evidence and deployment prerequisites.

## Where to start

- Read [Agents.md](Agents.md) for working agreements, product decisions and Git restrictions. The owner controls scope and Git operations. Preserve the unrelated untracked root `src/` directory.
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
| `common` | API response envelope, exception handling and application health |

Controllers validate requests and delegate business rules to services. Services define transaction boundaries, use repositories for persistence and map results to DTOs. Keep controllers thin, use Bean Validation and route domain errors through the shared exception handler.

### Identity and access

[SecurityConfig](backend/src/main/java/com/creatorcommerce/platform/identity/security/SecurityConfig.java) configures stateless bearer authentication, BCrypt password hashing and method security. The JWT filter uses the user UUID as principal and maps the role claim to a Spring authority. Roles are `CREATOR`, `BUSINESS_OWNER` and `ADMIN`.

Derive ownership from the principal. For sensitive actions, reload the persisted user and check current role and active status. [BusinessVerificationActorResolver](backend/src/main/java/com/creatorcommerce/platform/businessverification/service/BusinessVerificationActorResolver.java) demonstrates this pattern. Keep credentials, private documents, storage paths and internal errors out of public responses.

### Persistence and concurrency

Flyway V13 provisions the initial checklist, V14 tracks document history and upload operations, V15 seals submission evidence and V16 links decisions to submissions. Migration files describe the intended schema. Verify the applied versions separately for each environment. Preserve applied migrations and add new ones for changes. Hibernate validates mappings with `ddl-auto=validate` and Open Session in View is disabled. Load relationships within transactions, lock competing writes explicitly and protect invariants with database constraints.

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
- **Unimplemented marketplace workflows.** Campaigns, campaign applications, negotiations, collaboration management, deliverable reviews and payments have schema foundations. Their business workflows remain unimplemented.
- **Approved marketplace rules.** Offers and counteroffers must create immutable versions. Confirmation requires both parties to accept the same final version. Campaign budgets must have a hard cap.
- **Deferred work.** Platform fees remain inactive for the MVP. Future accounting must support configurable, versioned fee policies, gross amounts, fees, creator net amounts, refunds and adjustments. OCR, AI verification and automated registry checks are outside the initial MVP.

## Testing conventions

Use JUnit and Mockito for business rules, controller tests and MockMvc for HTTP behavior, and PostgreSQL 17 Testcontainers for migrations, constraints, transactions and concurrency. Include failure paths and ownership checks. Review [test isolation and evidence](docs/development-status.md) before running the full suite against a disposable test database.

From `backend/` on Windows, the full backend test command is `.\mvnw.cmd clean test`. Record actual commands, build outcome, totals, failures, errors, skips and integration coverage. Identify any Docker-dependent tests that did not run.
