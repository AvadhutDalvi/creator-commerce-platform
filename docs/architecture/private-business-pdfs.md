# Private business PDFs · Milestone 5 B3–B5

The validator, storage adapter, upload service and recovery worker are internal components. [V14](../database/database-design.md#v14-managed-documents) owns document metadata and recovery state. B5 exposes owner operations only. Administrator access is outside this stage.

## Validation

[VerificationDocumentValidator](../../backend/src/main/java/com/creatorcommerce/platform/businessverification/validation/VerificationDocumentValidator.java) takes ownership of the input stream and closes it even if metadata is rejected. It requires a safe PDF filename and an application/pdf media type, reads at most 5,242,881 bytes and rejects empty input or a payload above 5 MiB. The normalized display name must fit V14. Paths, control characters and traversal are rejected. Other punctuation is normalized to underscores. The display name never supplies the storage key.

A PDF header alone is insufficient. [PdfStructureCheck](../../backend/src/main/java/com/creatorcommerce/platform/businessverification/validation/PdfStructureCheck.java) checks the trailing EOF marker and uses PDFBox 3.0.8 with leniency disabled. It rejects encryption even with an empty user password. It walks the declared page tree and parses page content tokens. Successful validation returns a bounded byte buffer and the SHA-256 of the original bytes. No conversion or rewriting occurs.

Each parse runs in a disposable Java 25 process with cleared environment, stdin input, discarded output, a 96 MiB heap and a 10-second deadline. At most two validations run concurrently per backend JVM. The operational bounds of 200 pages and one million page-content tokens may reject unusually complex valid documents. They are resource limits, independent of the three evidence categories. The deployment must allow child JVMs and budget native memory and startup overhead in addition to heap. The child shares filesystem permissions with its parent. This is resource isolation only.

**Production limitation.** Parsing cannot prove authenticity or safety. Embedded files, actions and all nested resources have no comprehensive active-content or malware policy here. Before production evaluate private malware scanning and quarantine, including failure handling and treatment of digitally signed certificates. Keep parser dependencies patched. Enforce request limits and abuse controls at ingress.

## Storage boundary

[DocumentStorageService](../../backend/src/main/java/com/creatorcommerce/platform/businessverification/storage/DocumentStorageService.java) receives a server-reserved object key and validated PDF. The upload service enforces owner, application, lifecycle and pinned-checklist rules before use. Keep network I/O outside PostgreSQL transactions.

- Upload fixes Cloudinary HTTP5 2.7.0 to `image`, `authenticated` and PDF, with overwrite and filename-based naming disabled. The adapter checks the returned identity, type, format and size. An explicit existing-key response fails the attempt without adopting or deleting the asset. The database stores the independent input SHA-256.
- Inspection looks up the exact authenticated object key. The internal result holds the provider, asset ID, object key, resource and delivery types, format and size. It excludes provider URLs. Never expose this metadata directly to clients.
- Original retrieval calls the SDK's `privateDownload()` with an explicit expiry and attachment mode. Only the Cloudinary HTTPS API download path is accepted. Redirects and CDN fallback are disabled. The adapter buffers up to the recorded size, checks MIME, length and SHA-256, then returns a closeable in-memory stream. The owner endpoint streams these verified bytes to an authorized caller. This is not incremental pass-through from the provider.
- Internal deletion checks the provider identity before deleting by immutable asset ID and confirms absence at the object key. Already absent is a no-op. The recovery worker checks orphan ownership and deletion eligibility. Missing metadata does not prove backup erasure.
- Storage failures carry sanitized reason codes without raw exception causes. Timeouts can leave an uncertain outcome. Recovery inspects the reserved key before the slot can be reused. Never enable HTTP wire logging or record document content, signed URLs, keys or credentials in telemetry.

## Upload and recovery

[BusinessVerificationDocumentService](../../backend/src/main/java/com/creatorcommerce/platform/businessverification/service/BusinessVerificationDocumentService.java) accepts the application ID, certificate type, client UUID, expected current document UUID (null for first upload), filename, media type and stream. It checks the authenticated business owner and application before parsing. New work requires a draft and a matching item on its pinned checklist. GST and Udyam uploads do not change applicability. Legacy evidence blocks automatic replacement.

The application and client UUID identify an operation. A versioned SHA-256 fingerprint binds the owner, profile, application, certificate type, predecessor, normalized name, size and original digest. Reusing a key for changed input conflicts. An identical replay returns the operation UUID, status and resulting document UUID when available, even if the draft has since closed. A pending operation blocks competing keys for the same slot. After FAILED or CLEANED_UP, use a fresh key for a new attempt.

[DocumentUploadTransactions](../../backend/src/main/java/com/creatorcommerce/platform/businessverification/service/DocumentUploadTransactions.java) locks the application first, then the owner when checking eligibility, then an existing operation and finally the evidence being replaced. Discovery queries take no write locks. Initial reservation flushes RESERVED and commits UPLOADING with a random provider key and five-minute lease before dispatch. Provider calls run outside transactions. Publication rechecks ownership, eligibility and predecessor. V14 uniqueness requires flushing the predecessor as REPLACED before inserting its successor. Both changes and operation completion commit together. Rollback keeps the previous evidence active.

[Recovery](../../backend/src/main/java/com/creatorcommerce/platform/businessverification/service/BusinessVerificationDocumentRecoveryService.java) starts with storage enabled and polls up to 25 due operations every minute. Lease renewal increments the attempt count so a superseded worker cannot finalize the operation. Stale RESERVED means no dispatch. Stale UPLOADING, timeouts and uncertain commits require inspection by exact key. The worker verifies authenticated PDF metadata and the private original digest before publication. It never uploads again. Missing or inconsistent evidence stays pending with delays of one minute per attempt capped at one hour. Investigate persistent uncertainty manually. A missing object after an ambiguous upload cannot prove that a late write will never arrive.

When publication is no longer eligible, CLEANUP_PENDING records the new asset ID. Only the matching unreferenced asset may be deleted. Checks include historical document references. Confirmed absence completes cleanup. Failures retry under the same lease rules. Monitor overdue operations, including unresolved identity mismatches. The worker handles reserved keys only and does not scan the provider account.

## Owner document API

The [controller](../../backend/src/main/java/com/creatorcommerce/platform/businessverification/controller/BusinessVerificationDocumentController.java) is registered only when document storage is enabled. All paths below use `/api/business/verification/applications/{applicationId}` and a business-owner bearer JWT. Every request checks the current persisted role, active account, profile and application owner. Reads allow closed applications. Only drafts accept new writes.

| Method and suffix | Contract |
| --- | --- |
| POST `/documents` | Send `Idempotency-Key` as a UUID header and multipart fields `documentType`, `file` (application/pdf) and, for replacement, `expectedDocumentId` (UUID). Supported types are BUSINESS_CERTIFICATE, GST_CERTIFICATE and UDYAM_CERTIFICATE. |
| GET `/documents` | Newest first. Each entry has documentId, documentType, status, fileName, sizeBytes, uploadedAt and replacesDocumentId. Managed names are normalized. Legacy names are omitted from display and returned as null. |
| GET `/documents/{documentId}/download` | Only active, undeleted documents qualify. Returns verified PDF bytes with attachment name `verification-{documentId}.pdf`, known size, nosniff and private no-store caching. |
| GET `/upload-operations/{operationId}` | Read-only operation result. A successful lookup returns 200 for every state. |

JSON uses the existing ApiResponse envelope. Upload and status data contain only operationId, status and nullable documentId. Upload returns 200 for completion or completed replay, 202 for RESERVED, UPLOADING or RECONCILIATION_REQUIRED, 409 for cleanup states and 502 for FAILED. Poll the operation URL after 202. Never force recovery from a client.

Missing or invalid fields and invalid PDFs return 400. Authentication and role checks use 401 and 403. Missing or inaccessible resources return 404. Lifecycle, predecessor and idempotency conflicts return 409. Servlet multipart limits are 5 MiB per file and 6 MiB per request, including form overhead. Oversized uploads return 413 and unsupported media types return 415. Private retrieval failures return 502. Unexpected failures use the existing generic 500 response.

## Configuration

Storage is disabled by default. When disabled no Cloudinary storage service is registered. Enabling storage checks credential syntax and time limits at startup. Actual provider authorization is checked by operations.

| Environment variable | Meaning |
| --- | --- |
| `BV_DOCUMENT_STORAGE_ENABLED` | Explicit true or false, default false |
| `CLOUDINARY_CLOUD_NAME` | Product environment name |
| `CLOUDINARY_API_KEY` | Server-side numeric API key |
| `CLOUDINARY_API_SECRET` | Server-side signing secret |
| `BV_DOCUMENT_DOWNLOAD_TTL_SECONDS` | Internal authorization lifespan, 1–300 seconds, default 60 |
| `BV_DOCUMENT_TIMEOUT_SECONDS` | SDK timeout and original retrieval deadline, 1–120 seconds, default 20 |

The dedicated download client has a five-second connect timeout. The SDK uses seconds. Use secret injection and keep provider and application logs free of sensitive request details. No configuration choice enables public delivery.

## Verification

From `backend/`, run `.\mvnw.cmd "-Dtest=VerificationDocumentValidatorTest,CloudinaryDocumentStorageServiceTest" test` for synthetic validation and mocked adapter checks. Run `.\mvnw.cmd "-Dtest=BusinessVerificationDocumentUploadTest,CloudinaryDocumentStorageServiceTest,DocumentUploadRequestTest" test` with Docker for the B4 tests. The upload suite uses PostgreSQL 17 and a mocked storage boundary. Run `.\mvnw.cmd "-Dtest=BusinessVerificationDocumentApiIntegrationTest,BusinessVerificationDocumentControllerTest" test` for the B5 MockMvc and PostgreSQL checks.

The separate `.\mvnw.cmd "-Dtest=CloudinaryPrivateDocumentLiveIT" test` requires explicit `CLOUDINARY_INTEGRATION_TEST_ENABLED=true` and dedicated non-production `CLOUDINARY_TEST_CLOUD_NAME`, `CLOUDINARY_TEST_API_KEY` and `CLOUDINARY_TEST_API_SECRET` in the test process environment. It creates a random key, uploads a synthetic PDF, verifies metadata and original bytes, tests repeated deletion and checks cleanup. It does not load application credentials. It is excluded from the ordinary Surefire test naming pattern. Report its outcome separately.
