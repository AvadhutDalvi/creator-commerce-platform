# Campaigns API

The [accepted campaign backend](../development-status.md#campaigns-and-roadmap) supports owner draft management and reads (C1 and C1-R1), direct publication (C2), [creator discovery](#creator-campaign-discovery) (C3) and [campaign applications](#campaign-applications) (C4 and C4-R1), followed by [structured negotiation and confirmation](#structured-negotiation) (C5 including R1 and R2). Administrators approve Business Verification applications. Individual campaigns do not require administrator approval.

Send `Authorization: Bearer <JWT>` on every request. Across 25 endpoints the 14 `/api/business/` routes require `BUSINESS_OWNER` and the 11 singular `/api/creator/` routes require `CREATOR`. All check persisted identity. The first 12 routes cover C1–C4. The [13 negotiation endpoints](#structured-negotiation) follow the application contract.

| Method | Path | Success | Response data |
| --- | --- | --- | --- |
| POST | `/api/business/campaigns` | 201 | Newly created draft detail |
| GET | `/api/business/campaigns` | 200 | Page of owned campaign summaries |
| GET | `/api/business/campaigns/{campaignId}` | 200 | Owned campaign detail |
| PUT | `/api/business/campaigns/{campaignId}` | 200 | Updated draft detail |
| POST | `/api/business/campaigns/{campaignId}/publish` | 200 | Published campaign detail |
| GET | `/api/creator/campaigns` | 200 | Page of discoverable campaign summaries |
| GET | `/api/creator/campaigns/{campaignId}` | 200 | Discoverable campaign detail |
| POST | `/api/creator/campaigns/{campaignId}/applications` | 201 | Created application |
| GET | `/api/creator/applications` | 200 | Page of own application summaries |
| GET | `/api/creator/applications/{applicationId}` | 200 | Own application detail |
| GET | `/api/business/campaigns/{campaignId}/applications` | 200 | Page of applicant summaries |
| GET | `/api/business/campaigns/{campaignId}/applications/{applicationId}` | 200 | Applicant detail for this campaign |

Use a campaign UUID for `{campaignId}`. For business requests, the backend derives the business profile from the authenticated user. Ownership is immutable. The two owner campaign reads (list and detail) include all persisted statuses, even when a category has since become inactive. Only `DRAFT` is editable. See the [persisted statuses and V17 schema](../database/database-design.md#71-campaigns).

## Eligibility

The following rules assume an authenticated owner with a business profile. Ownership, campaign state, category, content and applicable version checks still apply. The first four rows assume no earlier business approval.

| Business condition | Create or edit draft | Publish |
| --- | --- | --- |
| Verification not started | Allowed | Denied |
| Verification draft | Allowed | Denied |
| Pending or historical `NEEDS_CHANGES` | Allowed | Denied |
| Rejected without prior approval | Allowed | Denied |
| Any approved business application | Allowed | Allowed |
| Inactive or demoted account | Denied | Denied |

Publication requires a persisted active `BUSINESS_OWNER` and at least one committed `APPROVED` application of type `BUSINESS` for the authenticated owner's profile. Historical approvals count even without a managed submission or a currently active checklist. A later non-approved record does not cancel eligibility. Creator approvals and other businesses' approvals do not qualify.

An uncommitted approval is invisible to the eligibility query. If approval commits after a negative check, the request remains denied and a fresh request can succeed. Future revocation or suspension would require reassessing synchronization of this check.

## Create or replace a draft

Send `Content-Type: application/json`. Draft creation requires all eight editable fields. PUT replaces the complete form and requires a ninth field, `version`, in the same JSON object.

| Field | Required value |
| --- | --- |
| `title` | Nonblank string, 1–200 Unicode code points after trimming |
| `description` | Nonblank string, 1–5,000 Unicode code points after trimming |
| `categoryId` | UUID of one active shared category |
| `budgetMinor` | Integer from 1 paisa through 1,000,000,000 paise (INR 10,000,000), inclusive |
| `currency` | Exactly `INR` |
| `maxCreators` | Integer from 1 through 100 |
| `startDate`, `endDate` | Valid ISO dates (`YYYY-MM-DD`). End must be on or after start. Same-day campaigns and past dates are permitted for drafts. |
| `version` | Required for PUT and publication, omitted on creation. Nonnegative signed 64-bit integer matching the current campaign version |

Use JSON integer literals. Numeric strings, decimals, scientific notation and overflow are rejected. The parser rejects missing, unknown or duplicate fields, malformed JSON and trailing JSON values. Omit server-controlled fields such as IDs, ownership, status, moderation and timestamps. A category that became inactive must be replaced with an active selection before saving.

### POST example

Substitute an active category ID from the target catalog for the illustrative UUID.

```json
{
  "title": "Product launch",
  "description": "Create a product demonstration video.",
  "categoryId": "8c46f18d-dfc6-4383-b290-b930b55666c5",
  "budgetMinor": 5000000,
  "currency": "INR",
  "maxCreators": 5,
  "startDate": "2027-02-01",
  "endDate": "2027-02-28"
}
```

The server creates a `DRAFT` with version `0` and `publishedAt` set to null. Draft creation has no idempotency guarantee. After an uncertain response, check the owner's list before retrying because another create request can produce a separate draft.

### PUT example

Send the last observed version for the campaign in the URL. This example changes the budget of a version-zero draft.

```json
{
  "title": "Product launch",
  "description": "Create a product demonstration video.",
  "categoryId": "8c46f18d-dfc6-4383-b290-b930b55666c5",
  "budgetMinor": 6000000,
  "currency": "INR",
  "maxCreators": 5,
  "startDate": "2027-02-01",
  "endDate": "2027-02-28",
  "version": 0
}
```

A material edit increments the version. An unchanged valid PUT with the current version returns 200 and preserves both `version` and `updatedAt`. On a stale edit, retrieve the latest detail and reconcile the changes before resubmitting.

## Publish a campaign

```http
POST /api/business/campaigns/{campaignId}/publish
Authorization: Bearer <JWT>
Content-Type: application/json
```

```json
{
  "version": 0
}
```

Send exactly one field, `version`, matching the last observed version. It must be a nonnegative JSON integer representable as a Java `long`. Missing, null, negative, fractional, scientific-notation, string, boolean, array, object and overflowing values are rejected. Duplicate, unknown or extra keys, empty bodies, malformed JSON and trailing content are rejected. The URL supplies the campaign UUID. The backend derives identity from authentication, loads the saved campaign and controls status and time.

**Publication checks.** The service revalidates the locked campaign against the [complete draft field rules](#create-or-replace-a-draft), including valid Unicode, an active category, INR budget, creator capacity and date ordering. Text that would change when trimmed and historical values outside the rules return 400 without silent correction. Correct editable fields using the complete draft PUT, then publish with the returned version. Valid legacy category text is preserved.

The start date must be today or later in `Asia/Kolkata`. Past dates remain valid for drafts. The server samples one UTC instant at microsecond precision after acquiring the relevant locks. Same-day campaigns are valid. A future start date **publishes immediately** and leaves the work dates unchanged.

**Example success.** HTTP 200 returns the existing `ApiResponse<CampaignResponse>`. This example publishes the original version-zero draft without the illustrative PUT.

```json
{
  "success": true,
  "message": "Campaign published",
  "data": {
    "id": "2d326421-54bc-454d-8b17-e611b944c389",
    "title": "Product launch",
    "description": "Create a product demonstration video.",
    "category": {
      "id": "8c46f18d-dfc6-4383-b290-b930b55666c5",
      "name": "Technology",
      "slug": "technology",
      "active": true
    },
    "budgetMinor": 5000000,
    "currency": "INR",
    "maxCreators": 5,
    "startDate": "2027-02-01",
    "endDate": "2027-02-28",
    "status": "PUBLISHED",
    "version": 1,
    "createdAt": "2027-01-30T10:00:00Z",
    "updatedAt": "2027-01-31T18:30:00.123500Z",
    "publishedAt": "2027-01-31T18:30:00.123456Z"
  },
  "timestamp": "2027-01-31T18:30:00.124Z"
}
```

The only publication transition is `DRAFT` → `PUBLISHED`. Success sets `publishedAt` and increments the version exactly once. The existing update callback sets `updatedAt` independently. The timestamps may differ. Content, creation time and ownership remain unchanged. Owner GETs still work and PUT is prohibited. Historical `SUBMITTED_FOR_REVIEW`, `NEEDS_CHANGES`, `PAUSED` and `CLOSED` remain readable without corresponding C2 transitions.

Repeated publication returns 409 even with the latest version. After an uncertain response, check owner detail before retrying. A draft with a non-null `publishedAt` also conflicts. `Long.MAX_VALUE` (9223372036854775807) is valid input, but a campaign already at that version returns 409 because it cannot increment again.

## Responses and pagination

The following fields, pagination and errors apply to the **five C1 and C2 business-owner endpoints**. The `ApiResponse` envelope has `success` (boolean), `message` (string), `data` (operation result or null on error) and `timestamp` (instant).

- **Detail** returns `id` (UUID), `title`, `description`, `category`, `budgetMinor`, `currency`, `maxCreators`, `startDate`, `endDate`, `status`, `version`, `createdAt`, `updatedAt` and nullable `publishedAt`. Campaign timestamps include an offset. The nested `category` contains `id` (UUID), `name`, `slug` and `active` (boolean).
- **Page** returns `items` (array of summaries), `page`, `size`, `totalElements` and `totalPages`. Each summary contains the detail fields except `description` and `publishedAt`. An empty page has `items: []`.

`GET /api/business/campaigns?page=0&size=20` uses the defaults. Page numbers start at zero. Size must be 1–100 and the offset (`page × size`) must fit a nonnegative signed 32-bit integer. Results and totals are owner-scoped. Ordering is `createdAt DESC, id DESC`.

| HTTP | Meaning |
| --- | --- |
| 400 | Empty, malformed or invalid JSON, invalid UUID or pagination, invalid version representation, invalid saved fields or past start at publication, or unknown or inactive category on a write |
| 401 | Missing or invalid authentication |
| 403 | Wrong role, missing persisted account, inactive account or ineligible persisted role, or publication without approved Business Verification |
| 404 | Missing business profile, missing campaign or campaign owned by another business |
| 409 | Non-draft update or publication, stale version, optimistic conflict, repeated publication, inconsistent publication timestamp or exhausted publication version |
| 413 | Request body exceeds 65,536 bytes on creation, update or publication |
| 415 | Unsupported request media type for POST or PUT |
| 500 | Unexpected internal failure with a sanitized message |

## Request handling and transactions

**Business-owner path.** The [campaign module](../../backend/src/main/java/com/creatorcommerce/platform/campaign/) runs inside the Spring Boot modular monolith. JWT authentication and role authorization precede the controller's body read. For draft creation, replacement and publication, `BusinessCampaignController` via `CampaignRequestBodyReader` rejects a declared length over **65,536 bytes** before opening the stream. It independently reads at most **65,537 bytes** to detect overflow, including unknown-length and chunked bodies. Exactly 65,536 bytes are allowed. Overflow returns 413 in the API envelope before JSON parsing or mutation. This application limit leaves proxy limits, network buffering, connection draining, rate limiting and slow-client protection to infrastructure.

The create, update and publication request DTOs parse and validate the complete body before the write transaction. `CampaignActorResolver` checks the principal UUID and authority, reloads the active business owner through the identity module and resolves the associated business profile. `CampaignRepository` scopes reads and write locks to that profile. `CampaignMapper` builds detail and summary DTOs within the transaction.

1. **Create.** `CampaignDraftService` resolves the owner, refreshes the account and profile under shared locks and rechecks their eligibility and relationship. It locks and refreshes the selected category from the shared catalog and checks activity. The `Campaign` entity sets `DRAFT`. The service saves, flushes and maps the result.
2. **Update.** After resolving the owner, the service write-locks and refreshes the owned campaign first. It then refreshes the account and profile under shared locks, revalidates ownership, checks `DRAFT` and compares the expected version. Only then does it lock and validate the selected active category. The entity replaces editable fields under JPA `@Version` protection. The service flushes before mapping the result.
3. **Read.** `CampaignQueryService` opens a read-only PostgreSQL `REPEATABLE_READ` transaction for each detail or list request. Actor, profile, campaign and category reads share one snapshot, including page content and count. A GET already in progress can return the coherent earlier state after concurrent account revocation. A subsequent request checks eligibility again.
4. **Publish.** After bounded parsing of `PublishCampaignRequest`, `CampaignPublicationService` uses an ordinary read-write transaction (verified with PostgreSQL `READ COMMITTED`). It resolves the owner, write-locks and refreshes the owned campaign, refreshes the account and profile under shared locks and rechecks ownership. It queries approval without locking verification rows. An unverified owner gets 404 for a foreign campaign and 403 for their own. Draft state, publication timestamp, expected version and increment capacity are checked before content.

   **Publication commit.** `CampaignCategoryGuard` takes a compatible shared lock, refreshes the category and checks activity. The service validates saved fields before `CampaignPublicationTime` evaluates the India date. `Campaign.publish` performs the transition. Hibernate flushes the campaign, then `CampaignPublicationAudit` writes the [mandatory V7 event](../database/database-design.md#112-audit_events). The service maps the detail before commit. An audit failure rolls back publication.

## Creator campaign discovery

Both GETs use singular `/api/creator/`. The public profile lookup under `/api/creators/` is a separate route. Discovery is authenticated and read-only.

**Who can browse.** The JWT must establish `CREATOR` authority and a valid principal UUID. `CampaignCreatorResolver` rechecks that the user exists, remains active, still has role `CREATOR` and has a creator profile. A stale role claim cannot grant access. Creator Verification, YouTube or Instagram connections, assigned categories, optional profile fields and social statistics are unnecessary.

**What appears.** Listing, matching count and detail share the same [database visibility rules](../database/database-design.md#creator-discovery-reads). Only `PUBLISHED` campaigns with a publication timestamp qualify. Drafts and historical `SUBMITTED_FOR_REVIEW`, `NEEDS_CHANGES`, `PAUSED` and `CLOSED` campaigns stay hidden.

- The owning profile must resolve to an active `BUSINESS_OWNER`. Any approved `BUSINESS` application matching both profile and owner UUIDs qualifies, even after a later rejection. Creator approvals and other businesses’ approvals do not count. Subsequent snapshots hide campaigns after deactivation or demotion. Reactivation can restore eligibility.
- The authoritative category must exist. Unlike draft creation, replacement and publication, discovery allows an inactive category and returns its current `active` flag. The legacy label has no effect. A missing or whitespace-only business name excludes the campaign. Valid names are returned as stored, without a personal-name or contact fallback.
- Stored title and description must already satisfy C1 trimming and length rules (1–200 and 1–5,000 Unicode code points respectively). INR budget must be 1–1,000,000,000 paise and capacity 1–100. Invalid historical content is excluded before pagination and counting, without repair.
- Dates must fall in years 0001–9999 with end on or after start. Future starts are visible immediately. Work in progress remains visible through the end date in `Asia/Kolkata`. Expired campaigns disappear without automatic closure or changes to campaign, verification or audit data.

### List discoverable campaigns

```http
GET /api/creator/campaigns
GET /api/creator/campaigns?page=0&size=20
GET /api/creator/campaigns?page=0&size=20&categoryId=8c46f18d-dfc6-4383-b290-b930b55666c5&search=product
```

| Optional parameter | Default | Constraints |
| --- | --- | --- |
| `page` | 0 | Nonnegative ASCII decimal integer |
| `size` | 20 | ASCII decimal integer from 1 to 50 |
| `categoryId` | Absent | Canonical UUID, either letter case. An unknown UUID matches nothing. An inactive category may match. |
| `search` | Absent | Up to 200 normalized Unicode code points |

Supply each parameter at most once. Repeated parameter names, even with identical values, unknown parameters and blank category or pagination values return 400. For `page` and `size`, leading zeros are valid. Signs, whitespace, fractions, scientific notation, non-ASCII digits and integer overflow are invalid. The server widens the multiplication before checking **page × size ≤ 10,000**. Page 200 at size 50 is valid and page 201 at size 50 is invalid. The bound limits the starting offset. Matching totals can exceed 10,000.

Search matches a case-insensitive **literal substring of the title**. C1 edge whitespace is removed first. Empty normalized input disables search. Ordinary internal spaces are preserved. The parser rejects unpaired surrogates and remaining ISO controls (U+0000–001F and U+007F–009F), including embedded NUL. The servlet container may reject malformed transport input earlier.

PostgreSQL applies `strpos(lower(c.title), lower(?::text)) > 0` with a bound search value. Percent, underscore, backslash and quotes are literal. Matching follows database lowercase and collation behavior, without accent folding, Unicode normalization or universal case folding. Description, business name and legacy category text are excluded. Both filters must match when supplied together.

```sql
ORDER BY c.published_at DESC, c.id DESC
```

Publication time comes first and UUID breaks ties. Ordering is deterministic within a request. Catalog changes may shift results between requests. A valid page beyond the results returns 200 with empty `items`, the requested page and size, and the actual matching totals.

**Listing success · HTTP 200.** The following examples use the campaign from the publication example.

```json
{
  "success": true,
  "message": "Campaigns retrieved",
  "data": {
    "items": [
      {
        "id": "2d326421-54bc-454d-8b17-e611b944c389",
        "title": "Product launch",
        "businessName": "Example Technologies",
        "category": {
          "id": "8c46f18d-dfc6-4383-b290-b930b55666c5",
          "name": "Technology",
          "slug": "technology",
          "active": true
        },
        "budgetMinor": 5000000,
        "currency": "INR",
        "maxCreators": 5,
        "startDate": "2027-02-01",
        "endDate": "2027-02-28",
        "publishedAt": "2027-01-31T18:30:00.123456Z"
      }
    ],
    "page": 0,
    "size": 20,
    "totalElements": 1,
    "totalPages": 1
  },
  "timestamp": "2027-02-01T09:00:00Z"
}
```

**No matches · HTTP 200**

```json
{
  "success": true,
  "message": "Campaigns retrieved",
  "data": {
    "items": [],
    "page": 0,
    "size": 20,
    "totalElements": 0,
    "totalPages": 0
  },
  "timestamp": "2027-02-01T09:00:00Z"
}
```

### Retrieve a discoverable campaign

```http
GET /api/creator/campaigns/2d326421-54bc-454d-8b17-e611b944c389
```

Use a canonical campaign UUID. Detail accepts no application-defined query parameters.

**Detail success · HTTP 200**

```json
{
  "success": true,
  "message": "Campaign retrieved",
  "data": {
    "id": "2d326421-54bc-454d-8b17-e611b944c389",
    "title": "Product launch",
    "businessName": "Example Technologies",
    "category": {
      "id": "8c46f18d-dfc6-4383-b290-b930b55666c5",
      "name": "Technology",
      "slug": "technology",
      "active": true
    },
    "budgetMinor": 5000000,
    "currency": "INR",
    "maxCreators": 5,
    "startDate": "2027-02-01",
    "endDate": "2027-02-28",
    "publishedAt": "2027-01-31T18:30:00.123456Z",
    "description": "Create a product demonstration video."
  },
  "timestamp": "2027-02-01T09:00:00Z"
}
```

**Unavailable campaign · HTTP 404**

```json
{
  "success": false,
  "message": "Campaign not found",
  "data": null,
  "timestamp": "2027-02-01T09:00:00Z"
}
```

### Creator response fields and privacy

The `ApiResponse` envelope contains `success`, `message`, `data` and `timestamp`. Listing returns `Campaigns retrieved` and detail returns `Campaign retrieved`.

| Data | Exact fields |
| --- | --- |
| Page | `items`, `page`, `size`, `totalElements`, `totalPages` |
| Summary | `id`, `title`, `businessName`, `category`, `budgetMinor`, `currency`, `maxCreators`, `startDate`, `endDate`, `publishedAt` |
| Detail | All summary fields plus `description` |
| Category | `id`, `name`, `slug`, `active` |

`budgetMinor` is the complete campaign budget in paise. `maxCreators` is configured capacity. Neither guarantees individual compensation or indicates remaining positions.

The DTOs omit owner, business-profile and creator identifiers, private contacts, verification data and evidence, social credentials, version, internal ownership, historical category text, creation and modification timestamps and audit metadata. Business-authored text can itself contain sensitive information. Field selection provides no content moderation.

### Creator HTTP results and caching

| HTTP | Meaning |
| --- | --- |
| 200 | Successful listing or detail |
| 400 | Invalid parameters, search, pagination or UUID |
| 401 | Missing, invalid or expired authentication |
| 403 | Unauthorized role or ineligible persisted account |
| 404 | Missing creator profile or unavailable campaign. Eligible creators receive `Campaign not found` for both nonexistent and hidden campaigns, without eligibility details. |
| 500 | Sanitized unexpected failure |

Both successful GETs explicitly set the following header.

```http
Cache-Control: private, no-store, max-age=0
```

Errors rely on existing Spring Security defaults. Embedded HTTP checks observed `no-store` on the exercised errors.

### Discovery transaction

After method authorization and parsing, `CampaignDiscoveryService` checks persisted eligibility, captures one India business date, queries the catalog and maps DTOs in a read-only PostgreSQL `REPEATABLE_READ` transaction. Content and count use the same snapshot, date and filters. A request in flight can finish on its earlier view after a concurrent commit. A fresh request sees changes committed before its snapshot.

## Campaign applications

### Access and eligibility

All five C4 routes require a valid principal UUID, the matching authority, an existing active account with the same persisted role and its associated profile. A JWT claim alone cannot establish access. Use canonical UUIDs for both path identifiers.

| Operation | Current C3 visibility required | Server-enforced scope |
| --- | --- | --- |
| Creator POST | Yes | Creator profile resolved from the principal, campaign from the URL |
| Creator list and detail | No | Only the caller’s own applications |
| Business applicant list | No | Campaign owned by the caller’s business profile |
| Business applicant detail | No | Owned campaign and application belonging to that campaign |

Submission rechecks the complete [discovery predicate](#creator-campaign-discovery) even after a successful GET. Creator Verification, YouTube or other social connections, categories and extra profile completeness are unnecessary. One application is allowed per creator profile and campaign across **all** statuses. An eligible first submission returns 201, an eligible duplicate 409. A hidden campaign returns 404 even on retry.

Historical reads survive expiry, campaign status changes and loss of discovery or Business Verification eligibility. Creators retain their own history even if the publisher is deactivated. The requesting business owner must still be active and own the campaign. Continued Business Verification approval is unnecessary.

### Submit an application

`POST /api/creator/campaigns/{campaignId}/applications` requires `Content-Type: application/json` and one object. Only `message` is permitted. Identity, ownership, IDs, status, timestamps, compensation and currency cannot be supplied.

```json
{
  "message": "I would like to collaborate with your business."
}
```

Both `{}` and `{"message": null}` are valid. An empty body, root null, other non-object roots, unknown or duplicate properties, trailing JSON and non-string non-null values are invalid.

1. Authentication and method-role authorization precede application body reading. After path and parameter checks, the reader rejects declared lengths above 65,536 bytes and reads at most 65,537 bytes to detect overflow, including chunked input. Exactly 65,536 bytes are allowed. Oversized input returns 413 even if malformed. This limit bounds body bytes only. Process memory, infrastructure buffering and slow-client handling are separate concerns.
2. C4-R1’s `CreateCampaignApplicationRequest` decodes the entire bounded array with Java’s UTF-8 decoder set to `REPORT` for malformed and unmappable input. Literal NUL is rejected before Jackson can auto-detect ordinary UTF-16 or UTF-32 JSON. The shared strict parser receives the original bytes, preserving valid UTF-8 BOM support. The shared reader, parser, Jackson dependencies and C1/C2 encoding behavior were unchanged by C4-R1.
3. Validate decoded plain text, including JSON escapes. Reject NUL and malformed surrogates. Convert CRLF and lone CR to LF. Trim C1 edge characters (Java whitespace, space characters and U+0085). Omitted, null, empty and whitespace-only messages persist as null. Preserve internal spaces, tabs and LF. Reject other remaining ISO controls. Allow at most **1,000 normalized Unicode code points**, including supplementary characters. This limit applies to new requests only.
4. Only valid requests reach the submission service. Malformed UTF-8 returns 400 with `Invalid campaign application request`. Reviewed fixed-length and chunked regressions found no resulting application or submission audit writes.

**Illustrative 201 response** in the shared `ApiResponse<T>` envelope

```json
{
  "success": true,
  "message": "Campaign application submitted",
  "data": {
    "id": "6e4104ca-54cc-47be-a7c1-d8b6a946bc53",
    "campaignId": "2d326421-54bc-454d-8b17-e611b944c389",
    "status": "PENDING",
    "message": "I would like to collaborate with your business.",
    "appliedAt": "2027-02-02T09:00:00.123456Z"
  },
  "timestamp": "2027-02-02T09:00:00.140Z"
}
```

All five successes set `Cache-Control: private, no-store, max-age=0`. Creation also sets `Location: /api/creator/applications/{applicationId}` using the persisted ID, here `/api/creator/applications/6e4104ca-54cc-47be-a7c1-d8b6a946bc53`.

### Response fields and privacy

| Operation | Envelope message | Exact data fields (item fields for lists) |
| --- | --- | --- |
| Create | Campaign application submitted | `id`, `campaignId`, `status`, `message`, `appliedAt` |
| Creator list | Campaign applications retrieved | `id`, `campaignId`, `campaignTitle`, `businessName`, `status`, `appliedAt` |
| Creator detail | Campaign application retrieved | Creator summary plus `message` |
| Business list | Campaign applicants retrieved | `id`, `campaignId`, `creator`, `status`, `appliedAt` |
| Business detail | Campaign applicant retrieved | Business summary plus `message` |

`id` is the application UUID. `appliedAt` is an offset timestamp. The nullable application message appears only on creation and detail. Summaries omit it. Current presentation fields can change without removing historical rows. No application-time profile snapshots are stored.

- Unavailable, blank or unsuitable campaign titles and unavailable or blank business names may be null. An inactive or demoted publisher hides the business name.
- `creator` is null for unavailable, inactive or demoted applicants. Otherwise it contains only nullable `username` and `profileImageUrl`.
- No user UUIDs, private contact fields, verification information or documents, OAuth tokens, provider account IDs, compensation, currency, social statistics, bio, location, categories, internal audit or mutation metadata are returned. Free text can contain personal information supplied voluntarily.

### Application pagination

Only the two lists accept query parameters. `page` defaults to 0 and `size` to 20. Use nonnegative ASCII decimal integers, including leading zeros. Size must be 1–50 and `page × size` at most 10,000 inclusive. Repeated or unknown keys, invalid numbers, overflow and excessive offsets return 400. Details and POST reject all application-defined query parameters.

List data contains exactly `items`, `page`, `size`, `totalElements` and `totalPages`. Results use `ORDER BY a.applied_at DESC, a.id DESC` with UUID as deterministic tie-breaker. Exact scoped counts and long-integer ceiling division (`Math.ceilDiv`) give safe totals. Empty and beyond-range pages return 200 with an empty array and matching totals. No search, custom sorting, status filters or ranking. Additional indexes and representative-load optimization remain deferred.

### Application errors

| HTTP | Condition and domain message where applicable |
| --- | --- |
| 400 | Invalid UUID, query parameters, body or UTF-8 — `Invalid campaign application request` |
| 401 | Missing, invalid or expired JWT |
| 403 | Wrong authority or missing, inactive or demoted persisted account |
| 404 | `Creator profile not found` or `Business profile not found` |
| 404 | `Campaign not found` for unknown or hidden submission targets and missing or foreign campaigns on applicant lists |
| 404 | `Campaign application not found` for unavailable or foreign details, including campaign/application mismatches |
| 409 | `Campaign application already exists` for the targeted eligible duplicate |
| 413 | `Campaign request exceeds 65536 bytes` |
| 415 | `Unsupported media type` |
| 500 | Unexpected persistence or audit failure — `An unexpected error occurred` |

Transport rejection and MVC mapping can precede controller checks. These rules do not specify universal precedence for simultaneous failures.

### Application transactions and lifecycle

`CampaignApplicationSubmissionService` resolves the creator in read-write `READ_COMMITTED`, takes a shared campaign lock, locks users in UUID order then creator and business profiles, and revalidates participants under lock. Shared locks allow different creators to apply concurrently. They do not guarantee deadlock freedom.

After these waits and before conditional insertion, the server captures one UTC instant truncated to microseconds. It supplies the `Asia/Kolkata` date, both application timestamps and the audit timestamp. A subsequent uniqueness wait neither resets expiry evaluation nor changes that instant. It does not establish commit order.

The [conditional insert and mandatory audit](../database/database-design.md#72-applications) commit atomically. Only the campaign/creator conflict maps to 409. Each historical GET uses one read-only `REPEATABLE_READ` snapshot for identity, ownership, projections and applicable counts. Separate requests may differ. Reads produce no submission event.

Applying creates a `PENDING` row without compensation and reserves no slot. `maxCreators` does not cap applicants. `ACCEPTED`, `REJECTED` and `WITHDRAWN` remain readable. Only C5 agreement changes a pending application to accepted. There is no standalone applicant decision endpoint.

## Structured negotiation

C5, C5-R1 and C5-R2 were accepted on 2 January 2027. The owner and applicant negotiate privately. The server resolves the authenticated UUID, active persisted account with the route's role and associated profile. Only the campaign owner or the application creator on the corresponding route can act. Callers cannot supply participant IDs. Administrators have no negotiation authority.

Use canonical hyphenated UUIDs for path identifiers and offer references. `campaignId` and `applicationId` must identify a matching owned campaign and applicant. `negotiationId` is the collaboration UUID. Both controllers inherit the same six participant operations. Only the business controller adds initiation.

| Method | Path | Operation | HTTP | Success data | Exact success message |
|---|---|---|---:|---|---|
| POST | `/api/business/campaigns/{campaignId}/applications/{applicationId}/negotiations` | Initiate | 201 | `Detail` | Negotiation initiated |
| GET | `/api/business/negotiations` | List | 200 | `Page<Summary>` | Negotiations retrieved |
| GET | `/api/business/negotiations/{negotiationId}` | Detail | 200 | `Detail` | Negotiation retrieved |
| GET | `/api/business/negotiations/{negotiationId}/offers` | History | 200 | `Page<Offer>` | Offers retrieved |
| POST | `/api/business/negotiations/{negotiationId}/offers` | Counter | 201 | `Offer` | Offer created |
| POST | `/api/business/negotiations/{negotiationId}/accept` | Accept | 200 | `Detail` | Collaboration confirmed |
| POST | `/api/business/negotiations/{negotiationId}/decline` | Decline | 200 | `Detail` | Negotiation declined |
| GET | `/api/creator/negotiations` | List | 200 | `Page<Summary>` | Negotiations retrieved |
| GET | `/api/creator/negotiations/{negotiationId}` | Detail | 200 | `Detail` | Negotiation retrieved |
| GET | `/api/creator/negotiations/{negotiationId}/offers` | History | 200 | `Page<Offer>` | Offers retrieved |
| POST | `/api/creator/negotiations/{negotiationId}/offers` | Counter | 201 | `Offer` | Offer created |
| POST | `/api/creator/negotiations/{negotiationId}/accept` | Accept | 200 | `Detail` | Collaboration confirmed |
| POST | `/api/creator/negotiations/{negotiationId}/decline` | Decline | 200 | `Detail` | Negotiation declined |

Every success sets `Cache-Control: private, no-store, max-age=0`. Initiation also returns `Location: /api/business/negotiations/{negotiationId}`. The envelope is `ApiResponse<T>` with boolean `success`, string `message`, typed `data` and server instant `timestamp`. The envelope timestamp can differ from the decision time.

### Operations and eligibility

- **Initiate** with a proposal on a pending application. One negotiation per application across all statuses. Create `NEGOTIATING`, version 1 with no parent, author assent, pointer and `NEGOTIATION_INITIATED`. The application remains `PENDING`.
- **Counter** with a complete proposal and `expectedCurrentOfferId`. Only the recipient may counter a live offer. At or after expiry either eligible participant may replace it. Append the next sequential version, link its predecessor, record new proposer assent, advance the pointer and audit `NEGOTIATION_OFFER_CREATED`. Old offers and assent remain intact.
- **Accept** with the action body. Only the recipient of the exact latest, current and unexpired offer may accept. The author already assented by proposing that version. Check aggregate budget and creator capacity, insert recipient assent, verify both participants on this version and atomically set `CONFIRMED`, `confirmedAt` and application `ACCEPTED` with `COLLABORATION_CONFIRMED`.
- **Decline** with the same action shape. Either authorized participant may end a structurally valid open negotiation, even after offer expiry, loss of business approval, campaign expiry or counterparty inactivity. Preserve the current version and pending application, set `CANCELLED` and audit `NEGOTIATION_DECLINED`. No reopening or post-confirmation cancellation.
- **List, detail and history** require an eligible caller and consistent historical participant binding. They survive lost discovery eligibility. A contradictory ownership association excludes rows from lists and totals and hides individual resources. Reads create no audit or mutation.

Initiation, counter/replacement and acceptance recheck both active accounts, roles and profiles and [C3 visibility](#creator-campaign-discovery). Require a published campaign with publication timestamp, valid ordered dates through the inclusive India end date, current qualifying `BUSINESS` approval, canonical title and description, nonblank business name, INR budget 1–1,000,000,000 paise and capacity 1–100. Future starts and previously published inactive categories remain eligible. Historical access and decline do not waive caller authorization.

Writes use `READ_COMMITTED` with campaign-first exclusive locking and post-lock validation. The protected UTC instant is truncated to microseconds. Expiry is seven calendar days after creation in `Asia/Kolkata`. Acceptance requires decision time strictly before expiry. No money or slot is reserved by applying or proposing. A fresh aggregate counts confirmed, in-progress and completed agreements. The [transaction and audit rules](../database/database-design.md#84-confirmation-and-campaign-budget-transaction) require full rollback on failure. Confirmation ends C5 without payment or deliverable creation.

### JSON bodies

POSTs require `application/json` and no parameters. After method authorization, the shared reader checks declared length and reads at most 65,537 bytes to detect overflow, including unknown-length and chunked bodies. Exactly 65,536 bytes are permitted. Enforce strict UTF-8 before parsing, including rejection of malformed bytes and literal NUL to prevent encoding auto-detection. A UTF-8 BOM is supported. Require one object, no duplicate or unknown fields, no trailing tokens and exact nested item shapes. Mapping or transport errors may precede method checks. This provides no global rate limit, proxy buffering guarantee or slow-client protection.

| Proposal field | Contract |
|---|---|
| `amountMinor` | Required positive integer paise within campaign budget. Currency is server-set INR. |
| `revisionLimit` | Required integer 0–2 at proposal level, applying to each deliverable. |
| `deliverables` | Required array of 1–10 objects containing only required strings `title` (1–200) and `description` (1–2,000). |
| `note` | Optional string up to 1,000 normalized code points. Missing, null or blank becomes null. |
| `expectedCurrentOfferId` | Omit on initiation. Required UUID string for counters and replacements. |

Text lengths count Unicode code points after CRLF/CR to LF and C1 edge trimming. Reject NUL, unpaired surrogates and remaining ISO controls except tab and LF. Clients cannot supply a schema version, dates, payment terms, currency, author, status or expiry.

**Initiate** for application `6e4104ca-54cc-47be-a7c1-d8b6a946bc53` above. Assume sufficient remaining budget and capacity.

```json
{
  "amountMinor": 10000,
  "revisionLimit": 1,
  "deliverables": [{"title": "Demo", "description": "Publish one product walkthrough."}],
  "note": "Include a close-up."
}
```

**Creator counter** against version 1 of negotiation `14dc45fd-697d-4c04-8239-75fda23d90c1`

```json
{
  "expectedCurrentOfferId": "fe7888b8-f2d1-4db8-b518-85bf55ae5fa1",
  "amountMinor": 12000,
  "revisionLimit": 1,
  "deliverables": [{"title": "Demo", "description": "Publish one product walkthrough."}]
}
```

**Accept or decline** version 2. The body contains exactly one field. These are alternative actions.

```json
{"expectedCurrentOfferId": "1c2d6ebe-f6ad-46a3-bfad-d303479210f7"}
```

**Business acceptance** (200)

```json
{
  "success": true,
  "message": "Collaboration confirmed",
  "data": {
    "id": "14dc45fd-697d-4c04-8239-75fda23d90c1",
    "applicationId": "6e4104ca-54cc-47be-a7c1-d8b6a946bc53",
    "campaignId": "2d326421-54bc-454d-8b17-e611b944c389",
    "status": "CONFIRMED",
    "applicationStatus": "ACCEPTED",
    "currentOffer": {
      "id": "1c2d6ebe-f6ad-46a3-bfad-d303479210f7",
      "versionNumber": 2,
      "parentOfferId": "fe7888b8-f2d1-4db8-b518-85bf55ae5fa1",
      "authorRole": "CREATOR",
      "amountMinor": 12000,
      "currency": "INR",
      "deliverables": [{"title": "Demo", "description": "Publish one product walkthrough."}],
      "revisionLimit": 1,
      "note": null,
      "state": "AGREED",
      "createdAt": "2027-02-04T09:00:00Z",
      "expiresAt": "2027-02-11T09:00:00Z"
    },
    "confirmedAt": "2027-02-05T09:00:00Z",
    "createdAt": "2027-02-03T09:00:00Z",
    "updatedAt": "2027-02-05T09:00:00Z"
  },
  "timestamp": "2027-02-05T09:00:00.031Z"
}
```

### Read models and ordering

- `Detail` above includes the nullable `currentOffer` and nullable `confirmedAt`. `Summary` has the same top-level fields except it replaces `currentOffer` with `currentOfferId`, `currentVersionNumber` and `currentOfferState`. Missing historical pointers or projections can leave these nullable. Both carry the actual collaboration `status` and separate `applicationStatus`.
- `Offer` is the object shown under `currentOffer`. `parentOfferId` is null on version 1. `authorRole` is derived from participant identity (`BUSINESS_OWNER` or `CREATOR`). Unsupported legacy fields or unrecognized snapshot shapes yield null `amountMinor`, `currency`, `deliverables`, `revisionLimit` and `note` together. No raw JSON is returned.
- `state` and `currentOfferState` are derived. A valid open offer is `CURRENT` or `EXPIRED`. An earlier non-current version can be `SUPERSEDED`. Valid mutual agreement yields `AGREED` even after expiry. A supported decline yields `DECLINED`. Insufficient or contradictory evidence falls back to `HISTORICAL`. In particular, incompatible completion evidence on negotiating or cancelled records preserves actual status and prevents actionable or declined presentation across all three views. No automatic repair occurs.
- GETs take no body. Detail accepts no parameters. List and history return `Page<T>` with `items`, `page`, `size`, `totalElements` and `totalPages` (ceiling of matching count divided by size). Default `page=0&size=20`. Size 1–50, nonnegative page, offset `page × size` at most 10,000. List sorts by update time then negotiation UUID descending. History sorts by version number then offer UUID descending.
- History alone accepts `beforeVersion` with optional `size` and **no** `page`. Supply the last returned version number, e.g. `?beforeVersion=2&size=20` returns only versions below 2. Cursor responses use page 0 and totals for the entire remaining filtered set. Stop at version 1 or an empty result. Reject unknown or repeated keys, empty values, signs, non-ASCII digits, overflow or out-of-range numbers. Cursor must be a positive 32-bit integer. Each GET has one read-only `REPEATABLE_READ` snapshot. Separate calls can differ.

### Negotiation errors

| HTTP | Applies to |
|---|---|
| 400 | Invalid UUID, parameters, body, UTF-8 or individual amount over budget. Negotiation parser message `Invalid negotiation request`. |
| 401 / 403 | Missing or invalid authentication / wrong role or ineligible persisted requester on any route. |
| 404 | Missing profile, hidden or mismatched campaign/application on initiation, inaccessible negotiation or offer outside this negotiation. |
| 409 | Existing negotiation, nonpending application, stale known pointer, closed or inconsistent lifecycle, incompatible completion, unauthorized turn, expired acceptance, lost ongoing eligibility or exhausted budget/capacity. Contradictory open completion rejects counter, replacement, acceptance and decline. |
| 413 / 415 | Oversize body (`Campaign request exceeds 65536 bytes`) / unsupported media type on POST. |
| 500 | Unresolved commitment integrity, failed required audit or unexpected persistence failure. Controlled message `An unexpected error occurred`. |

Application errors use the shared envelope with `success=false` and null `data`. Infrastructure or security filters may reject requests before controller handling.
