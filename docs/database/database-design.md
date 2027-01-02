# Creator Commerce Platform — Database Design

> **Document status:** Consolidated MVP database-design draft for review  
> **Database:** PostgreSQL  
> **Persistence:** Spring Data JPA / Hibernate and Spring `JdbcTemplate`\
> **Schema management:** Flyway  
> **Primary key strategy:** UUID  
> **Original design draft** — 1 November 2026. Campaign sections reflect accepted C1 through C5-R2 on V1–V18. The workflow ends at confirmed terms. Execution, reviews, payments and notification processing remain design proposals.

---

## 1. Purpose

This document is the master reference for the Creator Commerce Platform database. It consolidates the agreed MVP modules, entities, relationships, constraints, and important business rules.

The design covers both implemented and future marketplace workflows.

1. Account registration and profile creation.
2. Creator and business verification.
3. Campaign drafts, direct publication by verified owners and authenticated creator discovery.
4. Creator applications.
5. Collaboration creation and offer negotiation.
6. Mutual offer acceptance and campaign-budget commitment.
7. Future payment collection through Razorpay Checkout test mode.
8. Deliverable submission, review, and revision.
9. Basic dispute recording.
10. Reviews and platform notifications.
11. Audit history and reliable background processing.

This is a design specification. It is not a Flyway migration or a JPA implementation.

## 2. MVP design principles

- Use UUID primary keys for application entities.
- Use foreign keys and database constraints to protect referential integrity.
- Use `TIMESTAMPTZ` for event timestamps and `DATE` for date-only business fields.
- Store money as integer minor units. For INR, `10000` represents ₹100.00.
- Store a three-letter currency code with every monetary amount.
- Store uploaded files in private object storage; store only file metadata and storage keys in PostgreSQL.
- Use JSONB only for data that is intentionally flexible or represents a snapshot/event payload.
- Use Flyway as the source of truth for schema changes.
- Configure Hibernate with `ddl-auto=validate`; Hibernate must not create or modify the production schema.
- Enforce important state changes and multi-row business operations in transactional service methods.
- Do not store passwords, payment credentials, API secrets, or sensitive document contents in logs or JSON metadata.
- Keep the MVP modular and extensible. Do not introduce infrastructure or speculative tables without an MVP requirement.

## 3. Technology decisions

| Concern | MVP decision |
|---|---|
| Relational database | PostgreSQL |
| Backend persistence | Spring Data JPA / Hibernate |
| Schema migrations | Flyway |
| Primary keys | UUID |
| Flexible structured fields | JSONB where justified |
| Money representation | BIGINT minor units + currency |
| Timestamps | TIMESTAMPTZ |
| File storage | Private object storage; database stores references |
| Background processing | PostgreSQL-backed worker using the outbox table |
| Message broker | RabbitMQ deferred |
| Payment integration | Planned Razorpay Checkout test mode |
| Creator payout | Manual/outside the platform; no automated payout in MVP |

## 4. MVP module and table inventory

The original core inventory is extended below for verification through V14. See the [ERD](erd.md) for the full 32-table inventory, including categories and social integrations.

| Module | Tables | Count |
|---|---|---:|
| 1. Identity and Profiles | `users`, `creator_profiles`, `business_profiles`, `creator_platform_profiles`, `creator_portfolio_items` | 5 |
| 2. Verification | `verification_applications`, `verification_documents`, `verification_decisions`, `verification_checklist_versions`, `verification_checklist_items`, `verification_document_upload_operations` | 6 |
| 3. Campaigns and Applications | `campaigns`, `applications` | 2 |
| 4. Collaborations and Negotiations | `collaborations`, `offer_versions`, `offer_acceptances` | 3 |
| 5. Deliverables, Revisions, Disputes, and Reviews | `deliverables`, `deliverable_submissions`, `deliverable_files`, `revision_requests`, `disputes`, `reviews` | 6 |
| 6. Payments | `payment_obligations`, `payment_attempts`, `provider_webhook_events` | 3 |
| 7. Platform Operations | `notifications`, `audit_events`, `outbox_events` | 3 |
| **Core subtotal including verification additions** | | **28** |

### Deliberately deferred tables and capabilities

The following are not part of the MVP schema unless a concrete implementation need is identified:

- `campaign_criteria` as a separate table; initial campaign requirements can be represented in the campaign fields selected for the MVP.
- `collaboration_messages` and full chat infrastructure.
- Refund records and automated refund processing.
- Fee policies, platform commission, and transaction breakdowns.
- Creator wallets, escrow, split settlement, and automated payouts.
- Multi-seat business organizations and team memberships.
- Advanced dispute evidence, investigation, adjudication, and escalation tables.
- AI matching and social-media analytics integration tables.
- RabbitMQ-specific infrastructure.

## 5. Module 1 — Identity and Profiles

### 5.1 `users`

Stores shared account and authentication information.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `full_name` | VARCHAR(150) | NOT NULL |
| `email` | VARCHAR(320) | NOT NULL; unique case-insensitively |
| `password_hash` | VARCHAR(255) | NOT NULL; password hash only |
| `role` | VARCHAR(30) | NOT NULL; `CREATOR`, `BUSINESS_OWNER`, `ADMIN` |
| `is_active` | BOOLEAN | NOT NULL; default TRUE |
| `email_verified` | BOOLEAN | NOT NULL; default FALSE |
| `created_at` | TIMESTAMPTZ | NOT NULL |
| `updated_at` | TIMESTAMPTZ | NOT NULL |

**Constraints and indexes**

- Unique index on `LOWER(email)` so differently cased versions of the same email cannot register separately.
- CHECK constraint limiting `role` to the three MVP roles.
- Index on `role` if role-based administration queries require it.
- Passwords must be hashed with an appropriate password-hashing algorithm. Never store a plaintext password.

### 5.2 `creator_profiles`

Stores creator-specific profile information.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `user_id` | UUID | NOT NULL; UNIQUE FK to `users.id` |
| `username` | VARCHAR(60) | NOT NULL; unique public username |
| `bio` | TEXT | Nullable |
| `profile_image_url` | TEXT | Nullable; public or controlled media reference |
| `location` | VARCHAR(255) | Nullable |
| `primary_category` | VARCHAR(100) | Nullable |
| `created_at` | TIMESTAMPTZ | NOT NULL |
| `updated_at` | TIMESTAMPTZ | NOT NULL |

**Constraints and indexes**

- `user_id` is unique: one creator profile per user.
- `username` is unique; normalize case consistently.
- The owning user must have role `CREATOR`. Enforce this in the account/profile creation transaction; a database trigger or equivalent structural enforcement can be considered if required.

### 5.3 `business_profiles`

Stores business-specific information.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `user_id` | UUID | NOT NULL; UNIQUE FK to `users.id` |
| `business_name` | VARCHAR(200) | NOT NULL |
| `description` | TEXT | Nullable |
| `website_url` | TEXT | Nullable |
| `logo_url` | TEXT | Nullable |
| `industry` | VARCHAR(100) | Nullable |
| `location` | VARCHAR(255) | Nullable |
| `created_at` | TIMESTAMPTZ | NOT NULL |
| `updated_at` | TIMESTAMPTZ | NOT NULL |

**Constraints and indexes**

- `user_id` is unique: one business profile per user in the MVP.
- The owning user must have role `BUSINESS_OWNER`. Enforce this in the account/profile creation transaction.
- Multi-seat organizations and multiple business profiles per account are deferred.

### 5.4 `creator_platform_profiles`

Stores a creator's external social-media accounts. A creator may add multiple accounts on the same platform.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `creator_profile_id` | UUID | NOT NULL; FK to `creator_profiles.id` |
| `platform` | VARCHAR(40) | NOT NULL; e.g. `INSTAGRAM`, `YOUTUBE` |
| `platform_username` | VARCHAR(150) | NOT NULL |
| `profile_url` | TEXT | NOT NULL |
| `follower_count` | BIGINT | Nullable; must be non-negative |
| `is_verified` | BOOLEAN | NOT NULL; default FALSE; external platform verification indicator |
| `created_at` | TIMESTAMPTZ | NOT NULL |
| `updated_at` | TIMESTAMPTZ | NOT NULL |

**Constraints and indexes**

