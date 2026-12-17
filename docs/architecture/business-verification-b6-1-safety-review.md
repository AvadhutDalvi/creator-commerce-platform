# B6.1 Cloudinary account isolation and cleanup safety review

17 December 2026 · Creator Commerce Platform / InfluenceBridge

## Executive summary

**Verdict — BLOCKED.** Do not run the current live adapter test against a cloud shared with EduSphere or another Creator Commerce environment. The standalone test uses dedicated environment variable names, a fresh random public ID and overwrite protection. Its final cleanup can nevertheless select another writer's asset even when this test never received confirmation of creation. No evidence establishes a separate cloud or a live REST fixture with run-specific cleanup.

This is a static review. The previously reported process preflight establishes variable availability and opt-in only. No credential values, secret files, provider resources or production documents were inspected. No tests, network requests, services or Git operations ran. Only this report was created.

## Credential configuration and account identity

1. [CloudinaryPrivateDocumentLiveIT.syntheticRoundTrip and setting](../../backend/src/test/java/com/creatorcommerce/platform/businessverification/storage/cloudinary/CloudinaryPrivateDocumentLiveIT.java) lines 13–48. JUnit requires explicit opt-in through `CLOUDINARY_INTEGRATION_TEST_ENABLED`. The helper reads `CLOUDINARY_TEST_CLOUD_NAME`, `CLOUDINARY_TEST_API_KEY` and `CLOUDINARY_TEST_API_SECRET` from the process by constructing their names. Missing or blank settings throw. The test manually creates the configuration and HTTP client and calls the adapter factory directly. No Spring application context, application property lookup or production fallback appears on this path.
2. [CloudinaryDocumentStorageConfiguration.documentStorageService](../../backend/src/main/java/com/creatorcommerce/platform/businessverification/storage/cloudinary/CloudinaryDocumentStorageConfiguration.java) lines 15–49. The test and application share factory code. Each call constructs a new SDK object with the explicit cloud name, key and secret, then a new adapter. The cloud name also determines the expected private download path. The test passes its own arguments directly. Format checks do not identify account ownership, environment classification or key privileges.
3. [Application property bindings](../../backend/src/main/resources/application.properties) lines 10–15. Spring uses `BV_DOCUMENT_STORAGE_ENABLED` and separate `CLOUDINARY_CLOUD_NAME`, `CLOUDINARY_API_KEY` and `CLOUDINARY_API_SECRET` bindings. There is no enforced inequality between clouds. Different variable names or different API keys can still target the same cloud. No automatic binding of the test credentials to the REST application was found.
4. [VerificationDocumentHttpTest.setup and roundTripAndReplacement](../../backend/src/test/java/com/creatorcommerce/platform/businessverification/controller/VerificationDocumentHttpTest.java) lines 110–132 and 216–246, and [BusinessVerificationDocumentApiIntegrationTest.setup](../../backend/src/test/java/com/creatorcommerce/platform/businessverification/controller/BusinessVerificationDocumentApiIntegrationTest.java) lines 92–109, replace storage with a mock. The live adapter test bypasses REST. Removing the mock without overriding and checking Spring's effective account could activate ordinary application credentials. The adapter's opt-in guard would not protect that separate path.

**EduSphere — NOT VERIFIED.** No EduSphere binding was identified in the reviewed backend Java sources, standard application properties, Maven descriptor, project instructions or documentation. The unrelated root source tree, secret files and external environments were excluded. There was no comparison of account identifiers. The configured test cloud could be the same cloud used by EduSphere or another deployment.

## Upload isolation

- **Account level — NOT VERIFIED.** The adapter can contact the real provider service for whichever cloud the supplied credentials authorize. There is no sandbox assertion or independent account allowlist. A production target cannot be ruled out by source inspection.
- **Folder or prefix level — partial.** The standalone test generates a test-specific textual prefix plus a random UUID for each invocation. It supplies no dedicated folder, provider-enforced namespace, durable run manifest or independent ownership tag. [DocumentUploadTransactions.reserve](../../backend/src/main/java/com/creatorcommerce/platform/businessverification/service/DocumentUploadTransactions.java) line 110 generates an ordinary application UUID-based key. [BusinessVerificationDocumentService.upload](../../backend/src/main/java/com/creatorcommerce/platform/businessverification/service/BusinessVerificationDocumentService.java) line 61 passes that reservation to storage. A live REST run would not inherit the adapter test's prefix.
- **Asset level — partial.** The test accepts no caller-selected ID. [PdfFixture.synthetic](../../backend/src/test/java/com/creatorcommerce/platform/businessverification/validation/PdfFixture.java) line 16 generates the PDF in memory. The live test validates it and checks the generated key is absent before attempting upload. [CloudinaryDocumentStorageService.upload, metadata and checkKey](../../backend/src/main/java/com/creatorcommerce/platform/businessverification/storage/cloudinary/CloudinaryDocumentStorageService.java) lines 49–75 and 150–177 request authenticated image delivery, PDF only, no overwrite and no filename-derived ID. Existing assets reported by the provider cause a conflict. The adapter checks identity, format and size. Its general key validator permits syntactically valid nested paths and does not enforce a test prefix. No invocation here selects arbitrary user input.

