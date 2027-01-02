# Entity Relationship Diagram (ERD)

**Project:** Creator–Business Marketplace  
**Diagram scope** — Business Verification diagram through V14 and campaigns on V1–V18 including accepted C5-R2. The campaign workflow ends at collaboration confirmation. Execution and payments remain proposals. Other diagrams include historical design notes.
Use Flyway migrations for the physical schema and [database design](database-design.md) for lifecycle rules.

This document visualizes the current database schema and proposed target design. Existing migration-backed tables and planned social-integration changes are identified separately. Diagrams are split by domain for readability on GitHub. The overview shows the main cross-module relationships; domain diagrams show key columns and detailed relationships.

> **Notation:** `||` = exactly one, `o|` = zero or one, `o{` = zero or many, `|{` = one or many. `PK` = primary key, `FK` = foreign key, `UK` = unique.

## 1. Overall relationship overview

```mermaid
erDiagram
    USERS ||--o| CREATOR_PROFILES : has
    USERS ||--o| BUSINESS_PROFILES : owns
    USERS ||--o{ VERIFICATION_APPLICATIONS : submits
    USERS ||--o{ VERIFICATION_DECISIONS : reviews
    USERS ||--o{ NOTIFICATIONS : receives
    USERS ||--o{ AUDIT_EVENTS : performs
    CREATOR_PROFILES ||--o{ CREATOR_PLATFORM_PROFILES : links
    CATEGORIES ||--o{ CREATOR_PROFILE_CATEGORIES : classifies_creators
    CREATOR_PROFILES ||--o{ CREATOR_PROFILE_CATEGORIES : has_categories
    CATEGORIES ||--o{ CREATOR_PLATFORM_PROFILES : categorizes_social_account
    CREATOR_PLATFORM_PROFILES ||--o| CREATOR_PLATFORM_CREDENTIALS : stores_credentials
    USERS ||--o{ SOCIAL_OAUTH_TRANSACTIONS : initiates_oauth
    CATEGORIES ||--o{ SOCIAL_OAUTH_TRANSACTIONS : selected_category
    CREATOR_PROFILES ||--o{ CREATOR_PORTFOLIO_ITEMS : showcases
    CREATOR_PROFILES ||--o{ APPLICATIONS : submits
    BUSINESS_PROFILES ||--o{ CAMPAIGNS : creates
    CATEGORIES ||--o{ CAMPAIGNS : classifies
    CAMPAIGNS ||--o{ APPLICATIONS : receives
    APPLICATIONS ||--o| COLLABORATIONS : may_create
    COLLABORATIONS |o--o| OFFER_VERSIONS : current_offer
    COLLABORATIONS ||--o{ OFFER_VERSIONS : has_versions
    OFFER_VERSIONS ||--o{ OFFER_ACCEPTANCES : receives
    COLLABORATIONS ||--o{ DELIVERABLES : contains
    DELIVERABLES ||--o{ DELIVERABLE_SUBMISSIONS : has_submissions
    DELIVERABLE_SUBMISSIONS ||--o{ DELIVERABLE_FILES : includes
    DELIVERABLE_SUBMISSIONS ||--o| REVISION_REQUESTS : may_receive
    COLLABORATIONS ||--o{ DISPUTES : may_have
    COLLABORATIONS ||--o{ REVIEWS : receives
    COLLABORATIONS ||--o| PAYMENT_OBLIGATIONS : has
    PAYMENT_OBLIGATIONS ||--o{ PAYMENT_ATTEMPTS : has_attempts
    PAYMENT_ATTEMPTS ||--o{ PROVIDER_WEBHOOK_EVENTS : may_generate
```

V1–V14 define 32 application tables, including the two V11 checklist tables and the V14 upload-operation table. The Flyway history table is excluded.

## 2. Identity and profiles

