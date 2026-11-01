# Entity Relationship Diagram (ERD)

**Project:** Creator–Business Marketplace  
**Status:** MVP design  
**Related document:** `database-design.md`

This document visualizes the MVP database structure. Diagrams are split by domain for readability on GitHub. The overview shows the main cross-module relationships; domain diagrams show key columns and detailed relationships.

> **Notation:** `||` = exactly one, `o|` = zero or one, `o{` = zero or many, `|{` = one or many. `PK` = primary key, `FK` = foreign key, `UK` = unique.

## 1. Overall relationship overview

```mermaid
erDiagram
    USERS ||--o| CREATOR_PROFILES : has
    USERS ||--o| BUSINESS_PROFILES : owns
    USERS ||--o{ VERIFICATION_APPLICATIONS : submits
    USERS ||--o{ NOTIFICATIONS : receives
    USERS ||--o{ AUDIT_EVENTS : performs
    CREATOR_PROFILES ||--o{ CREATOR_PLATFORM_PROFILES : links
    CREATOR_PROFILES ||--o{ CREATOR_PORTFOLIO_ITEMS : showcases
    CREATOR_PROFILES ||--o{ APPLICATIONS : submits
    BUSINESS_PROFILES ||--o{ CAMPAIGNS : creates
    CAMPAIGNS ||--o{ APPLICATIONS : receives
    APPLICATIONS ||--o| COLLABORATIONS : may_create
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

The detailed diagrams below cover all 25 MVP tables. Some operational records, such as outbox events, identify an aggregate through its type and ID rather than a conventional foreign key.

## 2. Identity and profiles

Tables: `users`, `creator_profiles`, `business_profiles`, `creator_platform_profiles`, `creator_portfolio_items`.

```mermaid
erDiagram
    USERS {
        uuid id PK
        string email UK
        string password_hash
        string role
        boolean is_active
        timestamptz created_at
        timestamptz updated_at
    }
    CREATOR_PROFILES {
        uuid id PK
        uuid user_id FK
        string display_name
        string bio
        string location
        timestamptz created_at
        timestamptz updated_at
    }
    BUSINESS_PROFILES {
        uuid id PK
        uuid user_id FK
        string business_name
        string description
        string website_url
        string location
        timestamptz created_at
        timestamptz updated_at
    }
    CREATOR_PLATFORM_PROFILES {
        uuid id PK
        uuid creator_profile_id FK
        string platform
        string profile_url
        string handle
        bigint follower_count
        timestamptz created_at
        timestamptz updated_at
    }
    CREATOR_PORTFOLIO_ITEMS {
        uuid id PK
        uuid creator_profile_id FK
        string title
        string description
        string media_url
        timestamptz created_at
    }
    USERS ||--o| CREATOR_PROFILES : has
    USERS ||--o| BUSINESS_PROFILES : owns
    CREATOR_PROFILES ||--o{ CREATOR_PLATFORM_PROFILES : links
    CREATOR_PROFILES ||--o{ CREATOR_PORTFOLIO_ITEMS : showcases
```

**Rules:** One role per account in the MVP (`CREATOR`, `BUSINESS_OWNER`, `ADMIN`). A creator account may have one creator profile; a business-owner account may own one business profile. Both profile `user_id` columns are unique foreign keys. Prevent duplicate platform entries for the same creator and platform.

## 3. Verification

Tables: `verification_applications`, `verification_documents`, `verification_decisions`.

```mermaid
erDiagram
    USERS {
        uuid id PK
    }
    VERIFICATION_APPLICATIONS {
        uuid id PK
        uuid user_id FK
        uuid previous_application_id FK
        string status
        string applicant_type
        timestamptz submitted_at
        timestamptz created_at
        timestamptz updated_at
    }
    VERIFICATION_DOCUMENTS {
        uuid id PK
        uuid verification_application_id FK
        string document_type
        string storage_key
        timestamptz uploaded_at
    }
    VERIFICATION_DECISIONS {
        uuid id PK
        uuid verification_application_id FK
        uuid decided_by_user_id FK
        string decision
        string notes
        timestamptz decided_at
    }
    USERS ||--o{ VERIFICATION_APPLICATIONS : submits
    VERIFICATION_APPLICATIONS o|--o{ VERIFICATION_APPLICATIONS : supersedes
    VERIFICATION_APPLICATIONS ||--o{ VERIFICATION_DOCUMENTS : contains
    VERIFICATION_APPLICATIONS ||--o{ VERIFICATION_DECISIONS : records
    USERS ||--o{ VERIFICATION_DECISIONS : decides
```

**Rules:** Keep application history. Only one application per user may be pending. A resubmission may reference the previous application through `previous_application_id`.

## 4. Campaigns and applications

Tables: `campaigns`, `applications`.

```mermaid
erDiagram
    BUSINESS_PROFILES {
        uuid id PK
    }
    CREATOR_PROFILES {
        uuid id PK
    }
    CAMPAIGNS {
        uuid id PK
        uuid business_profile_id FK
        string title
        text description
        bigint total_budget_minor
        string currency
        int max_creators
        string status
        timestamptz submitted_at
        timestamptz published_at
        timestamptz created_at
        timestamptz updated_at
    }
    APPLICATIONS {
        uuid id PK
        uuid campaign_id FK
        uuid creator_profile_id FK
        string status
        text proposal
        bigint proposed_amount_minor
        timestamptz created_at
        timestamptz updated_at
    }
    BUSINESS_PROFILES ||--o{ CAMPAIGNS : creates
    CAMPAIGNS ||--o{ APPLICATIONS : receives
    CREATOR_PROFILES ||--o{ APPLICATIONS : submits
```

**Rules:** Every campaign requires admin approval before publication. Enforce unique `(campaign_id, creator_profile_id)`. Budget and creator capacity are hard limits. Only confirmed, non-cancelled collaborations consume budget and capacity; cancellation releases both in the same transaction.

## 5. Collaborations and negotiations

Tables: `collaborations`, `offer_versions`, `offer_acceptances`.

```mermaid
erDiagram
    APPLICATIONS {
        uuid id PK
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
        uuid application_id FK_UK
        uuid creator_profile_id FK
        uuid business_profile_id FK
        uuid current_offer_version_id FK
        string status
        timestamptz confirmed_at
        timestamptz completed_at
        timestamptz reviews_reveal_at
        timestamptz created_at
        timestamptz updated_at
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
        timestamptz expires_at
        timestamptz created_at
    }
    OFFER_ACCEPTANCES {
        uuid id PK
        uuid offer_version_id FK
        uuid user_id FK
        timestamptz accepted_at
    }
    APPLICATIONS ||--o| COLLABORATIONS : may_create
    CREATOR_PROFILES ||--o{ COLLABORATIONS : participates
    BUSINESS_PROFILES ||--o{ COLLABORATIONS : participates
    COLLABORATIONS ||--o{ OFFER_VERSIONS : has_versions
    OFFER_VERSIONS o|--o{ OFFER_VERSIONS : supersedes
    USERS ||--o{ OFFER_VERSIONS : creates
    OFFER_VERSIONS ||--o{ OFFER_ACCEPTANCES : receives
    USERS ||--o{ OFFER_ACCEPTANCES : accepts
```

**Rules:** A collaboration is created when a business accepts an application and begins in `NEGOTIATING`. Each offer/counteroffer is a new immutable version; `version_number` is unique per collaboration. The current-offer pointer must reference a version belonging to that collaboration. The offer creator and both acceptors must be participants. Both participants must explicitly accept the same current, unexpired version before confirmation. Default offer expiry is seven calendar days. The accepted offer's revision limit is copied to each deliverable.

## 6. Deliverables, submissions, revisions, disputes, and reviews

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
        int revision_count
        timestamptz due_at
        string status
        timestamptz created_at
        timestamptz updated_at
    }
    DELIVERABLE_SUBMISSIONS {
        uuid id PK
        uuid deliverable_id FK
        int submission_number
        text submission_note
        string status
        timestamptz submitted_at
        timestamptz review_deadline_at
        timestamptz approved_at
    }
    DELIVERABLE_FILES {
        uuid id PK
        uuid deliverable_submission_id FK
        string storage_key
        string original_filename
        string content_type
        bigint size_bytes
        timestamptz created_at
    }
    REVISION_REQUESTS {
        uuid id PK
        uuid deliverable_submission_id FK_UK
        uuid requested_by_user_id FK
        text feedback
        timestamptz requested_at
    }
    DISPUTES {
        uuid id PK
        uuid collaboration_id FK
        uuid deliverable_submission_id FK
        uuid raised_by_user_id FK
        string reason
        text description
        string status
        timestamptz created_at
        timestamptz closed_at
    }
    REVIEWS {
        uuid id PK
        uuid collaboration_id FK
        uuid reviewer_user_id FK
        uuid reviewee_user_id FK
        int rating
        text comment
        timestamptz created_at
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

## 7. Payments

Tables: `payment_obligations`, `payment_attempts`, `provider_webhook_events`.

```mermaid
erDiagram
    COLLABORATIONS {
        uuid id PK
    }
    PAYMENT_OBLIGATIONS {
        uuid id PK
        uuid collaboration_id FK_UK
        bigint amount_minor
        string currency
        string status
        timestamptz due_at
        timestamptz paid_at
        timestamptz created_at
        timestamptz updated_at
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
        timestamptz created_at
        timestamptz updated_at
    }
    PROVIDER_WEBHOOK_EVENTS {
        uuid id PK
        uuid payment_attempt_id FK
        string provider
        string provider_event_id
        jsonb payload
        string status
        timestamptz received_at
        timestamptz processed_at
    }
    COLLABORATIONS ||--o| PAYMENT_OBLIGATIONS : has
    PAYMENT_OBLIGATIONS ||--o{ PAYMENT_ATTEMPTS : has_attempts
    PAYMENT_ATTEMPTS o|--o{ PROVIDER_WEBHOOK_EVENTS : may_generate
```

**Rules:** One full-amount payment obligation per collaboration; multiple attempts per obligation. Razorpay Checkout is used in test mode. Work starts only after payment is verified as captured. Failed attempts do not erase the obligation and may be retried. Enforce unique `(provider, provider_event_id)` for webhook idempotency. No escrow, wallet, split settlement, milestone payments, or automated creator payouts in the MVP; creator payout is manual and outside the platform.

## 8. Platform operations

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
        jsonb data
        timestamptz read_at
        timestamptz created_at
    }
    AUDIT_EVENTS {
        uuid id PK
        uuid actor_user_id FK
        string action
        string entity_type
        uuid entity_id
        jsonb metadata
        timestamptz created_at
    }
    OUTBOX_EVENTS {
        uuid id PK
        string aggregate_type
        uuid aggregate_id
        string event_type
        jsonb payload
        string status
        int retry_count
        timestamptz available_at
        timestamptz locked_until
        timestamptz processed_at
        timestamptz created_at
    }
    USERS ||--o{ NOTIFICATIONS : receives
    USERS o|--o{ AUDIT_EVENTS : performs
```

**Rules:** Notifications are user-scoped and support read/unread state. Audit events are append-only. Outbox events are written in the same transaction as the business change. A PostgreSQL-backed worker processes events with retries and lease/lock support; RabbitMQ is deferred. `aggregate_type` and `aggregate_id` are intentionally polymorphic, not conventional foreign keys.

## 9. Cross-table integrity rules

1. **Participant consistency:** Collaboration creator/business profiles must match the creator and business profiles on its application and campaign.
2. **Current offer integrity:** `collaborations.current_offer_version_id` must point to an offer version belonging to that collaboration.
3. **Offer acceptance:** Both acceptances required for confirmation must come from the creator and business participants and refer to the same current, unexpired version.
4. **Campaign capacity:** Check budget and creator capacity atomically when mutual acceptance confirms a collaboration. Lock the campaign row during the check and update.
5. **Cancellation:** Set `CANCELLED` and release budget commitment and creator slot in the same transaction.
6. **Payment gate:** Do not move a collaboration to `IN_PROGRESS` until its obligation is marked paid based on a verified captured payment.
7. **Deliverable permissions:** Only the business participant may approve a submission or request revisions. Either participant may raise a dispute.
8. **Revision cap:** The number of revision requests for a deliverable cannot exceed its `revision_limit`.
9. **Automatic approval:** Do not automatically approve while an open dispute exists for the relevant collaboration/submission.
10. **Review eligibility:** Reviews are allowed only after completion and remain hidden until both reviews are submitted or the reveal deadline is reached.

## 10. Table inventory

| Module | Tables | Count |
|---|---|---:|
| Identity and profiles | `users`, `creator_profiles`, `business_profiles`, `creator_platform_profiles`, `creator_portfolio_items` | 5 |
| Verification | `verification_applications`, `verification_documents`, `verification_decisions` | 3 |
| Campaigns and applications | `campaigns`, `applications` | 2 |
| Collaborations and negotiations | `collaborations`, `offer_versions`, `offer_acceptances` | 3 |
| Deliverables, revisions, disputes, reviews | `deliverables`, `deliverable_submissions`, `deliverable_files`, `revision_requests`, `disputes`, `reviews` | 6 |
| Payments | `payment_obligations`, `payment_attempts`, `provider_webhook_events` | 3 |
| Platform operations | `notifications`, `audit_events`, `outbox_events` | 3 |
| **Total** | | **25** |

## 11. Implementation note

This ERD is a logical design aid and must remain consistent with `database-design.md`. Exact SQL types, nullability, check constraints, indexes, delete behavior, and composite foreign keys must be finalized in Flyway migration scripts. A visual Mermaid relationship is not a substitute for implementing and testing the corresponding database constraint or transactional invariant.