No account settings change, explicit existing-asset edit or broad provider listing was found. Overwrite protection limits upload effects. It does not constrain the separate deletion path.

## Complete cleanup and deletion inventory

| Location | Action and boundary |
| --- | --- |
| Live test line 26 | Exact-key absence assertion occurs before the cleanup block. An already visible asset fails the assertion and is left alone. This check does not reserve the key. |
| Live test line 33 | First delete uses metadata returned by this upload after inspection and original-byte comparison. It bypasses B4 database checks. |
| Live test lines 34–35 | Second delete reuses the same metadata to check idempotency. Absence is a no-op. A different current asset causes a conflict. The following lookup checks absence. |
| **Live test lines 36–37** | **Unsafe final cleanup.** The finally block inspects the generated key and passes whatever matching metadata is returned to delete. There is no requirement for successful creation, equality to the original upload receipt, matching original digest, database clearance or proof of run ownership. |
| Adapter inspect and delete, lines 78–90 and 133–148 | Inspects an exact authenticated image key, checks metadata, returns if absent and rejects a mismatch. The sole provider deletion primitive is `deleteResourcesByAssetIds` with one asset ID and invalidation enabled. It checks key absence afterward. No folder, prefix, bulk sweep or account reset was found. Rechecking freshly discovered metadata proves current identity only. |
| [BusinessVerificationDocumentRecoveryService.reconcileDue and reconcile](../../backend/src/main/java/com/creatorcommerce/platform/businessverification/service/BusinessVerificationDocumentRecoveryService.java) lines 36–86 | Separate Spring path, inactive in the standalone test. Checks claim metadata and private original digest, then calls storage deletion only if cleanup is authorized. Missing assets can complete cleanup without a delete. [VerificationDocumentUploadOperationRepository.dueIds](../../backend/src/main/java/com/creatorcommerce/platform/businessverification/repository/VerificationDocumentUploadOperationRepository.java) lines 23–29 selects due rows across the connected database, without a test-run filter. A live REST server must use an isolated database. |
| [DocumentUploadTransactions.mayRemove, removed and referenced](../../backend/src/main/java/com/creatorcommerce/platform/businessverification/service/DocumentUploadTransactions.java) lines 188–204 | Checks lease, cleanup state, matching identity and absence of references by key or asset ID. [VerificationDocumentRepository.existsByObjectKeyOrProviderAssetId](../../backend/src/main/java/com/creatorcommerce/platform/businessverification/repository/VerificationDocumentRepository.java) line 24 includes current and historical rows in that database. It cannot see EduSphere or another database. The live adapter test never invokes this guard. |

## Concurrency and partial failure

- Independent UUIDs make accidental collisions unlikely. If another writer claims the key between the initial absence check and upload, overwrite protection may reject the upload. Final cleanup can then discover and delete the other writer's compatible authenticated PDF. This applies to another test or application sharing that namespace. It does not imply general access to unrelated folders.
- If the original asset is removed and the key reused, the ordinary delete rejects changed metadata. Final cleanup can then select the replacement as a new deletion target. Deleting by immutable ID protects against a change after selection, but cannot correct selection of the wrong asset.
- A timeout or validation failure before an upload receipt leaves ownership uncertain. The final lookup can delete an unproven object or miss a late upload. Process termination, inspection failure or deletion failure can leave persistent assets. A fresh UUID on retry does not recover them. An exception in final cleanup may also obscure the original failure.
- Successful REST publication and replacement leave active and historical references. Neither record qualifies as an orphan merely because it was created by a test. A disposable database cannot establish absence of other applications' references. Do not drop records or bypass B4 checks to permit deletion.

## Logging and side effects

[CloudinaryDocumentStorageService.openOriginal and safely](../../backend/src/main/java/com/creatorcommerce/platform/businessverification/storage/cloudinary/CloudinaryDocumentStorageService.java) lines 93–130 and 179–194 use expiring private retrieval, check the secure destination, MIME, length and digest, and convert upstream errors to sanitized failures. The configuration disables redirects. [StoredDocumentMetadata.toString](../../backend/src/main/java/com/creatorcommerce/platform/businessverification/storage/StoredDocumentMetadata.java) redacts metadata and [DocumentStorageException](../../backend/src/main/java/com/creatorcommerce/platform/businessverification/storage/DocumentStorageException.java) omits upstream causes. The live test compares bytes with a boolean assertion. No intentional credential, content or private URL logging was found in these paths.