Tables: `users`, `creator_profiles`, `business_profiles`, `creator_platform_profiles`, `creator_portfolio_items`. Social-account credential and OAuth transaction tables are detailed in Section 3.

```mermaid
erDiagram
    USERS {
        uuid id PK
        string full_name
        string email UK
        string password_hash
        string role
        boolean is_active
        boolean email_verified
        datetime created_at
        datetime updated_at
    }
    CREATOR_PROFILES {
        uuid id PK
        uuid user_id FK
        string username UK
        string bio
        string profile_image_url
        string location
        string primary_category "legacy after V9; confirm column remains"
        datetime created_at
        datetime updated_at
    }
    BUSINESS_PROFILES {
        uuid id PK
        uuid user_id FK
        string business_name
        string description
        string website_url
        string logo_url
        string industry
        string location
        datetime created_at
        datetime updated_at
    }
    CREATOR_PLATFORM_PROFILES {
        uuid id PK
        uuid creator_profile_id FK
        uuid category_id FK "planned V10; required"
        string platform
        string provider_account_id "planned V10; stable provider ID"
        string platform_username
        string profile_url
        bigint follower_count
        boolean is_verified "provider public badge only"
        string connection_status "planned V10"
        datetime ownership_verified_at "planned V10"
        datetime last_synced_at "planned V10"
        datetime created_at
        datetime updated_at
    }
    CREATOR_PORTFOLIO_ITEMS {
        uuid id PK
        uuid creator_profile_id FK
        string title
        string description
        string media_url
        string project_url
        datetime created_at
    }
    USERS ||--o| CREATOR_PROFILES : has
    USERS ||--o| BUSINESS_PROFILES : owns
    CREATOR_PROFILES ||--o{ CREATOR_PLATFORM_PROFILES : links
    CATEGORIES ||--o{ CREATOR_PLATFORM_PROFILES : categorizes
    CREATOR_PROFILES ||--o{ CREATOR_PORTFOLIO_ITEMS : showcases
```

**Updated profile rules:** V9 introduces normalized creator categories through `creator_profile_categories`; `creator_profiles.primary_category` is legacy and should be marked as such if it remains physically present. A social account belongs to one creator and exactly one selected category. `is_verified` represents the provider's public verification badge only; OAuth ownership verification is represented by `ownership_verified_at`. Provider account IDs are stable identifiers and must not be inferred from usernames. Enforce uniqueness of `(platform, provider_account_id)` globally and retain the existing normalized creator/platform/username uniqueness rule. Non-negative follower counts remain required.

**Identity and profile rules:** Email is unique case-insensitively. One role per account in the MVP (`CREATOR`, `BUSINESS_OWNER`, `ADMIN`). A creator account may have one creator profile; a business-owner account may own one business profile. Both profile `user_id` columns are unique foreign keys. Enforce unique `(creator_profile_id, platform, platform_username)` and non-negative follower counts.

## 3. Categories and social integrations

Existing category tables were added in V8 and V9. The social integration additions below are proposed for V10 and are not yet migration-backed.