- Unique `(creator_profile_id, platform, platform_username)`; normalize platform usernames consistently.
- CHECK `follower_count IS NULL OR follower_count >= 0`.
- Index on `creator_profile_id`.
- Follower count is a snapshot and may be updated. Automated social-platform analytics are deferred.

### 5.5 `creator_portfolio_items`

Stores a creator's previous work and portfolio references.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `creator_profile_id` | UUID | NOT NULL; FK to `creator_profiles.id` |
| `title` | VARCHAR(200) | NOT NULL |
| `description` | TEXT | Nullable |
| `media_url` | TEXT | Nullable; media reference |
| `project_url` | TEXT | Nullable |
| `created_at` | TIMESTAMPTZ | NOT NULL |

**Indexes**

- Index on `creator_profile_id`.

## 6. Module 2 — Creator and Business Verification

### 6.1 `verification_applications`

Stores each verification application. For businesses, requested changes keep the existing application open. Reapplication after rejection creates a linked draft and preserves the rejected application, documents and decisions.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `user_id` | UUID | NOT NULL; FK to `users.id` |
| `account_type` | VARCHAR(20) | NOT NULL; `CREATOR` or `BUSINESS` |
| `business_profile_id` | UUID | Required for businesses and null for creators. The composite FK checks profile ownership with `user_id`. |
| `checklist_version_id` | UUID | Nullable FK to the pinned version. Legacy rows may have no checklist. |
| `previous_application_id` | UUID | Nullable self-reference constrained to the same user and account type. Self-links are prohibited. |
| `status` | VARCHAR(30) | Required. `DRAFT` (business only), `PENDING`, `APPROVED`, `REJECTED`, `NEEDS_CHANGES` |
| `submitted_at` | TIMESTAMPTZ | Null for drafts and required for every other status |
| `reviewed_at` | TIMESTAMPTZ | Null for drafts and nullable for other statuses |
| `created_at` | TIMESTAMPTZ | NOT NULL |
| `updated_at` | TIMESTAMPTZ | NOT NULL |

**Constraints and indexes**

