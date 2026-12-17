# B6.1 — Live Cloudinary REST integration verification

17 December 2026 · Creator Commerce Platform / InfluenceBridge

**Verdict — BLOCKED at preflight.** The process environment lacked the explicit live-test flag and all three dedicated test account variables. The intended isolated Cloudinary account could not be identified or verified. Execution stopped before any database startup or network request. There is no new evidence of a provider or application defect.

## Preflight results

| Check | Result |
| --- | --- |
| Explicit opt-in | `CLOUDINARY_INTEGRATION_TEST_ENABLED` was absent from the process environment. |
| Dedicated account | `CLOUDINARY_TEST_CLOUD_NAME`, `CLOUDINARY_TEST_API_KEY` and `CLOUDINARY_TEST_API_SECRET` were absent. Only environment variable names were checked for credential presence. |
| REST application binding | Unverified. The [B6 HTTP fixture](../../backend/src/test/java/com/creatorcommerce/platform/businessverification/controller/VerificationDocumentHttpTest.java) mocks storage. The [live adapter test](../../backend/src/test/java/com/creatorcommerce/platform/businessverification/storage/cloudinary/CloudinaryPrivateDocumentLiveIT.java) invokes storage directly. Neither alone establishes live REST integration. |
| Disposable PostgreSQL | The HTTP fixture uses PostgreSQL 17 Testcontainers and checks the connection against the container. No database was provisioned or connected for this run. Runtime isolation and database consistency remain unverified. |
| Private delivery | Source inspection confirmed PDF-only authenticated image uploads, overwrite disabled, backend original retrieval via `privateDownload()`, digest checking and disabled HTTP redirects. No public fallback was found in that path. Provider configuration remains unverified. |
| Controlled cleanup | B4 requires a valid cleanup claim, matching asset identity and no current or historical document reference. Successful uploads and replacements retain references. Test ownership alone does not authorize deletion. No run assets exist. |

## Execution evidence

Only process preflight and repository inspection were executed. No Maven command, REST call, migration, provider action or test-account creation was attempted. The [B6 results](business-verification-b6.md) remain separate historical evidence.

| Test | Actual result |
| --- | --- |
| A — Multipart upload | Not executed. No HTTP status, operation, PostgreSQL document or provider asset association to verify. |
| B — Private download | Not executed. No live authentication, ownership, header, PDF or SHA-256 comparison result. |
| C — Idempotency | Not executed. Replay, conflict behavior and live provider duplication remain unverified. |
| D — Replacement | Not executed. No live state transitions, replacement digest or failed-replacement preservation evidence. |
| E — Cleanup | No assets created or deleted. No post-deletion access check was possible. No manual cleanup is required for this attempt. |

## Conditions for resumption

The test process must inherit explicit live opt-in and dedicated credentials for a confirmed isolated non-production account. Before uploading, verify the running REST application uses that account and a disposable PostgreSQL 17 database. Establish how to track and handle the exact assets created during the run under the existing B4 reference safeguards. If active or historical references prevent cleanup, stop and report the retained assets for manual handling without exposing provider identifiers.

## Safety and file inventory

The only file created was `docs/architecture/business-verification-b6-1.md`. No existing files were modified. No credential values or `.env` files were inspected, printed or copied. No production resources, Git operations, deployment or B7 work were involved.