```mermaid
erDiagram
    CATEGORIES {
        uuid id PK
    }
    CREATOR_PROFILE_CATEGORIES {
        uuid creator_profile_id PK,FK
        uuid category_id PK,FK
    }
    CREATOR_PLATFORM_PROFILES {
        uuid id PK
        uuid creator_profile_id FK
        uuid category_id FK "planned V10"
        string platform
        string provider_account_id UK "planned V10"
        string platform_username
        string profile_url
        bigint follower_count
        boolean is_verified
        string connection_status "planned V10"
        datetime ownership_verified_at "planned V10"
        datetime last_synced_at "planned V10"
    }
    CREATOR_PLATFORM_CREDENTIALS {
        uuid creator_platform_profile_id PK,FK "planned V10"
        string access_token_ciphertext
        string refresh_token_ciphertext "nullable/provider-specific"
        datetime token_expires_at
        string granted_scopes
        string credential_status
        datetime last_refreshed_at
        integer key_version
        datetime created_at
        datetime updated_at
    }
    SOCIAL_OAUTH_TRANSACTIONS {
        string state_hash PK "planned V10"
        uuid user_id FK
        uuid category_id FK
        string platform
        string status
        datetime expires_at
        datetime processing_started_at
        datetime completed_at
        string pkce_verifier_ciphertext "nullable; provider-dependent"
        datetime created_at
    }
    CREATOR_PROFILES ||--o{ CREATOR_PROFILE_CATEGORIES : categorized_by
    CATEGORIES ||--o{ CREATOR_PROFILE_CATEGORIES : assigned_to
    CREATOR_PROFILES ||--o{ CREATOR_PLATFORM_PROFILES : owns
    CATEGORIES ||--o{ CREATOR_PLATFORM_PROFILES : selected_for
    CREATOR_PLATFORM_PROFILES ||--o| CREATOR_PLATFORM_CREDENTIALS : has_secure_credentials
    USERS ||--o{ SOCIAL_OAUTH_TRANSACTIONS : starts
    CATEGORIES ||--o{ SOCIAL_OAUTH_TRANSACTIONS : selected_during_connect
```

**Social integration rules:** OAuth transactions are short-lived, single-use, user-bound, and store a hash of the state value rather than raw state. Only create or update a social-account record after the provider account is successfully verified. Store access and refresh tokens encrypted at rest; encryption keys remain outside the database. Never expose tokens to the frontend or logs. Reconnecting the same provider account reuses its existing account row and category unless the creator explicitly changes the category. A provider account must not be linked to another creator. Disconnect retains the account record and history while setting `DISCONNECTED`; provider revocation and reauthentication-required states remain distinct.

### Connection and OAuth transaction states

- Social account: `CONNECTED`, `REAUTH_REQUIRED`, `DISCONNECTED`, `REVOKED`.
- OAuth transaction: `PENDING`, `PROCESSING`, `SUCCEEDED`, `FAILED`, `EXPIRED`, `CANCELLED`.
- Provider ownership verification proves control/access to the provider account; it does not establish legal identity.

## 4. Verification

Verification uses `verification_applications`, `verification_documents`, `verification_decisions`, `verification_checklist_versions`, `verification_checklist_items`, `verification_document_upload_operations`.