- CHECK `account_type` is `CREATOR` or `BUSINESS`.
- CHECK `status` is one of the listed states.
- Partial unique index on `user_id` where `status = 'PENDING'`: at most one pending application per user.
- Index on `(user_id, created_at DESC)`.
- V11 limited each business profile to one `DRAFT` or `PENDING` row. [V12](../../backend/src/main/resources/db/migration/V12__align_business_verification_open_application_lifecycle.sql) replaces `uq_va_business_active_profile` under the same name to include `NEEDS_CHANGES`. It leaves the V2 pending index unchanged.
- V12 locks application writes during the preflight and index replacement. Conflicting profiles abort the transaction before replacement. Diagnostics count all affected profiles and list up to ten profiles with up to ten applications each. Review the full conflict set and obtain explicit decisions before manual resolution and retry. The migration never reconciles rows.
- [V13](../../backend/src/main/resources/db/migration/V13__provision_fixed_business_verification_requirements.sql) locks the checklist tables and provisions version 1 in an empty catalog. It inserts the three [fixed requirements](../development-status.md#fixed-business-verification-requirements) in order during DRAFT, then activates the version under V11 rules. The API derives classification from `is_required`. V13 adds no schema objects and changes no application pins.
- V13 accepts a pre-existing catalog only if its sole version is ACTIVE version 1 with matching title, description and exactly the same three item definitions, including labels, descriptions, order and flags. Any other configuration, including additional retired history, stops migration for manual review. Preserve history and obtain a migration decision before retrying incompatible configurations.
- Business draft creation links only to the latest rejected predecessor. The service and factory enforce predecessor status. Any prior approval prevents a new normal draft. Latest and history queries order by `created_at DESC, id DESC` for stable timestamp ties.
- Only creator and business-owner accounts may apply; `account_type` must match the user's role/profile.

### 6.2 `verification_documents`

Stores metadata and private-storage references for evidence files.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `verification_application_id` | UUID | NOT NULL; FK to `verification_applications.id` |
| `document_type` | VARCHAR(60) | NOT NULL |
| `file_name` | VARCHAR(255) | NOT NULL |
| `object_key` | TEXT | NOT NULL; private object-storage key |
| `content_type` | VARCHAR(150) | NOT NULL |
| `size_bytes` | BIGINT | NOT NULL; must be positive |
| `uploaded_at` | TIMESTAMPTZ | NOT NULL |

**Constraints and indexes**

- CHECK `size_bytes > 0`.
- Index on `verification_application_id`.
- Uploaded verification documents must be private and accessible only to authorized users and administrators.
- Do not store document bytes or sensitive document contents in this table.

#### V14 managed documents

[Milestone 5 B2](../../backend/src/main/resources/db/migration/V14__add_private_business_verification_document_storage.sql) adds persistence only. The existing V2 foreign key keeps evidence with its application. [B3](../architecture/private-business-pdfs.md) adds PDF validation and a storage adapter. B4 coordinates upload, replacement and recovery using the same schema. [B5](../architecture/private-business-pdfs.md#owner-document-api) restricts owner downloads to active documents. No bytes, provider URLs, credentials or access authorizations belong in either table.

| Field | Managed row semantics |
| --- | --- |
| `document_status` | ACTIVE or REPLACED. V2 evidence defaults to LEGACY. |
| `file_name` | Sanitized display name supplied by the B3 validator. Never a storage path. |
| `storage_provider`, `resource_type`, `delivery_type` | CLOUDINARY, image, authenticated |
| `object_key`, `provider_asset_id` | Server-generated public ID and immutable asset ID, each unique per provider |
| `content_type`, `size_bytes`, `content_sha256` | application/pdf, 1–5,242,880 bytes, 64 lowercase hexadecimal characters |
| `replaces_document_id`, `replaced_at` | Successor points to its immediate predecessor. The predecessor records the replacement time. |
| `asset_deleted_at` | Optional provider removal confirmation for replaced evidence. No retention period or physical deletion is implemented. |

V14 preserves pre-existing rows, keys, and duplicate types without inferring provider ownership. LEGACY rows remain counted for compatibility and are excluded from managed active lookups. A business draft cannot accept a new legacy row. Legacy evidence matching a requested type blocks a managed reservation or insert until explicitly resolved.

Reservations, managed inserts and replacement of current evidence lock the application and require a BUSINESS DRAFT with that code on its pinned checklist. The three allowed codes remain BUSINESS_CERTIFICATE and GST_CERTIFICATE (mandatory) and UDYAM_CERTIFICATE (optional). No completeness check runs. Retirement of a pinned version does not change the applicable items.

**Atomic replacement.** Flush the ACTIVE → REPLACED update first, then insert a new ACTIVE row and complete its operation in the same transaction. A partial unique index permits one ACTIVE row per application and type. The composite predecessor foreign key enforces the same application and type. A unique successor index prevents branching and a deferred constraint trigger rejects a commit without a successor. Rollback restores the previous ACTIVE row. Managed evidence cannot be deleted or rewritten. Current and history counts exclude REPLACED rows.

#### Upload operations

`verification_document_upload_operations` records the reservation before external I/O. Its application-scoped UUID idempotency key is unique across types and outcomes. Future callers must compare the stored request fingerprint on replay and reject conflicting reuse. One unresolved reservation per application and type is allowed, including pending cleanup. The reservation captures the current replacement target, file metadata, SHA-256 and a unique provider object key. A result document can belong to only one operation.

| From | Permitted next state | Meaning |
| --- | --- | --- |
| New | RESERVED | Capture intent and stable identifiers |
| RESERVED | UPLOADING or FAILED | Record the attempt or a definitive failure |
| UPLOADING | COMPLETED, RECONCILIATION_REQUIRED, FAILED or CLEANUP_PENDING | Publish matching evidence, resolve uncertainty, record confirmed failure or track an orphan |
| RECONCILIATION_REQUIRED | COMPLETED, FAILED or CLEANUP_PENDING | Reconcile the provider object and the database outcome |
| CLEANUP_PENDING | CLEANED_UP | Confirm orphan removal |

Pending states support same-state updates for attempts, leases and scheduling. COMPLETED, FAILED and CLEANED_UP are terminal and carry a completion timestamp. The result foreign key is required only for COMPLETED. A trigger checks the published metadata against the reservation. Failures use category and code tokens instead of raw provider messages.

**[B4 recovery](../architecture/private-business-pdfs.md#upload-and-recovery).** Commit the reservation and attempt before the provider call. Keep network I/O outside database transactions. If the outcome is uncertain, use the indexed retry time and lease expiry to find pending work, including stale UPLOADING rows. Check the reserved object key and checksum, then recheck authorization, application state and the expected predecessor before publication. Reconcile a possible committed result before cleanup. Only confirmed unreferenced assets qualify for removal. The schema permits reconciliation after a draft closes. It does not schedule or execute these steps.

### 6.3 `verification_decisions`

Stores administrator decisions. Each review decision is preserved as a separate row.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `verification_application_id` | UUID | NOT NULL; FK to `verification_applications.id` |
| `reviewed_by_user_id` | UUID | NOT NULL; FK to `users.id` |
| `decision` | VARCHAR(30) | NOT NULL; `APPROVED`, `REJECTED`, `NEEDS_CHANGES` |
| `remarks` | TEXT | Nullable |
| `created_at` | TIMESTAMPTZ | NOT NULL |

**Constraints and indexes**

- Index on `(verification_application_id, created_at)`.
- Only an `ADMIN` may create a decision; enforce through service authorization and transactional validation.
- The application status must reflect the latest valid decision.
- Previous decisions must not be overwritten.

## 7. Module 3 — Campaigns and Applications

### 7.1 `campaigns`

The [campaign API](../api/campaigns.md) supports complete drafts and owner reads (C1 and C1-R1), direct publication (C2) and read-only creator discovery (C3). C4 and C4-R1 add creator applications and read-only applicant management. C5 adds immutable proposals, mutual agreement and commitment checks.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `business_profile_id` | UUID | NOT NULL; FK to `business_profiles.id` |
| `title` | VARCHAR(200) | NOT NULL |
| `description` | TEXT | NOT NULL |
| `category` | VARCHAR(100) | NOT NULL, retained legacy label |
| `category_id` | UUID | NOT NULL, authoritative FK to `categories.id` |
| `version` | BIGINT | NOT NULL DEFAULT 0, JPA optimistic version |
| `budget_minor` | BIGINT | NOT NULL; positive total campaign budget in minor units |
| `currency` | CHAR(3) | NOT NULL; ISO currency code |
| `max_creators` | INTEGER | NOT NULL; positive |
| `start_date` | DATE | NOT NULL |
| `end_date` | DATE | NOT NULL; on or after start date |
| `status` | VARCHAR(30) | NOT NULL; campaign lifecycle |
| `created_at` | TIMESTAMPTZ | NOT NULL |
| `updated_at` | TIMESTAMPTZ | NOT NULL |
| `published_at` | TIMESTAMPTZ | Nullable; set when published |

**Persisted campaign statuses**

- `DRAFT`
- `SUBMITTED_FOR_REVIEW`
- `PUBLISHED`
- `NEEDS_CHANGES`
- `PAUSED`
- `CLOSED`

**Constraints and indexes**

- CHECK `budget_minor > 0`.
- CHECK `max_creators > 0`.
- CHECK `end_date >= start_date`.
- The index on `(status, created_at DESC)` uses creation time. C3 orders by publication time and UUID.
- Index on `business_profile_id`.

**V17 migration and historical compatibility**

[V17__add_campaign_category_and_version.sql](../../backend/src/main/resources/db/migration/V17__add_campaign_category_and_version.sql) extends the V3 table in place. V1–V16 remain unchanged.

- The backfill trims surrounding whitespace and lowercases the legacy label and each category name and slug. It accepts exactly one distinct matching category ID, including an inactive historical category. A name and slug matching the same ID count once.
- An unmatched or ambiguous label raises an exception and rolls back the migration. Review and explicitly correct the conflict before retrying. V17 creates no fallback category. After successful matching it enforces `NOT NULL` and `fk_campaigns_category` on `category_id`.
- Historical text, campaign IDs, owners, amounts, dates, statuses, timestamps and application and collaboration links survive the upgrade. New campaigns and category changes store the canonical slug in `category`. Editing other fields preserves the original text. The active-category, INR, budget and capacity limits apply at draft write and publication time. Owner reads include historical rows. Creator discovery independently excludes invalid content.
- Existing versions start at zero. `chk_campaigns_version_nonnegative` enforces `version >= 0`. The `trg_campaign_owner` trigger calls `prevent_campaign_reassignment()` before updates of `business_profile_id` when the value changes. The V4 collaboration ownership guard remains in place.
- `idx_campaigns_owner_created` covers `(business_profile_id, created_at DESC, id DESC)` for owner pagination.

**Deferred deployment concern · C1-03.** V17 takes `ACCESS EXCLUSIVE` on `campaigns` before `SHARE ROW EXCLUSIVE` on `categories` to stabilize the backfill. Campaign reads and writes can wait while V17 waits for catalog writers. Review lock order and rehearse at representative volume before deployment. Disposable upgrade tests do not establish deployment status.

**Accepted C2 publication**

An eligible owner can save drafts without verification. To publish, the same business profile must have an administrator-approved `BUSINESS` verification application. Any committed approval qualifies, including historical records. Direct `DRAFT` → `PUBLISHED` supersedes the planned campaign review step. The other four persisted statuses support historical reads only.

C2 reuses V3 `status` and `published_at`, V17 `category_id`, immutable ownership and optimistic `version`, and the [V7 publication audit](#112-audit_events). V1–V17 remain unchanged. C2 added no campaign-review table, publication-history table or new uniqueness constraint.

The service locks and refreshes the owned campaign before taking shared account and profile locks. It rechecks ownership, approval, state and version before locking the active category and validating saved content. Publication preserves the legacy label and work dates. The start date must be today or later in Asia/Kolkata. Future dates publish immediately. See the [publication contract](../api/campaigns.md#publish-a-campaign) for validation and conflicts.

#### Creator discovery reads

C3 reuses V1–V17 without adding a physical table, column, index, extension or migration. See the [creator API](../api/campaigns.md#creator-campaign-discovery) and [campaign relationships](erd.md#5-campaigns-and-applications).

```text
CreatorCampaignController
    └── CampaignDiscoveryService
        ├── CampaignCreatorResolver
        ├── CampaignPublicationTime.businessDate()
        └── CampaignDiscoveryRepository
            ├── summaries()
            ├── count()
            └── detail()
```

After method authorization and parsing, the service opens one read-only PostgreSQL `REPEATABLE_READ` transaction. Existing JPA repositories check the active persisted `CREATOR` and existence of `creator_profiles.user_id`. The service then captures one `Asia/Kolkata` date. The [discovery repository](../../backend/src/main/java/com/creatorcommerce/platform/campaign/repository/CampaignDiscoveryRepository.java) uses bound `JdbcTemplate` parameters and maps scalar projections to creator DTOs in that snapshot. Discovery takes no pessimistic row locks and stays separate from publication writes.

**Shared visibility.** All three queries apply the same exclusions before pagination. Content and matching count share optional category and literal title filters. Detail adds the requested UUID.

- Join immutable `campaigns.business_profile_id` to `business_profiles.id` and the profile’s `user_id` to an active `users` row with role `BUSINESS_OWNER`. Require a nonblank `business_name`. Return the stored name without a personal fallback.
- A correlated `EXISTS` matches both profile and owning user UUIDs on an `APPROVED` `BUSINESS` verification application, consistent with V11 composite ownership. Any qualifying approval suffices even after a later rejection. Multiple approvals cannot duplicate a campaign or inflate totals. Deactivation or demotion hides campaigns in later snapshots. Reactivation may restore visibility.
- Join V17 `category_id` to `categories.id`. Missing relationships fail the join. The legacy label has no role in filtering. Return current category activity even when false. Existing publications remain eligible after category deactivation.
- Require `PUBLISHED` and present `published_at`. Start and end must be in years 0001–9999, with end on or after both start and the captured date. Future starts qualify immediately. In-progress campaigns remain visible through the inclusive end date. Discovery imposes no extra historical publication timestamp range (C3-07).
- Require INR, 1–1,000,000,000 paise and 1–100 creators. Canonical title and description must contain 1–200 and 1–5,000 Unicode code points respectively. Historical rows requiring trimming are excluded without repair.

**Text equivalence.** PostgreSQL UTF-8 `char_length` checks character counts. C1 classifies edge characters with `Character.isWhitespace(c) || Character.isSpaceChar(c) || c == 0x85`. Independent review verified the same 29-character set bound to `btrim`. Comparing `octet_length` before and after trimming detects any removed edge bytes without relying on collation equality. Empty and whitespace-only text fails. Internal whitespace is preserved. PostgreSQL UTF-8 text cannot store NUL or unpaired surrogates.

Changes committed after the snapshot appear on subsequent requests. Expiry affects visibility without updating status, version, publication time or modification time. Discovery writes no campaign, verification or audit records and schedules no closure.

#### Application eligibility and commitments

C4 reuses all C3 visibility checks at insertion. Applications and open offers consume neither capacity nor budget.

- Only `PUBLISHED` campaigns accept new applications.
- `PAUSED` and `CLOSED` campaigns do not accept new applications.
- Pause, closure, deletion, republication, reporting and administrative moderation are outside the accepted campaign scope.
- At C5 confirmation the [commitment query](#84-confirmation-and-campaign-budget-transaction) enforces both limits. Declining an open offer releases nothing. Cancellation after confirmation is outside C5.

### 7.2 `applications`

[C4 applications](../api/campaigns.md#campaign-applications) reuse V3. [V18__allow_campaign_applications_without_compensation.sql](../../backend/src/main/resources/db/migration/V18__allow_campaign_applications_without_compensation.sql) drops both compensation `NOT NULL` requirements and adds `chk_applications_compensation_pair`. Both values must be null or both present. The existing positive-amount check remains. C4 writes two nulls. Historical compensated rows remain valid.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `campaign_id` | UUID | NOT NULL; FK to `campaigns.id` |
| `creator_profile_id` | UUID | NOT NULL; FK to `creator_profiles.id` |
| `proposed_amount_minor` | BIGINT | Nullable, positive when present |
| `currency` | CHAR(3) | Nullable together with amount |
| `proposal_message` | TEXT | Nullable plain text. The C4 request limit of 1,000 normalized code points does not constrain historical rows. |
| `status` | VARCHAR(20) | NOT NULL, default `PENDING`. Allowed values are `PENDING`, `ACCEPTED`, `REJECTED`, `WITHDRAWN` |
| `applied_at` | TIMESTAMPTZ | NOT NULL |
| `updated_at` | TIMESTAMPTZ | NOT NULL |

**Constraints and indexes**

- `uq_applications_campaign_creator` enforces one row per `(campaign_id, creator_profile_id)` across every status. `uq_applications_id_creator` preserves unique `(id, creator_profile_id)` for V4’s composite collaboration reference. V18 leaves the primary key, both foreign keys and their referential actions intact.
- Existing V3 indexes remain unchanged. Additional indexes await representative load measurements.
- Index on `(campaign_id, status, applied_at)`.
- Index on `(creator_profile_id, applied_at DESC)`.

**Submission and history.** After bounded UTF-8 and JSON validation, a read-write `READ_COMMITTED` transaction resolves the persisted creator. Parameterized JDBC takes `FOR SHARE` on the campaign, then user rows ordered by ID and the creator and business profiles in fixed order, checking roles, activity and relationships. Compatible locks allow concurrent creators without guaranteeing deadlock freedom.

After participant lock waits, one UTC instant truncated to microseconds determines the India date for `CampaignVisibility` and supplies `applications.applied_at`, `applications.updated_at` and `audit_events.created_at`. Later uniqueness waits do not restart expiry checks. This is decision time, independent of physical commit order.

A materialized eligible campaign query drives `INSERT … SELECT` with `ON CONFLICT ON CONSTRAINT uq_applications_campaign_creator DO NOTHING`. No eligible row means 404 even for previous applicants. An eligible row without an inserted result means 409. Other constraint failures are outside that mapping. `RETURNING` supplies the persisted creation projection for the [mandatory event](#112-audit_events) and response. A duplicate creates no event.

C4 creates only `PENDING`. All four statuses are readable. Separate read-only `REPEATABLE_READ` requests scope projections and counts to the current eligible creator’s applications or an active owner’s campaign without reapplying discovery or verification gates. Expiry and unavailable presentation fields preserve history. Applying creates no collaboration or compensation proposal. Only C5 confirmation sets `ACCEPTED`.

V1–V17 remain unchanged. Fresh PostgreSQL 17 and V17-to-V18 disposable upgrade tests preserved historical compensation, a 5,000-character proposal and linked collaborations on upgrade. No V19 exists. Persistent migration locking and deployment rehearsal remain unverified.

## 8. Module 4 — Collaborations and Negotiations

### 8.1 `collaborations`

[V4](../../backend/src/main/resources/db/migration/V4__create_collaborations_and_negotiations.sql) supplies storage for the [accepted C5 workflow](../api/campaigns.md#structured-negotiation). Only the business owner may initiate against a pending applicant. Creation starts `NEGOTIATING`. Agreement confirms terms and accepts the application together. Decline sets `CANCELLED` and leaves the application pending. No reopening. C5 reads historical `IN_PROGRESS` and `COMPLETED` commitments without implementing those transitions.

| Column                     | PostgreSQL type | Rules / purpose |
|----------------------------|---|---|
| `id`                       | UUID | Primary key |
| `application_id` | UUID | NOT NULL, UNIQUE, part of the composite application FK |
| `creator_profile_id` | UUID | NOT NULL, paired with application ID to reference the application's creator |
| `business_profile_id`      | UUID | NOT NULL; FK to `business_profiles.id` |
| `status`                   | VARCHAR(30) | NOT NULL; collaboration lifecycle |
| `current_offer_version_id` | UUID | Nullable FK to `offer_versions.id`; current negotiation version |
| `confirmed_at`             | TIMESTAMPTZ | Nullable |
| `completed_at`             | TIMESTAMPTZ | Nullable |
| `created_at`               | TIMESTAMPTZ | NOT NULL |
| `updated_at`               | TIMESTAMPTZ | NOT NULL |
| `reviews_reveal_at`         | TIMESTAMPTZ | Nullable; deadline after which submitted reviews become visible |

**Collaboration statuses**

- `NEGOTIATING`
- `CONFIRMED`
- `IN_PROGRESS`
- `COMPLETED`
- `CANCELLED`

**Constraints and indexes**

- Unique `application_id`: at most one collaboration per application.
- Index on `(creator_profile_id, status)`.
- Index on `(business_profile_id, status)`.
- `fk_collaborations_application_creator` references `applications(id, creator_profile_id)`. The business profile has a separate FK. Before insertion or an update naming `application_id` or `business_profile_id`, `trg_validate_collaboration_business` calls `validate_collaboration_business()`, locks the associated campaign (`FOR UPDATE OF c`) and rejects missing or mismatched ownership. It does not fire on an independent application reassignment.
- `current_offer_version_id` is initially nullable. `fk_collaborations_current_offer` pairs it with collaboration ID to reference `offer_versions(collaboration_id, id)`. The service sets it before initiation commits.
- The campaign is reached through `collaborations -> applications -> campaigns`; `campaign_id` is intentionally not duplicated in this table.

### 8.2 `offer_versions`

Stores every initial offer and counteroffer as a separate version. The negotiated terms of an existing version are immutable.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `collaboration_id` | UUID | NOT NULL; FK to `collaborations.id` |
| `version_number` | INTEGER | Positive and unique per collaboration. C5 enforces sequential numbering. |
| `parent_version_id` | UUID | Nullable self-FK to preceding offer version |
| `created_by_user_id` | UUID | NOT NULL; FK to `users.id` |
| `amount_minor` | BIGINT | NOT NULL; positive amount |
| `currency` | CHAR(3) | NOT NULL |
| `deliverables_snapshot` | JSONB | NOT NULL; proposed deliverable terms snapshot |
| `start_date` | DATE | Nullable if not agreed at offer time |
| `due_date` | DATE | Nullable if not agreed at offer time |
| `revision_limit` | INTEGER | NOT NULL; MVP maximum 2 |
| `usage_rights` | TEXT | Nullable |
| `payment_terms` | TEXT | Nullable |
| `expires_at` | TIMESTAMPTZ | NOT NULL; default seven calendar days after creation |
| `created_at` | TIMESTAMPTZ | NOT NULL |

**Constraints and indexes**

- Unique `(collaboration_id, version_number)`.
- CHECK `amount_minor > 0`.
- CHECK `revision_limit BETWEEN 0 AND 2`.
- Index on `(collaboration_id, version_number DESC)`.
- The parent offer, if present, must belong to the same collaboration.
- The composite parent FK references `(collaboration_id, id)`. PostgreSQL enforces membership. The service requires version 1 with no parent and later versions linked to the immediate predecessor. The current pointer must select the latest version for actions.
- The service appends immutable versions. Only the recipient can counter a live version. At expiry either eligible participant can replace it. Each version carries server-set INR and integer paise within campaign budget. C4 proposed compensation can remain null under V18. The service leaves work dates, usage rights and payment terms unset.
- A proposal stores `revision_limit` separately for each deliverable's entitlement. The server writes one versioned `deliverables_snapshot` JSONB object per offer, for example

```json
{"schemaVersion":1,"deliverables":[{"title":"Demo","description":"Publish one product walkthrough."}],"note":null}
```

The note key is present even when null. The API validates 1–10 items and normalized text. Unrecognized historical shapes, unsupported fields or oversized stored terms (over 150,000 bytes of JSONB text) suppress structured terms on reads. No raw fallback or automatic conversion. Offer-state labels are derived. V4 alone does not enforce immutable terms, exact chronology or participant assent.

### 8.3 `offer_acceptances`

Stores the proposer's assent on submission and the recipient's explicit acceptance on confirmation. Each references one immutable version.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `offer_version_id` | UUID | NOT NULL; FK to `offer_versions.id` |
| `user_id` | UUID | NOT NULL; FK to `users.id` |
| `accepted_at` | TIMESTAMPTZ | NOT NULL |

**Constraints and indexes**

- Unique `(offer_version_id, user_id)`.
- Index on `offer_version_id`.
- `user_id` is the actual user who accepted the offer: it can be the creator's user account or the business owner's user account.
- The accepting user must be one of the two participants in the collaboration.
- Both participants must accept the exact same current offer version.
- An acceptance of an older version does not count toward confirmation of a newer version.
- The offer must not be expired or superseded when accepted.
- Before inserting the second assent, the transaction checks eligibility, expiry, capacity and budget. C5 verifies the exact two participant IDs before confirmation.

### 8.4 Confirmation and campaign-budget transaction

**Write ordering.** Parameterized JDBC runs inside a service `READ_COMMITTED` transaction. The campaign lock serializes competing confirmations across different applications that might otherwise spend the same remaining budget or slot.

1. Resolve the active persisted actor, profile and participant-scoped binding. Take `FOR UPDATE` on the campaign first. Lock both users in UUID order and then creator and business profiles `FOR SHARE`. Lock the application and existing collaboration `FOR UPDATE`, then the current offer `FOR SHARE` if present.
2. Recheck caller activity, role, ownership and the original binding. Sample one UTC instant truncated to microseconds after lock waits. Use its `Asia/Kolkata` date for C3 eligibility and add seven local calendar days for expiry. Initiation, new offers and acceptance require both eligible participants and current visibility. Historical reads and structurally valid decline still require an authorized caller and consistent association, even after counterparty or campaign eligibility loss.
3. For existing negotiations require the expected current UUID, latest version, intact chain, pending application and exactly one valid proposer assent. R1 binds the proposer timestamp to the exact offer and author. It must be at or after creation, before expiry and no later than the protected decision. Only the recipient may accept before expiry.
4. On acceptance execute an independent, fresh post-lock statement. Count each `CONFIRMED`, `IN_PROGRESS` or `COMPLETED` agreement once and sum its current amount without joining multiple assent rows. Exclude `NEGOTIATING` and `CANCELLED`. Reject invalid commitments. Convert the exact sum to `BigInteger` and require `used + candidate <= budget_minor` and `slots < max_creators`. Exhaustion returns 409 before recipient assent.
5. Insert recipient assent, verify the pair and guard the transition by current offer, status and absent confirmation/completion. Update collaboration and pending application together. Each mutation requires [one transactional audit](#c5-audit-events). Any failure rolls back the transaction, including newly inserted offers or assent. Compensation is committed in paise. No payment obligation, escrow or deliverable row is created.

**Historical association (R1).** The aggregate considers the current campaign and correlated `EXISTS` evidence from retained C4 `CAMPAIGN_APPLICATION_SUBMITTED` events identifying the original campaign. Duplicate consistent events cannot multiply counts. Compare the submitting actor and campaign ID to current ownership with null-safe checks. Contradictory reassignment invalidates relevant commitments on both sides instead of silently freeing the original campaign. Malformed relevant evidence fails closed. Absent legacy submission evidence permits current association subject to other binding checks. Publication actors, participant IDs, offer authors and assent identities also constrain access. V4 and V7 cannot establish universal historical ownership after arbitrary external SQL changes.

**Lifecycle evidence (R1 and R2).** Each participant GET uses read-only `REPEATABLE_READ` for binding, projections and counts within that request. Open negotiations require no terminal event. A supported decline requires a single matching decline event with correct pointer, status and time. Both branches require `PENDING` and null `confirmed_at` and `completed_at`. Guarded pointer advancement and terminal writes also require both timestamps absent. Persisted incompatible completion blocks counters, replacements, acceptance and decline (409). Authorized reads retain actual status and return `HISTORICAL` instead of `CURRENT`, `EXPIRED` or `DECLINED`. This concerns historical data integrity. No client exploit or automatic repair is established.

Agreements require accepted application, current latest positive INR offer, timely confirmation, two valid participant assents and no contradictory terminal evidence. Valid completed commitments with either populated or null legacy `completed_at` count and can show `AGREED`. The pre-confirmation restriction does not apply to them.

#### C5 audit events

`NegotiationAudit.record` requires an existing transaction (`MANDATORY`). The parameterized V7 insert uses the persisted caller's user UUID, protected server timestamp and JSONB metadata. IP is unset. Exactly one affected row is required. No separate acceptance event exists.

| Action | Entity type and ID | Metadata keys |
|---|---|---|
| `NEGOTIATION_INITIATED` | `COLLABORATION`, new collaboration ID | `applicationId`, `offerVersionId`, `versionNumber` (1) |
| `NEGOTIATION_OFFER_CREATED` | `OFFER_VERSION`, new counter or replacement ID | `collaborationId`, `parentOfferId`, `versionNumber` |
| `COLLABORATION_CONFIRMED` | `COLLABORATION`, negotiation ID | `applicationId`, `offerVersionId`, `versionNumber`, `status` (`CONFIRMED`) |
| `NEGOTIATION_DECLINED` | `COLLABORATION`, negotiation ID | `currentOfferId`, `status` (`CANCELLED`) |

The generic entity reference has no domain FK. Exactly one insert on the supported path does not confer database-wide audit uniqueness (C2-07).

## 9. Module 5 — Deliverables, Revisions, Disputes, and Reviews

This section describes schema and future workflows. C5 records terms only.

### 9.1 `deliverables`

Stores each agreed work item in a collaboration. One collaboration can contain multiple deliverables.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `collaboration_id` | UUID | NOT NULL; FK to `collaborations.id` |
| `title` | VARCHAR(200) | NOT NULL |
| `description` | TEXT | Nullable |
| `revision_limit` | INTEGER | NOT NULL; copied from accepted offer; maximum 2 in MVP |
| `created_at` | TIMESTAMPTZ | NOT NULL |
| `updated_at` | TIMESTAMPTZ | NOT NULL |

**Constraints and indexes**

- CHECK `revision_limit BETWEEN 0 AND 2`.
- Index on `collaboration_id`.
- Create deliverable rows from the mutually accepted offer's `deliverables_snapshot`.
- The accepted offer remains the source of agreed terms.
- The revision limit is stored per deliverable so the agreed limit is explicit for each work item.

### 9.2 `deliverable_submissions`

Stores the initial submission and every resubmission as separate versioned records.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `deliverable_id` | UUID | NOT NULL; FK to `deliverables.id` |
| `submitted_by_user_id` | UUID | NOT NULL; FK to `users.id` |
| `version_number` | INTEGER | NOT NULL; starts at 1 |
| `status` | VARCHAR(30) | NOT NULL; submission lifecycle |
| `submission_note` | TEXT | Nullable |
| `submitted_at` | TIMESTAMPTZ | NOT NULL |
| `review_due_at` | TIMESTAMPTZ | NOT NULL; five calendar days after submission |
| `grace_period_ends_at` | TIMESTAMPTZ | NOT NULL; seven calendar days after submission |
| `reviewed_at` | TIMESTAMPTZ | Nullable |
| `created_at` | TIMESTAMPTZ | NOT NULL |

**Submission statuses**

- `SUBMITTED`
- `REVISION_REQUESTED`
- `APPROVED`
- `AUTO_APPROVED`

**Constraints and indexes**

- Unique `(deliverable_id, version_number)`.
- CHECK `version_number >= 1`.
- CHECK `grace_period_ends_at >= review_due_at`.
- Index on `(deliverable_id, version_number DESC)`.
- Index on `(status, grace_period_ends_at)` for scheduled review processing.
- Only the creator participating in the collaboration may submit the deliverable.
- Initial submission is version 1 and does not count as a revision.
- A revision resubmission creates the next version; previous versions are retained.
- The business owner participating in the collaboration is the only party who can approve or request revisions.
- The business has five calendar days for review, followed by a two-calendar-day grace period.
- A reminder is due on day 3.
- If no review or dispute occurs by the end of day 7, the submission may become `AUTO_APPROVED`.
- An open applicable dispute pauses automatic approval.
- A new submission starts its own review and grace-period clock.

### 9.3 `deliverable_files`

Stores metadata and private-storage references for files attached to a submission.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `submission_id` | UUID | NOT NULL; FK to `deliverable_submissions.id` |
| `object_key` | TEXT | NOT NULL; private object-storage key |
| `file_name` | VARCHAR(255) | NOT NULL |
| `content_type` | VARCHAR(150) | NOT NULL |
| `size_bytes` | BIGINT | NOT NULL; positive |
| `created_at` | TIMESTAMPTZ | NOT NULL |

**Constraints and indexes**

- CHECK `size_bytes > 0`.
- Index on `submission_id`.
- File access must be authorized; do not expose private object-storage keys as public access controls.

### 9.4 `revision_requests`

Stores business feedback requesting changes to a particular submission.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `submission_id` | UUID | NOT NULL; FK to `deliverable_submissions.id` |
| `requested_by_user_id` | UUID | NOT NULL; FK to `users.id` |
| `feedback` | TEXT | NOT NULL |
| `created_at` | TIMESTAMPTZ | NOT NULL |

**Constraints and indexes**

- Unique `submission_id`: at most one revision request for a submission version.
- Index on `submission_id`.
- Only the business owner participating in the collaboration may request a revision.
- The request must refer to a submission that is awaiting business review.
- The number of revision requests for a deliverable cannot exceed its `revision_limit`; enforce transactionally.
- In the MVP, the maximum configured revision limit is 2. Exceptional extra revisions require a future administrative process.

### 9.5 `disputes`

Stores a basic dispute record. Both the creator and business owner participating in a collaboration may raise one.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `collaboration_id` | UUID | NOT NULL; FK to `collaborations.id` |
| `deliverable_submission_id` | UUID | NOT NULL; FK to `deliverable_submissions.id` |
| `raised_by_user_id` | UUID | NOT NULL; FK to `users.id` |
| `reason` | VARCHAR(150) | NOT NULL |
| `description` | TEXT | NOT NULL |
| `status` | VARCHAR(20) | NOT NULL; `OPEN`, `CLOSED` |
| `created_at` | TIMESTAMPTZ | NOT NULL |
| `closed_at` | TIMESTAMPTZ | Nullable |

**Constraints and indexes**

- CHECK `status IN ('OPEN', 'CLOSED')`.
- Index on `(collaboration_id, status)`.
- The referenced submission must belong to a deliverable in the same collaboration.
- The raising user must be either the creator or business participant in the collaboration.
- An open dispute pauses automatic approval for the affected submission.
- MVP scope is limited to recording the dispute and its open/closed state. Investigation, evidence workflow, automated resolution, and admin adjudication are deferred.

### 9.6 `reviews`

Stores post-collaboration reviews between the two participants.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `collaboration_id` | UUID | NOT NULL; FK to `collaborations.id` |
| `reviewer_user_id` | UUID | NOT NULL; FK to `users.id` |
| `reviewee_user_id` | UUID | NOT NULL; FK to `users.id` |
| `rating` | SMALLINT | NOT NULL; 1–5 |
| `comment` | TEXT | Nullable |
| `created_at` | TIMESTAMPTZ | NOT NULL |

**Constraints and indexes**

- Unique `(collaboration_id, reviewer_user_id)`: one review per participant per collaboration.
- CHECK `rating BETWEEN 1 AND 5`.
- CHECK `reviewer_user_id <> reviewee_user_id`.
- Index on `(reviewee_user_id, created_at DESC)`.
- Only the two participants can review each other.
- Reviews are double-blind: a review is visible when both participants have submitted their reviews or when the reveal deadline expires.
- The reveal deadline should be stored once per collaboration (for example, `reviews_reveal_at` on `collaborations`) rather than duplicated on every review.
- A reviewer cannot edit a review based on seeing the other participant's review. Review editing policy should be restricted after submission.
- Reviews can only be submitted after the collaboration reaches COMPLETED. The reviewer and reviewee must be the two participants in that collaboration.
## 10. Module 6 — Payments

Payment tables support future work. The following processing rules are design proposals.

### 10.1 `payment_obligations`

Represents the one full-amount payment due for a confirmed collaboration.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `collaboration_id` | UUID | NOT NULL; UNIQUE FK to `collaborations.id` |
| `amount_minor` | BIGINT | NOT NULL; positive amount in minor units |
| `currency` | CHAR(3) | NOT NULL |
| `status` | VARCHAR(20) | NOT NULL; `PENDING`, `PAID`, `CANCELLED` |
| `created_at` | TIMESTAMPTZ | NOT NULL |
| `updated_at` | TIMESTAMPTZ | NOT NULL |
| `paid_at` | TIMESTAMPTZ | Nullable |

**Constraints and indexes**

- Unique `collaboration_id`: one payment obligation per collaboration.
- CHECK `amount_minor > 0`.
- Amount and currency are derived on the backend from the mutually accepted offer.
- The frontend must not determine or override the payable amount.
- Failed attempts do not cancel or erase the obligation.
- An obligation becomes `PAID` only after a verified captured payment.

### 10.2 `payment_attempts`

Stores each attempt to fulfil a payment obligation. One obligation can have multiple attempts.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `payment_obligation_id` | UUID | NOT NULL; FK to `payment_obligations.id` |
| `provider` | VARCHAR(30) | NOT NULL; MVP value `RAZORPAY` |
| `provider_order_id` | VARCHAR(150) | Nullable; unique when present |
| `provider_payment_id` | VARCHAR(150) | Nullable; unique when present |
| `amount_minor` | BIGINT | NOT NULL; positive |
| `currency` | CHAR(3) | NOT NULL |
| `status` | VARCHAR(20) | NOT NULL; attempt lifecycle |
| `failure_reason` | TEXT | Nullable |
| `created_at` | TIMESTAMPTZ | NOT NULL |
| `updated_at` | TIMESTAMPTZ | NOT NULL |

**Payment-attempt statuses**

- `CREATED`
- `PENDING`
- `AUTHORIZED`
- `CAPTURED`
- `FAILED`

**Constraints and indexes**

- Unique index on `provider_order_id` when not null.
- Unique index on `provider_payment_id` when not null.
- Index on `(payment_obligation_id, created_at DESC)`.
- CHECK `amount_minor > 0`.
- Only one captured attempt may satisfy an obligation. Enforce this with a partial unique index on `payment_obligation_id` for `status = 'CAPTURED'`, together with transactional provider reconciliation.
- A payment that is only `AUTHORIZED` does not allow work to begin.
- Only a verified `CAPTURED` attempt can mark the obligation `PAID` and allow the collaboration to enter `IN_PROGRESS`.

### 10.3 `provider_webhook_events`

Stores webhook events received from the payment provider for idempotent processing.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `provider` | VARCHAR(30) | NOT NULL; `RAZORPAY` in MVP |
| `provider_event_id` | VARCHAR(200) | NOT NULL; provider event identifier |
| `payment_attempt_id` | UUID | Nullable FK to `payment_attempts.id`; may be unresolved on receipt |
| `event_type` | VARCHAR(120) | NOT NULL |
| `payload` | JSONB | NOT NULL; event payload after secure receipt |
| `processing_status` | VARCHAR(20) | NOT NULL; `RECEIVED`, `PROCESSED`, `FAILED` |
| `received_at` | TIMESTAMPTZ | NOT NULL |
| `processed_at` | TIMESTAMPTZ | Nullable |
| `processing_error` | TEXT | Nullable |

**Constraints and indexes**

- Unique `(provider, provider_event_id)`.
- Index on `(processing_status, received_at)`.
- Index on `payment_attempt_id`.
- Verify the provider signature using the raw request body before trusting the event.
- Process events idempotently. Duplicate events must not duplicate payment effects.
- Handle out-of-order events without incorrectly moving a payment backward.
- Reconcile ambiguous payment states with the provider; do not infer payment status from a missing webhook.
- Do not store card details, UPI credentials, secrets, or webhook signing secrets.

### 10.4 Payment boundary

- Razorpay Checkout test mode remains planned.
- This is payment collection integration, not escrow or a guarantee of creator funds.
- The platform does not hold a creator wallet or automatically transfer money to creators.
- Creator payout is manual/outside the platform initially.
- No milestone payments, split settlement, automated payout, or full refund workflow in MVP.
- Payment state and collaboration state remain separate.

## 11. Module 7 — Platform Operations

### 11.1 `notifications`

Stores in-app notifications for users.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `user_id` | UUID | NOT NULL; FK to `users.id` |
| `type` | VARCHAR(80) | NOT NULL; notification category |
| `title` | VARCHAR(200) | NOT NULL |
| `message` | TEXT | NOT NULL |
| `reference_type` | VARCHAR(80) | Nullable; related entity type |
| `reference_id` | UUID | Nullable; related entity ID |
| `is_read` | BOOLEAN | NOT NULL; default FALSE |
| `created_at` | TIMESTAMPTZ | NOT NULL |
| `read_at` | TIMESTAMPTZ | Nullable |

**Indexes and rules**

- Index on `(user_id, is_read, created_at DESC)`.
- Notifications are user-facing and may be marked read.
- MVP includes in-app notifications.
- Email and push notifications are deferred.
- `reference_type` and `reference_id` form a polymorphic reference; they are not a conventional foreign key. Validate referenced resources in application code.

### 11.2 `audit_events`

Stores important user and system actions for traceability.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `actor_user_id` | UUID | Nullable FK to `users.id`; null for system actions |
| `action` | VARCHAR(120) | NOT NULL |
| `entity_type` | VARCHAR(80) | NOT NULL |
| `entity_id` | UUID | NOT NULL |
| `metadata` | JSONB | Nullable; non-sensitive additional details |
| `ip_address` | INET | Nullable |
| `created_at` | TIMESTAMPTZ | NOT NULL |

**Indexes and rules**

- Index on `(entity_type, entity_id, created_at DESC)`.
- Index on `(actor_user_id, created_at DESC)`.
- Preserve audit history in application design. V7 does not enforce universal immutability or publication-event uniqueness.
- Implemented events include verification access and decisions, campaign publication, application submission and the [four C5 actions](#c5-audit-events). Execution and payment audits remain future work.
- Do not record passwords, tokens, payment credentials, private document contents, or other secrets in `metadata`.
- Avoid recording every page view or read operation.

**C2 publication event**

`CampaignPublicationAudit.record` requires an existing transaction (`MANDATORY`). Its parameterized `JdbcTemplate` insert must affect exactly one row. It records the persisted business owner's UUID as `actor_user_id`, `CAMPAIGN_PUBLISHED` as `action`, `CAMPAIGN` as `entity_type` and the campaign UUID as `entity_id`. The event's `created_at` equals `published_at` and `ip_address` remains null.

The service captures the previous version before mutation and reads the resulting version after Hibernate flush. Example JSONB metadata for the first transition from version zero follows.

```json
{
  "previousStatus": "DRAFT",
  "resultingStatus": "PUBLISHED",
  "previousVersion": 0,
  "resultingVersion": 1
}
```

Campaign mutation and event commit together. Audit failure rolls back publication. The campaign write lock and state guard prevent repeated or competing requests from producing duplicate success events through this application path.

**C4 submission event**

`CampaignApplicationAudit.record` requires an existing transaction (`MANDATORY`). It writes `CAMPAIGN_APPLICATION_SUBMITTED` with entity type `CAMPAIGN_APPLICATION`, persisted application UUID as entity ID, authoritative creator user UUID as actor, submission instant as creation time and null IP. Metadata contains exactly these fields.

```json
{
  "campaignId": "2d326421-54bc-454d-8b17-e611b944c389",
  "status": "PENDING"
}
```

The event excludes the message. A failure or affected-row count other than one rolls back the application. History reads create no events. V7 supplies no universal event uniqueness guarantee (C2-07).

### 11.3 `outbox_events`

Stores events in the same database transaction as the business operation that produced them. A PostgreSQL-backed worker processes pending events.

| Column | PostgreSQL type | Rules / purpose |
|---|---|---|
| `id` | UUID | Primary key |
| `event_type` | VARCHAR(120) | NOT NULL |
| `aggregate_type` | VARCHAR(80) | NOT NULL |
| `aggregate_id` | UUID | NOT NULL |
| `payload` | JSONB | NOT NULL |
| `status` | VARCHAR(20) | NOT NULL; `PENDING`, `PROCESSING`, `PROCESSED`, `FAILED` |
| `retry_count` | INTEGER | NOT NULL; default 0 |
| `available_at` | TIMESTAMPTZ | NOT NULL; earliest retry/processing time |
| `locked_until` | TIMESTAMPTZ | Nullable; worker lease expiry |
| `created_at` | TIMESTAMPTZ | NOT NULL |
| `processed_at` | TIMESTAMPTZ | Nullable |
| `last_error` | TEXT | Nullable |

**Constraints and indexes**

- CHECK `retry_count >= 0`.
- Index on `(status, available_at, created_at)`.
- Worker claims events safely so concurrent workers do not process the same event simultaneously.
- Use a lease (`locked_until`) so abandoned `PROCESSING` events can be retried after a worker crash.
- Use bounded retries/backoff and record the last error.
- The business operation and outbox event insertion must occur in the same database transaction.
- Event handlers must be idempotent because a worker may retry after an uncertain result.
- MVP uses PostgreSQL polling; RabbitMQ is deferred.

## 12. Cross-module relationships

The following summarizes the main foreign-key relationships. The visual ER diagram will be maintained separately in `erd.md`.

| Parent | Child | Relationship |
|---|---|---|
| `users` | `creator_profiles` | One-to-zero-or-one |
| `users` | `business_profiles` | One-to-zero-or-one |
| `creator_profiles` | `creator_platform_profiles` | One-to-many |
| `creator_profiles` | `creator_portfolio_items` | One-to-many |
| `users` | `verification_applications` | One-to-many |
| `verification_applications` | `verification_documents` | One-to-many |
| `verification_applications` | `verification_decisions` | One-to-many |
| `users` | `verification_decisions` | One-to-many as reviewer |
| `business_profiles` | `campaigns` | One-to-many |
| `categories` | `campaigns` | One-to-many through `campaigns.category_id` |
| `campaigns` | `applications` | One-to-many |
| `creator_profiles` | `applications` | One-to-many |
| `applications` | `collaborations` | One-to-zero-or-one |
| `collaborations` | `offer_versions` | One-to-many |
| `offer_versions` | `offer_acceptances` | One-to-many |
| `collaborations` | `deliverables` | One-to-many |
| `deliverables` | `deliverable_submissions` | One-to-many |
| `deliverable_submissions` | `deliverable_files` | One-to-many |
| `deliverable_submissions` | `revision_requests` | One-to-zero-or-one in MVP |
| `collaborations` | `disputes` | One-to-many |
| `deliverable_submissions` | `disputes` | One-to-many |
| `collaborations` | `reviews` | One-to-many, at most two participant reviews |
| `collaborations` | `payment_obligations` | One-to-zero-or-one |
| `payment_obligations` | `payment_attempts` | One-to-many |
| `payment_attempts` | `provider_webhook_events` | One-to-many after matching; event FK nullable |
| `users` | `notifications` | One-to-many |
| `users` | `audit_events` | One-to-many as actor; nullable for system actions |

## 13. Important business invariants

These rules must be protected by a combination of database constraints, transactional service logic, and authorization checks.

### Identity and verification

1. One account has one MVP role: `CREATOR`, `BUSINESS_OWNER`, or `ADMIN`.
2. One creator profile per creator account.
3. One business profile per business-owner account.
4. One pending verification application per user.
5. A business corrects and resubmits the same application after `NEEDS_CHANGES`. Only `REJECTED` allows a linked new application. Correction and resubmission operations remain future work.
6. Only administrators can record verification decisions.

### Campaigns and applications

7. Eligible owners publish directly after Business Verification approval. Eligible creators can discover qualifying publications.
8. Application submission rechecks the complete current discovery predicate.
9. One application per creator profile and campaign across all statuses, independent of `maxCreators`.
10. Applying creates no collaboration. Confirmation changes the application to `ACCEPTED`.

### Negotiation and budget

11. At most one collaboration per application, initiated by its campaign owner while pending.
12. Only the recipient may counter a live version. Either eligible participant may replace an expired one.
13. Offer versions are immutable; every counteroffer creates a new version.
14. An offer expires after seven calendar days by default.
15. Both participants must accept the same current, unexpired offer version.
16. Pending negotiations do not reserve campaign budget.
17. Campaign budget and maximum creator count are checked atomically at mutual acceptance.
18. C5 stops at confirmation. Execution and financial rules below are future design.

### Deliverables and disputes

19. Work starts only after the payment obligation is satisfied by verified payment capture.
20. Each agreed deliverable has its own submission and revision history.
21. Maximum two revision rounds per deliverable in the MVP; initial submission is not a revision.
22. Only the business owner participating in the collaboration can approve or request revisions.
23. Both creator and business owner can raise a dispute.
24. A dispute is recorded with `OPEN` or `CLOSED` status; dispute resolution is future scope.
25. An open dispute pauses automatic approval for the affected submission.
26. Business review window is five calendar days, followed by a two-day grace period; reminder on day 3.
27. Automatic approval occurs after the grace period only if no applicable dispute is open.

### Reviews

28. Each participant can submit at most one review per collaboration.
29. Reviews are double-blind until both participants submit or the reveal deadline expires.
30. Review visibility is controlled by the application; the review text must not be exposed early.

### Payments and operations

31. One full-payment obligation per collaboration.
32. Multiple attempts may be made against one obligation.
33. Only verified `CAPTURED` payment enables work to begin.
34. Webhook events are signature-verified and processed idempotently.
35. Notifications, audit events, and outbox events serve separate purposes.
36. Outbox event insertion occurs in the same transaction as the business operation.
37. Preserve audit history as a design requirement. The generic V7 table does not enforce append-only access.
38. No escrow, wallet, automated creator payout, or RabbitMQ is included in the MVP.

## 14. Transaction boundaries and concurrency-sensitive operations

Publication, discovery, application operations and negotiation through confirmation are implemented. Payment and subsequent rows describe future requirements.

| Operation | Required protection |
|---|---|
| Publish campaign (C2) | Lock owned draft, check eligibility and version, flush transition and record one audit event in the same transaction |
| Discover campaigns (C3) | Share one read-only snapshot across creator eligibility, date capture, projections and matching count. See [observed query counts](../development-status.md#accepted-c3-verification-baseline). |
| Submit application (C4) | Revalidate locked participants, conditionally insert and audit in one read-write transaction |
| Read applications (C4) | Resolve identity, ownership, data and totals within one read-only snapshot |
| Initiate | Pending application, unique collaboration, initial version, assent, pointer and audit together |
| Counter or replace | Guard current pointer, append version and proposer assent, advance and audit atomically |
| Confirm | Serialize by campaign, check both limits, record recipient assent, confirm, accept application and audit |
| Decline | Guard open version, cancel negotiation and audit, leaving application pending |
| Read negotiations | One read-only snapshot per request |
| Create payment obligation (future) | Unique collaboration FK prevents duplicates. C5 creates none. |
| Process payment webhook | Verify signature, deduplicate provider event, update attempt and obligation atomically |
| Request revision | Check participant, submission state, and remaining revision limit atomically |
| Automatic approval | Lock/check submission and ensure no open applicable dispute before approval |
| Process outbox event | Claim with a worker lease; handler must be idempotent |

## 15. Indexing guidelines

In addition to primary-key and unique indexes described in each table:

- Index all frequently used foreign-key columns where PostgreSQL query plans and delete/update patterns warrant them.
- Evaluate discovery ordering, literal title search and matching counts against representative plans before adding indexes. The 10,000 offset cap does not establish performance (C3-08).
- Existing V3 application indexes cover campaign/status/time and creator/time. Further tuning is deferred.
- Index collaborations by creator/status and business/status.
- Index submissions by status and grace-period deadline for scheduled review checks.
- Index notifications by user/read status/creation time.
- Index outbox events by status and next available processing time.
- Avoid adding indexes speculatively. Validate query patterns and execution plans as API endpoints are implemented.

## 16. Data types and consistency conventions

- IDs: `UUID`.
- Money: `BIGINT` minor units, never floating-point.
- Currency: `CHAR(3)` with a validated ISO currency code.
- Event timestamps: `TIMESTAMPTZ`.
- Date-only campaign/work dates: `DATE`.
- Flexible snapshots/payloads: `JSONB`.
- Network address: PostgreSQL `INET`.
- Status values: `VARCHAR` plus CHECK constraints in the MVP. A PostgreSQL enum can be considered later, but CHECK constraints are easier to evolve through migrations.
- All application-created timestamps should use a consistent UTC strategy.
- Normalize emails and usernames consistently before uniqueness checks.

## 17. Security, privacy, and retention

- Enforce role authorization and resource ownership on every protected operation.
- Validate persisted eligibility and scope each request. Owner operations require ownership. Creator discovery requires the shared visibility checks.
- Keep verification documents and deliverable files in private storage with authorized access.
- Validate uploaded file type, size, and content as far as practical.
- Rate-limit authentication, applications, offer actions, and other abuse-prone operations.
- Protect state-changing endpoints against duplicate requests and race conditions.
- Do not log secrets, password hashes, payment credentials, or sensitive document contents.
- Retention and deletion periods for verification evidence, messages, and inactive accounts remain an open compliance decision. Do not invent retention periods in the implementation.

## 18. Open implementation checks before migrations

The original draft listed these checks before the first migration. Consult V1–V18 for implemented constraints and the [current roadmap](../development-status.md#campaigns-and-roadmap) for workflow status.

1. **Participant integrity.** C5 supplements V4 composite and trigger checks with binding validation.
2. **Review reveal deadline:** Define when reviews_reveal_at is set and how the review reveal process is triggered. The deadline is stored on the collaboration and is not duplicated in individual review records.
3. **Circular offer reference:** `collaborations.current_offer_version_id` references `offer_versions`, while `offer_versions.collaboration_id` references `collaborations`. Create the tables first and add the pointer FK in a later migration statement.
4. **Payment capture uniqueness:** use a partial unique index or equivalent database protection so one obligation cannot be satisfied by multiple captured attempts.
5. **Revision limit enforcement:** count revision requests under transaction/locking so concurrent requests cannot exceed the agreed limit.
6. **Dispute/submission consistency:** ensure the referenced submission belongs to a deliverable in the same collaboration.
7. **Role/profile consistency:** enforce that creator and business profiles are owned by users with the matching role.
8. **Currency policy.** C5 enforces INR. C4 supplies no compensation currency. Payment currency validation remains future work.

These are implementation-level integrity checks, not invitations to expand the MVP scope.

## 19. Next documentation and implementation steps

The original sequence below predates V1–V18. It is historical context only.

1. Create `erd.md` with a Mermaid entity relationship diagram matching these tables and keys.
2. Create `state-transitions.md` documenting each lifecycle, permitted actors, and transition guards.
3. Review all three documents together and resolve the open implementation checks above.
4. Create a dedicated database-schema implementation branch.
5. Write the initial Flyway migration(s).
6. Validate the schema against PostgreSQL.
7. Implement JPA entities and repositories.
8. Add database integration tests, preferably using PostgreSQL/Testcontainers for migration and constraint behavior.

**Do not create JPA entities or Flyway migrations until the ERD and state-transition documents have been reviewed against this specification.**
