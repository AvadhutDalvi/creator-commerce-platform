# B6.1 production adapter response validation

17 December 2026 · Creator Commerce Platform / InfluenceBridge

**Verdict — BLOCKED at the offline contract check.** Neither response contract could be established from the available local evidence. The requested stop condition applies. Both findings remain open. No production or test changes were made, and no tests were executed.

## Evidence reviewed

The [backend POM](../../backend/pom.xml) pins Cloudinary HTTP5 2.7.0. The local Maven cache contained the Core and HTTP5 2.7.0 binary JARs and POMs. No corresponding source or Javadoc archives or bundled response schemas were found. Inspection used local JAR entries and Java bytecode via `javap -p -c`. No API calls were made.

| Local SDK evidence | What it establishes |
| --- | --- |
| `com.cloudinary.Uploader.upload`, `com.cloudinary.strategies.AbstractUploaderStrategy.processResponse`, `com.cloudinary.utils.ObjectUtils.toMap` | The upload result is a map built from JSON fields. Generic conversion does not define a required creation indicator, its allowed representations or omission semantics. |
| `com.cloudinary.Api.deleteResourcesByAssetIds` | The request sends asset IDs. The bytecode selects request parameters including invalidation and transformations and delegates to the API client. Those request fields do not specify how results are keyed. |
| `com.cloudinary.api.ApiResponse`, `com.cloudinary.http5.api.Response` | The interface extends Map and adds rate-limit accessors. The HTTP5 implementation extends HashMap. Neither defines a typed per-asset deletion result or a success status. |

The [original review](business-verification-b6-1-safety-review.md) and [final hardening report](business-verification-b6-1-final-hardening.md) document implementation behavior. The [combined mock suite](../../backend/src/test/java/com/creatorcommerce/platform/businessverification/storage/cloudinary/OwnedTestUploadAdapterTest.java) explicitly describes the unexpected upload markers and partial deletion payload as hypothetical or adversarial. Its assertions characterize the adapter. They cannot establish the provider contract.

## Upload ownership

[CloudinaryDocumentStorageService.upload()](../../backend/src/main/java/com/creatorcommerce/platform/businessverification/storage/cloudinary/CloudinaryDocumentStorageService.java#L49) requests overwrite protection and treats Boolean true as a conflict. After the structured error check, every other marker reaches metadata validation. Valid-looking metadata can therefore produce a receipt even for an ambiguous marker.

| Input | Current handling with otherwise valid metadata | Evidence needed |
| --- | --- | --- |
| Boolean true | Conflict | Preserve the existing conflict behavior. |
| Boolean false | Can return a receipt | Establish whether this indicates new creation for this upload mode. |
| Missing field | Can return a receipt | Establish whether omission is normal on creation and what positively distinguishes a new object from an existing one. |
| Null, strings, numbers, arrays or objects | Do not trigger the Boolean conflict check | Treat ambiguity as unresolved in a future change. Never coerce an unrecognized value into evidence of creation. |

Requiring explicit false could reject every legitimate creation if the provider omits the marker. Accepting omission without supporting evidence could grant ownership incorrectly. No choice was made between those interpretations.

## Deletion acknowledgement

[CloudinaryDocumentStorageService.delete()](../../backend/src/main/java/com/creatorcommerce/platform/businessverification/storage/cloudinary/CloudinaryDocumentStorageService.java#L133) returns without dispatch when the initial lookup reports absence. Otherwise it checks identity, targets one original asset ID, discards the API result and inspects the public ID again. If the key disappears, an ambiguous or partial acknowledgement can pass unnoticed. A rename can also yield an empty lookup.

Before changing this method, obtain the response contract for deletion **by asset ID**, including the result container, entry key, success status, partial or failed results, and absent-asset semantics. A public-ID deletion example alone is insufficient. Preserve the pre-dispatch idempotent no-op separately from a dispatched request requiring positive acknowledgement. Missing, conflicting, malformed or partial evidence must remain unresolved. Do not infer success from a missing public ID or automatically retry an uncertain deletion.

## Evidence required to resume

Obtain authoritative, locally available provider documentation for both operations as used with SDK 2.7.0. Sanitized examples for new creation, an existing object, exact-ID deletion, partial failure and missing assets can supplement the documented rules. Exclude credentials, URLs, real identifiers and document content.

Once established, restrict edits to the two adapter methods and their focused mock regressions. Cover all marker variants above, exact acknowledgement, already absent, missing entry, partial result, unexpected status, malformed response, timeouts, replacement safety and suppressed cleanup failures. Run the combined ownership suite, helper suite and selected mocked adapter tests offline. Do not authorize live or shared-account execution on this evidence.

## Change and verification record

- Created only `docs/architecture/business-verification-b6-1-adapter-remediation.md`. No existing file was modified or deleted.
- New tests added or executed — 0. Existing tests executed — 0. No build or pass result is claimed. Earlier mock results belong to the previous hardening round.
- No credentials or secret files inspected. No network requests, Cloudinary operations, services, database access, Git operations, migrations, B4 or B7 changes, or deployment.