```mermaid
erDiagram
    USERS {
        uuid id PK
    }
    VERIFICATION_CHECKLIST_VERSIONS {
        uuid id PK
        int version_number UK
        string status
    }
    VERIFICATION_CHECKLIST_ITEMS {
        uuid id PK
        uuid checklist_version_id FK
        string document_type
        boolean is_required
        int display_order
    }
    VERIFICATION_APPLICATIONS {
        uuid id PK
        uuid user_id FK
        uuid business_profile_id FK
        uuid checklist_version_id FK
        uuid previous_application_id FK
        string account_type
        string status
        datetime submitted_at
        datetime reviewed_at
        datetime created_at
        datetime updated_at
    }
    VERIFICATION_DOCUMENTS {
        uuid id PK
        uuid verification_application_id FK
        string document_type
        string file_name
        string object_key
        string content_type
        bigint size_bytes
        datetime uploaded_at
        string document_status
        string storage_provider
        string provider_asset_id
        string resource_type
        string delivery_type
        string content_sha256
        uuid replaces_document_id FK
        datetime replaced_at
        datetime asset_deleted_at
    }
    VERIFICATION_DOCUMENT_UPLOAD_OPERATIONS {
        uuid id PK
        uuid verification_application_id FK
        string document_type
        uuid idempotency_key "unique within application"
        string request_fingerprint
        string file_name
        bigint size_bytes
        string content_sha256
        string storage_provider
        string object_key UK
        string provider_asset_id UK
        uuid replaces_document_id FK
        uuid verification_document_id FK,UK
        string status
        int attempt_count
        string failure_category
        string failure_code
        datetime next_attempt_at
        datetime locked_until
        datetime created_at
        datetime updated_at
        datetime completed_at
    }
    VERIFICATION_DECISIONS {
        uuid id PK
        uuid verification_application_id FK
        uuid reviewed_by_user_id FK
        string decision
        string remarks
        datetime created_at
    }
    USERS ||--o{ VERIFICATION_APPLICATIONS : submits
    USERS ||--o{ VERIFICATION_DECISIONS : reviews
    VERIFICATION_APPLICATIONS o|--o{ VERIFICATION_APPLICATIONS : supersedes
    VERIFICATION_APPLICATIONS ||--o{ VERIFICATION_DOCUMENTS : contains
    BUSINESS_PROFILES o|--o{ VERIFICATION_APPLICATIONS : owns
    VERIFICATION_CHECKLIST_VERSIONS ||--o{ VERIFICATION_CHECKLIST_ITEMS : defines
    VERIFICATION_CHECKLIST_VERSIONS o|--o{ VERIFICATION_APPLICATIONS : pins
    VERIFICATION_DOCUMENTS o|--o| VERIFICATION_DOCUMENTS : replaces
    VERIFICATION_APPLICATIONS ||--o{ VERIFICATION_DOCUMENT_UPLOAD_OPERATIONS : reserves
    VERIFICATION_DOCUMENTS o|--o{ VERIFICATION_DOCUMENT_UPLOAD_OPERATIONS : targets
    VERIFICATION_DOCUMENT_UPLOAD_OPERATIONS o|--o| VERIFICATION_DOCUMENTS : publishes
    VERIFICATION_APPLICATIONS ||--o{ VERIFICATION_DECISIONS : records
    USERS ||--o{ VERIFICATION_DECISIONS : decides
```

**Rules:** Keep application history. Only one application per user may be pending. Keep `account_type`, review timestamps, document metadata, and individual reviewer decisions as represented in the diagram. A resubmission may reference the previous application through `previous_application_id`.

## 5. Campaigns and applications

