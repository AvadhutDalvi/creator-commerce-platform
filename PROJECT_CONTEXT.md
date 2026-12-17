# Creator Commerce Platform (InfluenceBridge)

InfluenceBridge connects businesses with content creators. The intended marketplace lets businesses publish campaigns, creators discover and apply for work, and both parties negotiate terms, manage deliverables and settle payments. The backend implements accounts, profiles, YouTube connections and business verification through document management.

**Onboarding baseline · 14 December 2026** — `develop` at `a653f56` (`merge: add business verification foundation and APIs`). The locally recorded `origin/develop` matched HEAD during onboarding. No fresh remote check was performed.

**MVP decision · 17 December 2026** — The owner [accepted the Business Verification document management backend through B6](docs/architecture/business-verification-mvp-closure.md). **B6.1 is deferred and incomplete.** Live REST-to-Cloudinary verification and production hardening remain outstanding. Frontend integration is pending. Application submission and administrator review are unimplemented. B7 has not started.

See [development status](docs/development-status.md) for the accepted scope, historical test evidence and remaining work. MVP acceptance does not establish production readiness.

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
| `businessverification` | Owner resolution, fixed requirements, drafts, status, history, private PDF management and upload recovery |
| `common` | API response envelope, exception handling and application health |

Controllers validate requests and delegate business rules to services. Services define transaction boundaries, use repositories for persistence and map results to DTOs. Keep controllers thin, use Bean Validation and route domain errors through the shared exception handler.

### Identity and access

[SecurityConfig](backend/src/main/java/com/creatorcommerce/platform/identity/security/SecurityConfig.java) configures stateless bearer authentication, BCrypt password hashing and method security. The JWT filter uses the user UUID as principal and maps the role claim to a Spring authority. Roles are `CREATOR`, `BUSINESS_OWNER` and `ADMIN`.

Derive ownership from the principal. For sensitive actions, reload the persisted user and check current role and active status. [BusinessVerificationActorResolver](backend/src/main/java/com/creatorcommerce/platform/businessverification/service/BusinessVerificationActorResolver.java) demonstrates this pattern. Keep credentials, private documents, storage paths and internal errors out of public responses.

### Persistence and concurrency

Flyway migrations V1–V12 define the schema. V13 provisions the initial checklist. V14 adds managed document history and operation tracking. Add new migrations for changes and preserve applied migrations. Hibernate validates mappings with `ddl-auto=validate` and Open Session in View is disabled. Load required relationships within transactions. Use read-only transactions for queries, explicit locking where concurrent writes compete and database constraints for final enforcement.

## Business Verification MVP

1. **Schema.** [V11](backend/src/main/resources/db/migration/V11__add_business_verification_foundation.sql) extends V2 with business profile ownership, drafts, versioned checklists and constraints on active applications and predecessor links.
2. **Domain and services.** Five entity/repository pairs cover applications, checklist versions, items, documents and decisions. Draft creation locks the owner's profile, checks eligibility and pins the active checklist version.
3. **Owner APIs.** Business owners can create a draft, read current status and view history with document counts and decision summaries.

**Milestone 4 policy.** [V13](backend/src/main/resources/db/migration/V13__provision_fixed_business_verification_requirements.sql) lists Business Certificate and GST Certificate as mandatory for every business under platform policy. Udyam Certificate is optional. All three appear without legal or registration questions. The platform makes no claim about legal GST obligations or certificate authenticity.

**Milestone 3.1.** V11 counted only `DRAFT` and `PENDING` as open. [V12](backend/src/main/resources/db/migration/V12__align_business_verification_open_application_lifecycle.sql) includes `NEEDS_CHANGES` in the one-open-application rule. A request for changes keeps the application UUID and blocks a second draft. Correction and resubmission on that same application remain future work. Only a rejected application can be the predecessor of a new draft. Any previous approval still blocks reapplication.

On the current-status API, `canCreateDraft` reports business eligibility. `checklistAvailable` independently reports an active checklist with at least one item. Eligible owners can receive HTTP 503 on creation if no usable active checklist is available.

**Milestone 5 · B1–B6.** With storage enabled, the [owner APIs](docs/architecture/private-business-pdfs.md#owner-document-api) support draft-only PDF uploads and replacements, document history, operation status and private downloads of active, undeleted documents. The backend enforces a 5 MiB file limit, preserves [replacement history](docs/database/database-design.md#v14-managed-documents) and reconciles uncertain uploads without automatically resending them.

## Other product decisions and limits

- **Implemented integration.** YouTube is the only enabled MVP social provider. Preserve its OAuth flow and tests. [Social accounts](docs/api/social-accounts.md) explains listing and local disconnect. Instagram integration is deferred.
- **Unimplemented workflows.** Campaigns, applications, negotiations, collaboration management, deliverables, reviews and payments have schema foundations. Their business workflows and the frontend remain unimplemented.
- **Approved marketplace rules.** Offers and counteroffers must create immutable versions. Confirmation requires both parties to accept the same final version. Campaign budgets must have a hard cap.
- **Deferred work.** Platform fees remain inactive for the MVP. Future accounting must support configurable, versioned fee policies, gross amounts, fees, creator net amounts, refunds and adjustments. OCR, AI verification and automated registry checks are outside the initial MVP.

## Testing conventions

Use JUnit and Mockito for business rules, controller tests and MockMvc for HTTP behavior, and PostgreSQL 17 Testcontainers for migrations, constraints, transactions and concurrency. Include failure paths and ownership checks. Review [test isolation and evidence](docs/development-status.md) before running the full suite against a disposable test database.

From `backend/` on Windows, the full backend test command is `.\mvnw.cmd clean test`. Record actual commands, build outcome, totals, failures, errors, skips and integration coverage. Identify any Docker-dependent tests that did not run.
