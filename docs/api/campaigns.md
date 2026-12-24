# Business Campaigns API

The [accepted C1 backend](../development-status.md#campaigns-and-roadmap) lets an active business owner prepare multiple complete drafts and read all owned campaigns. Draft management requires a business profile and does not require completed Business Verification. Submission and publication are outside C1. Their eligibility rules are separate.

Send `Authorization: Bearer <JWT>` on every request. The server requires the `BUSINESS_OWNER` role, reloads the account and derives the business profile from the authenticated user. Ownership is immutable.

| Method | Path | Success | Response data |
| --- | --- | --- | --- |
| POST | `/api/business/campaigns` | 201 | Newly created draft detail |
| GET | `/api/business/campaigns` | 200 | Page of owned campaign summaries |
| GET | `/api/business/campaigns/{campaignId}` | 200 | Owned campaign detail |
| PUT | `/api/business/campaigns/{campaignId}` | 200 | Updated draft detail |

Use a campaign UUID for `{campaignId}`. Both GET operations include all persisted statuses, even when a category has since become inactive. Only `DRAFT` is editable. See the [persisted statuses and V17 schema](../database/database-design.md#71-campaigns).

## Create or replace a draft

Send `Content-Type: application/json`. POST requires all eight editable fields. PUT replaces the complete form and requires a ninth field, `version`, in the same JSON object.

| Field | Required value |
| --- | --- |
| `title` | Nonblank string, 1–200 Unicode code points after trimming |
| `description` | Nonblank string, 1–5,000 Unicode code points after trimming |
| `categoryId` | UUID of one active shared category |
| `budgetMinor` | Integer from 1 paisa through 1,000,000,000 paise (INR 10,000,000), inclusive |
| `currency` | Exactly `INR` |
| `maxCreators` | Integer from 1 through 100 |
| `startDate`, `endDate` | Valid ISO dates (`YYYY-MM-DD`). End must be on or after start. Same-day campaigns and past dates are permitted for drafts. |
| `version` | PUT only. Nonnegative signed 64-bit integer matching the current campaign version |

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

The server creates a `DRAFT` with version `0` and `publishedAt` set to null. POST has no idempotency guarantee. After an uncertain response, check the owner's list before retrying because another POST can create a separate draft.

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

## Responses and pagination

The `ApiResponse` envelope has `success` (boolean), `message` (string), `data` (operation result or null on error) and `timestamp` (instant).

- **Detail** returns `id` (UUID), `title`, `description`, `category`, `budgetMinor`, `currency`, `maxCreators`, `startDate`, `endDate`, `status`, `version`, `createdAt`, `updatedAt` and nullable `publishedAt`. Campaign timestamps include an offset. The nested `category` contains `id` (UUID), `name`, `slug` and `active` (boolean).
- **Page** returns `items` (array of summaries), `page`, `size`, `totalElements` and `totalPages`. Each summary contains the detail fields except `description` and `publishedAt`. An empty page has `items: []`.

`GET /api/business/campaigns?page=0&size=20` uses the defaults. Page numbers start at zero. Size must be 1–100 and the offset (`page × size`) must fit a nonnegative signed 32-bit integer. Results and totals are owner-scoped. Ordering is `createdAt DESC, id DESC`.

| HTTP | Meaning |
| --- | --- |
| 400 | Empty, malformed or invalid JSON, invalid UUID or pagination, invalid field values, or unknown or inactive category on a write |
| 401 | Missing or invalid authentication |
| 403 | Wrong role, missing persisted account, inactive account or persisted role no longer eligible |
| 404 | Missing business profile, missing campaign or campaign owned by another business |
| 409 | PUT targets a non-draft, supplies a stale version or encounters an optimistic locking conflict |
| 413 | Campaign POST or PUT exceeds 65,536 body bytes |
| 415 | Unsupported request media type for POST or PUT |
| 500 | Unexpected internal failure with a sanitized message |

## Request handling and transactions

The [campaign module](../../backend/src/main/java/com/creatorcommerce/platform/campaign/) runs inside the Spring Boot modular monolith. JWT authentication and role authorization precede the controller's body read. For campaign POST and PUT only, `BusinessCampaignController` rejects a declared length over **65,536 bytes** before opening the stream. It independently reads at most **65,537 bytes** to detect overflow, including unknown-length and chunked bodies. Exactly 65,536 bytes are allowed. Overflow returns 413 in the API envelope before JSON parsing or mutation. This application limit leaves proxy limits, network buffering, connection draining, rate limiting and slow-client protection to infrastructure.

The create and update request DTOs parse and validate the complete body before the write transaction. `CampaignActorResolver` checks the principal UUID and authority, reloads the active business owner through the identity module and resolves the associated business profile. `CampaignRepository` scopes reads and write locks to that profile. `CampaignMapper` builds detail and summary DTOs within the transaction.

1. **Create.** `CampaignDraftService` resolves the owner, refreshes the account and profile under shared locks and rechecks their eligibility and relationship. It locks and refreshes the selected category from the shared catalog and checks activity. The `Campaign` entity sets `DRAFT`. The service saves, flushes and maps the result.
2. **Update.** After resolving the owner, the service write-locks and refreshes the owned campaign first. It then refreshes the account and profile under shared locks, revalidates ownership, checks `DRAFT` and compares the expected version. Only then does it lock and validate the selected active category. The entity replaces editable fields under JPA `@Version` protection. The service flushes before mapping the result.
3. **Read.** `CampaignQueryService` opens a read-only PostgreSQL `REPEATABLE_READ` transaction for each detail or list request. Actor, profile, campaign and category reads share one snapshot, including page content and count. A GET already in progress can return the coherent earlier state after concurrent account revocation. A subsequent request checks eligibility again.