**NOT VERIFIED** — SDK or HTTP debug logging, external CI capture, provider logs, key privileges, provider-side policies, backups, actual asset inventory and live account identity. The REST fixtures also compare internal identifiers in assertions against mock data. Reusing those comparisons with live identifiers could expose them in failure output. Use redacted assertions and disable sensitive tracing before any live run.

## Recommendation

1. Establish a dedicated non-production cloud or independently verified equivalent environment separate from existing assets. Confirm effective account selection for both SDK and Spring before any write. Keep live opt-in mandatory and reject ordinary application credential inheritance.
2. Replace lookup-based final deletion with cleanup tied to a confirmed creation receipt and immutable asset ID. Require a run-specific namespace and correlation record. On conflict, lost receipt, changed identity or uncertain ownership, skip deletion and request controlled reconciliation. Do not infer ownership from a prefix, absence check or matching bytes alone.
3. For REST verification, use an isolated database, explicitly scoped provider access and a reviewed retention plan for successful active and historical evidence. Only eligible unreferenced orphans may use B4 deletion. Leave protected records and assets intact pending authorized handling.
4. Before live execution, prove collision, key reuse, lost response, cleanup failure, concurrency and reference protection with simulated storage. Keep unrelated applications and all production resources outside the test.

**Shared-account testing is not acceptable under the current implementation.** No safeguard changes or live execution were performed.

## Addendum · B6.1 cleanup hardening · 17 December 2026

**Ready for independent code review. Live execution remains blocked.** The original findings above describe the pre-fix implementation. This addendum supersedes the lookup-based cleanup finding for the standalone adapter test only. Account identity and live REST isolation remain unverified.

### Ownership and deletion after the fix

[CloudinaryPrivateDocumentLiveIT.syntheticRoundTrip](../../backend/src/test/java/com/creatorcommerce/platform/businessverification/storage/cloudinary/CloudinaryPrivateDocumentLiveIT.java) now registers [OwnedTestUpload](../../backend/src/test/java/com/creatorcommerce/platform/businessverification/storage/cloudinary/OwnedTestUpload.java) with try-with-resources. Each invocation generates its own random test key. The existing adapter rejects a provider response indicating an existing asset. Only a successful upload returning the expected key, nonblank immutable asset ID, provider, authenticated image delivery, PDF format and matching size establishes a cleanup handle.

Closing the handle inspects the current object solely to compare it with the captured receipt. Absence is a no-op. A metadata mismatch fails closed. Both the deletion and the idempotency check use the original receipt. The adapter rechecks identity before sending an exact asset-ID deletion. A cleanup exception propagates or is suppressed on the original test failure. There is no fallback that adopts the current occupant of a public ID.

A timeout, lost receipt or termination before registration may leave a persistent test asset. A process crash after registration can also prevent cleanup. The receipt is held in memory only. Preserve uncertain assets for authorized reconciliation. Never use this standalone helper to remove database-backed evidence. The B4 lease, digest, active and historical reference checks remain unchanged.

### Offline verification

From `backend/`, the cached Maven 3.10.0 executable ran with live integration disabled in the command process.

```powershell
mvn.cmd --offline "-Dtest=OwnedTestUploadTest,CloudinaryDocumentStorageServiceTest#rejectsForeignMetadataAndExistingKeys+deletionChecksIdentityAndIsIdempotent+deletionRefusesChangedAsset" test
```

**14 passed, zero failures, errors or skips.** The [11 mocked ownership cases](../../backend/src/test/java/com/creatorcommerce/platform/businessverification/storage/cloudinary/OwnedTestUploadTest.java) cover successful cleanup, rejection before creation, occupied key, collision during upload, lost response, simulated termination before ownership recording, missing asset ID, key reuse, simultaneous runs, deletion failure and failure after registration. The termination case simulates an interruption after the mock records a write but before returning the receipt. No process was killed. Three adapter tests used mocked SDK calls to check conflicts, exact idempotent deletion and changed identity. No live, database, REST or full-suite execution was performed.

### Future REST isolation proposal only

Keep the existing mocked HTTP fixture intact. For a separate explicitly gated live fixture, require all dedicated settings before Spring startup. Use a test-only factory with explicit arguments or high-priority dynamic properties for all three storage credentials, with no fallback to ordinary application bindings. Compare the effective configuration with the required test inputs without logging either side. Require independent approval of the target non-production environment. Use an empty disposable PostgreSQL instance and verify the actual datasource before dispatch. Track each confirmed asset against its test run and retain database-referenced assets under B4 rules. No live REST fixture or credential binding was added.