The [V17 campaign schema](database-design.md#71-campaigns) links each campaign to one business profile and one shared category. The [campaign API](../api/campaigns.md) covers owner drafts and reads (C1 and C1-R1), direct publication (C2) and authenticated creator discovery (C3). C4 and C4-R1 add creator applications and read-only applicant management.

```mermaid
erDiagram
    BUSINESS_PROFILES {
        uuid id PK
    }
    CREATOR_PROFILES {
        uuid id PK
    }
    CATEGORIES {
        uuid id PK
        string name
        string slug UK
        boolean is_active
    }
    CAMPAIGNS {
        uuid id PK
        uuid business_profile_id FK
        uuid category_id FK
        bigint version
        string title
        text description
        string category
        bigint budget_minor
        string currency
        int max_creators
        date start_date
        date end_date
        string status
        datetime published_at
        datetime created_at
        datetime updated_at
    }
    APPLICATIONS {
        uuid id PK
        uuid campaign_id FK
        uuid creator_profile_id FK
        bigint proposed_amount_minor "nullable with currency, positive if present"
        string currency "nullable with amount"
        text proposal_message
        string status "default PENDING"
        datetime applied_at
        datetime updated_at
    }
    BUSINESS_PROFILES ||--o{ CAMPAIGNS : creates
    CATEGORIES ||--o{ CAMPAIGNS : classifies
    CAMPAIGNS ||--o{ APPLICATIONS : receives
    CREATOR_PROFILES ||--o{ APPLICATIONS : submits
```

**Current schema.** Ownership is immutable. `category_id` identifies the category, `category` retains historical text and `version` protects draft edits and publication. Applications have a unique `(campaign_id, creator_profile_id)` pair.

**Accepted C2 workflow.** Administrators approve Business Verification applications. Eligible owners with an approved business application publish directly from `DRAFT` to `PUBLISHED` without campaign review. Publication sets `published_at`, increments `version` once and writes a [V7 audit event](database-design.md#112-audit_events) atomically. The event references the campaign through generic `entity_type` and `entity_id` fields without a campaign foreign key. C2 leaves V1–V17 unchanged and adds no review or publication-history table, uniqueness constraint or migration.

**Accepted C3 reads.** [Creator discovery](database-design.md#creator-discovery-reads) traverses existing relationships in one read-only PostgreSQL `REPEATABLE_READ` snapshot.

- The active persisted `CREATOR` must have a `creator_profiles` row for their user UUID. Browsing creates no application or other creator-to-campaign link.
- Follow the campaign’s immutable business profile to its active `BUSINESS_OWNER`. Require a nonblank display name and a correlated `EXISTS` on `verification_applications` matching both owner and profile, type `BUSINESS` and status `APPROVED`. Any such approval qualifies.
- Resolve the V17 category UUID even if inactive. Only `PUBLISHED` rows with `published_at`, canonical text, valid INR budget, capacity and dates qualify. Future starts are visible immediately and the captured India date must be on or before the end date. Invalid historical rows are filtered before paging and counting.

C3 adds no table, relationship, column, index, extension or migration. Expiry does not close campaigns, increment `version`, alter timestamps or generate audit events.

**Accepted C4 relationships.** Each [application](database-design.md#72-applications) references one campaign and one creator profile. Both may have many applications. `uq_applications_campaign_creator` permits only one row per pair across all statuses. V18’s `chk_applications_compensation_pair` allows two nulls or two present values. C4 writes both null, preserving historical compensation and proposal messages.

Submission rechecks C3 visibility and inserts only `PENDING`, without a slot reservation or applicant limit. The same transaction writes a mandatory V7 `CAMPAIGN_APPLICATION_SUBMITTED` event using the persisted UUID and generic `CAMPAIGN_APPLICATION` reference, without a new foreign key. Creator history and owned-campaign applicant reads check current actors and ownership independently of expiry and continued business verification. Historical `ACCEPTED`, `REJECTED` and `WITHDRAWN` remain readable. C4 provides no transitions or automatic collaboration.

**Historical and future scope.** `SUBMITTED_FOR_REVIEW`, `NEEDS_CHANGES`, `PAUSED` and `CLOSED` remain readable by owners only, with no corresponding transitions. Published editing, administrative moderation, reporting, pause, closure, deletion and republication are unsupported. C5 checks both limits on agreement.

## 6. Collaborations and negotiations

Tables: `collaborations`, `offer_versions`, `offer_acceptances`.

```mermaid
erDiagram
    APPLICATIONS {
        uuid id PK
        uuid creator_profile_id FK
        uuid campaign_id FK
    }
    CREATOR_PROFILES {
        uuid id PK
    }
    BUSINESS_PROFILES {
        uuid id PK
    }
    USERS {
        uuid id PK
    }
    COLLABORATIONS {
        uuid id PK
        uuid application_id FK, UK
        uuid creator_profile_id FK
        uuid business_profile_id FK
        uuid current_offer_version_id FK
        string status
        datetime confirmed_at
        datetime completed_at
        datetime reviews_reveal_at
        datetime created_at
        datetime updated_at
    }
    OFFER_VERSIONS {
        uuid id PK
        uuid collaboration_id FK
        uuid parent_version_id FK
        uuid created_by_user_id FK
        int version_number
        bigint amount_minor
        string currency
        jsonb deliverables_snapshot
        date start_date
        date due_date
        int revision_limit
        text usage_rights
        text payment_terms
        datetime expires_at
        datetime created_at
    }
    OFFER_ACCEPTANCES {
        uuid id PK
        uuid offer_version_id FK
        uuid user_id FK
        datetime accepted_at
    }
    APPLICATIONS ||--o| COLLABORATIONS : may_create
    COLLABORATIONS |o--o| OFFER_VERSIONS : current_offer
    CREATOR_PROFILES ||--o{ COLLABORATIONS : participates
    BUSINESS_PROFILES ||--o{ COLLABORATIONS : participates
    COLLABORATIONS ||--o{ OFFER_VERSIONS : has_versions
    OFFER_VERSIONS |o--o{ OFFER_VERSIONS : parent_of
    USERS ||--o{ OFFER_VERSIONS : creates
    OFFER_VERSIONS ||--o{ OFFER_ACCEPTANCES : receives
    USERS ||--o{ OFFER_ACCEPTANCES : accepts
```

**V4 integrity.** Unique `collaborations.application_id` permits at most one collaboration per application. The composite foreign key on `(application_id, creator_profile_id)` references `applications(id, creator_profile_id)` via `uq_applications_id_creator`. A trigger checks the business against the campaign on insert or relevant update. V18 preserves these links.

**[C5 negotiation](../api/campaigns.md#structured-negotiation).** A business owner creates one `NEGOTIATING` collaboration against a pending applicant. Each version belongs to exactly one collaboration. A version can be current for zero or one collaboration and have zero or one parent. V4 composite FKs constrain both optional links to that collaboration. The service appends versions starting at 1 with the immediate predecessor as parent. Only the recipient may counter a live version. After seven calendar days in India either eligible participant may replace it.

Each assent links one user and one version, unique together. Proposing records author assent. Explicit acceptance by the other participant on that exact current unexpired version confirms the collaboration and accepts the application atomically. Decline leaves the application pending and ends negotiation without reopening. V7 audit actor references a user. Generic entity IDs identify collaborations or offer versions without physical FKs. See [audit keys](database-design.md#c5-audit-events).

**Historical integrity.** C5-R1 checks proposer times and current and retained campaign associations. C5-R2 requires absent confirmation and completion timestamps for open negotiations and supported declines. Conflicting completion evidence yields conservative `HISTORICAL` offer state without changing persisted status. Under the campaign lock, [accounting](database-design.md#84-confirmation-and-campaign-budget-transaction) includes valid confirmed, in-progress and completed commitments even when legacy completion time is absent. Applying and negotiating reserve no slot or money.

## 7. Deliverables, submissions, revisions, disputes, and reviews

These schema relationships support future execution. C5 stores structured deliverable terms and revision entitlement only.

Tables: `deliverables`, `deliverable_submissions`, `deliverable_files`, `revision_requests`, `disputes`, `reviews`.

```mermaid
erDiagram
    COLLABORATIONS {
        uuid id PK
    }
    USERS {
        uuid id PK
    }
    DELIVERABLES {
        uuid id PK
        uuid collaboration_id FK
        string title
        text description
        int revision_limit
        datetime created_at
        datetime updated_at
    }
    DELIVERABLE_SUBMISSIONS {
        uuid id PK
        uuid deliverable_id FK
        int version_number
        uuid submitted_by_user_id FK
        text submission_note
        string status
        datetime submitted_at
        datetime review_due_at
        datetime grace_period_ends_at
        datetime reviewed_at
        datetime approved_at
        datetime created_at
    }
    DELIVERABLE_FILES {
        uuid id PK
        uuid submission_id FK
        string object_key
        string file_name
        string content_type
        integer size_bytes
        datetime created_at
    }
    REVISION_REQUESTS {
        uuid id PK
        uuid submission_id FK
        uuid requested_by_user_id FK
        text feedback
        datetime created_at
    }
    DISPUTES {
        uuid id PK
        uuid collaboration_id FK
        uuid deliverable_submission_id FK
        uuid raised_by_user_id FK
        string reason
        text description
        string status
        datetime created_at
        datetime closed_at
    }
    REVIEWS {
        uuid id PK
        uuid collaboration_id FK
        uuid reviewer_user_id FK
        uuid reviewee_user_id FK
        int rating
        text comment
        datetime created_at
    }
    COLLABORATIONS ||--o{ DELIVERABLES : contains
    DELIVERABLES ||--o{ DELIVERABLE_SUBMISSIONS : has_submissions
    DELIVERABLE_SUBMISSIONS ||--o{ DELIVERABLE_FILES : includes
    DELIVERABLE_SUBMISSIONS ||--o| REVISION_REQUESTS : may_receive
    USERS ||--o{ REVISION_REQUESTS : requests
    COLLABORATIONS ||--o{ DISPUTES : may_have
    DELIVERABLE_SUBMISSIONS o|--o{ DISPUTES : may_be_related_to
    USERS ||--o{ DISPUTES : raises
    COLLABORATIONS ||--o{ REVIEWS : receives
    USERS ||--o{ REVIEWS : writes
```

**Rules:** A deliverable is an agreed work item; every resubmission creates a new submission row. Each deliverable has its own revision limit copied from the accepted offer; the MVP maximum is two revision requests per deliverable. A revision request refers to the specific submission being reviewed. Only the business participant can approve or request revisions. Either participant can raise a dispute; an open dispute pauses automatic approval. Business review is five calendar days, reminder on day three, then a two-day grace period; automatic approval after day seven occurs only if no dispute is open. Reviews are double-blind until both participants submit or the reveal deadline expires. One review per reviewer per collaboration; reviews only after completion.

## 8. Payments

These are future workflows. Confirmation creates no payment obligation.

Tables: `payment_obligations`, `payment_attempts`, `provider_webhook_events`.

```mermaid
erDiagram
    COLLABORATIONS {
        uuid id PK
    }
    PAYMENT_OBLIGATIONS {
        uuid id PK
        uuid collaboration_id FK
        bigint amount_minor
        string currency
        string status
        datetime paid_at
        datetime created_at
        datetime updated_at
    }
    PAYMENT_ATTEMPTS {
        uuid id PK
        uuid payment_obligation_id FK
        string provider
        string provider_order_id
        string provider_payment_id
        bigint amount_minor
        string currency
        string status
        datetime created_at
        datetime updated_at
    }
    PROVIDER_WEBHOOK_EVENTS {
        uuid id PK
        uuid payment_attempt_id FK
        string provider
        string provider_event_id
        string event_type
        json payload
        string processing_status
        datetime received_at
        datetime processed_at
        text processing_error
    }
    COLLABORATIONS ||--o| PAYMENT_OBLIGATIONS : has
    PAYMENT_OBLIGATIONS ||--o{ PAYMENT_ATTEMPTS : has_attempts
    PAYMENT_ATTEMPTS o|--o{ PROVIDER_WEBHOOK_EVENTS : may_generate
```

**Rules:** One full-amount payment obligation per collaboration; multiple attempts per obligation. Razorpay Checkout is planned in test mode. Work starts only after payment is verified as captured. Failed attempts do not erase the obligation and may be retried. Enforce unique `(provider, provider_event_id)` for webhook idempotency; retain event type, processing status, receive/process timestamps, and processing error. The webhook's payment-attempt reference may be null when an event cannot yet be associated. No escrow, wallet, split settlement, milestone payments, or automated creator payouts in the MVP; creator payout is manual and outside the platform.

## 9. Platform operations

Tables: `notifications`, `audit_events`, `outbox_events`.

```mermaid
erDiagram
    USERS {
        uuid id PK
    }
    NOTIFICATIONS {
        uuid id PK
        uuid user_id FK
        string type
        string title
        text message
        string reference_type
        uuid reference_id
        boolean is_read
        datetime created_at
    }
    AUDIT_EVENTS {
        uuid id PK
        uuid actor_user_id FK
        string action
        string entity_type
        uuid entity_id
        json metadata
        datetime created_at
    }
    OUTBOX_EVENTS {
        uuid id PK
        string aggregate_type
        uuid aggregate_id
        string event_type
        json payload
        string status
        int retry_count
        datetime available_at
        datetime locked_until
        datetime processed_at
        text last_error
        datetime created_at
    }
    USERS ||--o{ NOTIFICATIONS : receives
    USERS o|--o{ AUDIT_EVENTS : performs
```

**Operations.** Audit history is preserved by application policy. V7 allows a nullable actor and IP and does not enforce universal append-only access or uniqueness. Notification and outbox processing remain future design. Their polymorphic references do not imply domain foreign keys.

## 10. Cross-table integrity rules

1. **Participant consistency:** Collaboration creator/business profiles must match the creator and business profiles on its application and campaign.
2. **Current offer integrity:** `collaborations.current_offer_version_id` must point to an offer version belonging to that collaboration.
3. **Offer acceptance:** Both acceptances required for confirmation must come from the creator and business participants and refer to the same current, unexpired version.
4. **Campaign capacity:** Check budget and creator capacity atomically when mutual acceptance confirms a collaboration. Lock the campaign row during the check and update.
5. **Decline.** C5 sets `CANCELLED` before commitment. Post-confirmation cancellation and rules 6–10 are outside C5.
6. **Payment gate:** Do not move a collaboration to `IN_PROGRESS` until its obligation is marked paid based on a verified captured payment.
7. **Deliverable permissions:** Only the business participant may approve a submission or request revisions. Either participant may raise a dispute.
8. **Revision cap:** The number of revision requests for a deliverable cannot exceed its `revision_limit`.
9. **Automatic approval:** Do not automatically approve while an open dispute exists for the relevant collaboration/submission.
10. **Review eligibility:** Reviews are allowed only after completion and remain hidden until both reviews are submitted or the reveal deadline is reached.

11. **Social account ownership:** A provider account ID is globally unique per platform and cannot be attached to multiple creators.
12. **OAuth transaction safety:** State is hashed, user-bound, short-lived, and single-use; reject expired, replayed, or mismatched callbacks.
13. **Credential separation:** Credentials are stored separately from public social-account data, encrypted at rest, and never returned to clients or logs.
14. **Category assignment:** Every connected social account has exactly one category; category changes require an explicit creator action.
15. **Reconnect/disconnect:** Reconnect the same provider account by updating the existing row; disconnect retains the row and history.

## 11. Table inventory

| Module | Tables | Count |
|---|---|---:|
| Identity and profiles | `users`, `creator_profiles`, `business_profiles`, `creator_platform_profiles`, `creator_portfolio_items` | 5 |
| Categories (V8–V9) | `categories`, `creator_profile_categories` | 2 |
| Social integration (proposed V10) | `creator_platform_credentials`, `social_oauth_transactions` | 2 |
| Verification | `verification_applications`, `verification_documents`, `verification_decisions`, `verification_checklist_versions`, `verification_checklist_items`, `verification_document_upload_operations` | 6 |
| Campaigns and applications | `campaigns`, `applications` | 2 |
| Collaborations and negotiations | `collaborations`, `offer_versions`, `offer_acceptances` | 3 |
| Deliverables, revisions, disputes, reviews | `deliverables`, `deliverable_submissions`, `deliverable_files`, `revision_requests`, `disputes`, `reviews` | 6 |
| Payments | `payment_obligations`, `payment_attempts`, `provider_webhook_events` | 3 |
| Platform operations | `notifications`, `audit_events`, `outbox_events` | 3 |
| **Total** | | **32** |

## 12. Implementation note

The verification diagram summarizes relationships. See [V14](../../backend/src/main/resources/db/migration/V14__add_private_business_verification_document_storage.sql) for partial uniqueness, composite foreign keys and deferred replacement checks. Some social diagram labels predate V10.
