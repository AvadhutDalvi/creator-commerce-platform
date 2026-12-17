# B6.1 final offline hardening

17 December 2026 · InfluenceBridge

**Offline verification passed. Live execution remains blocked.** The combined tests confirmed receipt-based targeting and reproduced five limits of the current behavior. Two relate to how the production adapter interprets responses. No production change was authorized or made. The mock inputs demonstrate code behavior, not the likelihood or actual format of a Cloudinary response.

## Changes

Created only these files.

- [`backend/src/test/java/com/creatorcommerce/platform/businessverification/storage/cloudinary/OwnedTestUploadAdapterTest.java`](../../backend/src/test/java/com/creatorcommerce/platform/businessverification/storage/cloudinary/OwnedTestUploadAdapterTest.java)
- `docs/architecture/business-verification-b6-1-final-hardening.md` (this report)

The [original safety review and addendum](business-verification-b6-1-safety-review.md) remain intact. The tests combine the actual [OwnedTestUpload](../../backend/src/test/java/com/creatorcommerce/platform/businessverification/storage/cloudinary/OwnedTestUpload.java) and [CloudinaryDocumentStorageService](../../backend/src/main/java/com/creatorcommerce/platform/businessverification/storage/cloudinary/CloudinaryDocumentStorageService.java). The Cloudinary SDK, uploader, API, HTTP client and validated input are mocks. No Spring context, provider transport, real credential lookup, database or live test was needed. The tests exercise cleanup mechanics and exclude real PDF parsing and delivery.

## Execution and evidence

From `backend/`, cached Maven 3.10.0 ran offline with live integration and application storage disabled in the command process. The equivalent command is

```powershell
mvn.cmd --offline "-Dtest=OwnedTestUploadAdapterTest,OwnedTestUploadTest,CloudinaryDocumentStorageServiceTest#rejectsForeignMetadataAndExistingKeys+deletionChecksIdentityAndIsIdempotent+deletionRefusesChangedAsset" test
```

| Suite | Scope | Passed | Failed | Errors | Skipped |
| --- | --- | ---: | ---: | ---: | ---: |
| OwnedTestUploadAdapterTest | New combined cases | 21 | 0 | 0 | 0 |
| OwnedTestUploadTest | Existing helper cases | 11 | 0 | 0 | 0 |
| CloudinaryDocumentStorageServiceTest | Three existing SDK mock cases | 3 | 0 | 0 | 0 |
| Total | BUILD SUCCESS | 35 | 0 | 0 | 0 |

The three selected Surefire XML reports matched Maven totals. Of the 21 new cases, 16 assert expected safeguards or normal behavior and five methods prefixed `gap` intentionally reproduce limitations. Convert those characterization assertions to safety expectations when the relevant behavior changes. No full regression, network or live verification was performed.

## Safeguards observed

| Scenario | Result |
| --- | --- |
| Successful upload | The adapter supplied a generated test key, authenticated image type, PDF format restriction and overwrite disabled. Metadata extraction and receipt validation led to one exact asset-ID SDK delete across two helper delete calls. The second call observed absence. |
| Boolean existing marker, lost upload response or malformed receipt | No deletion. Six parameterized cases changed public ID, asset ID, delivery type, resource type, format or numeric byte count. |
| Reassignment between helper and adapter inspection | The adapter rejected the changed identity before deletion. |
| Reassignment after the final lookup | The simulated change at the SDK boundary did not retarget deletion to the new occupant. The call still targeted the original ID. Reinspection reported a conflict with the expected absence. This does not protect the original asset if it moved. |
| Replacement during post-delete verification | The helper reported unexpected occupancy and did not adopt or delete the successor. |
| Partial response with original still visible | The post-delete inspection detected continued presence. No second destructive SDK call occurred. |
| Inspection or deletion timeout | Inspection failure prevented deletion. A delete timeout propagated after one exact attempt without fallback. Whether that attempt committed is unknown. |
| Test and cleanup fail together | The original assertion remained primary. Java recorded the cleanup timeout as a suppressed exception. |

## Five reproduced gaps

1. **Unexpected existing-asset markers** — `gapNonBooleanExistingMarkersReachReceiptCreation`, adapter `upload()` lines 56–73. The adapter rejects Boolean true. Synthetic string, numeric and list markers accompanying otherwise valid metadata were accepted. Each reached a mocked delete on close. The helper cannot recover the discarded marker from the receipt. This is a potential speculative deletion path if a provider or SDK ever returns such a response. It does not establish that Cloudinary does so.
2. **Partial result and absent key** — `gapPartialDeletionWithMissingPublicIdLooksSuccessful`, adapter `delete()` lines 133–147. A simulated partial failure response was never read. An absent public ID made cleanup appear successful. This does not prove deletion of the original asset by ID.
3. **Rename before cleanup** — `gapRenameBeforeCleanupLooksLikeAbsence`. An old-key miss is a no-op. The original could still exist under another name. No attempt was made to discover or delete a different asset.
4. **Same identity and size** — `gapSameSizeContentChangeIsInvisibleToMetadataEquality`. A changed simulated payload with equal length and a new version still matched the receipt fields. Cleanup issued the original-ID delete. The helper compares metadata without a content digest or version. The live test's earlier digest check cannot bind a later deletion to those bytes.
5. **Concurrent mutation** — `gapConcurrentSameIdentityMutationAfterLastCheckStillAllowsDelete`. A latch paused the mocked SDK delete after the last lookup. Another thread changed the simulated bytes while preserving identity and length. The pending call had no version guard. This establishes the request shape and race window, not a live deletion outcome.

## Local provider capability investigation

Read-only bytecode inspection of the locally installed Cloudinary Core 2.7.0 JAR used `javap -c`. The cached SDK directory contained binary artifacts and Maven metadata. No local source or Javadoc archive or repository documentation established conditional deletion.

- `com.cloudinary.Api.deleteResourcesByAssetIds` constructs the asset-ID list and selects `keep_original`, `invalidate`, `next_cursor` and `transformations` for the request parameters. No expected version, digest or equivalent atomic precondition was identified.
- The inspected `Api.deleteResources` and `Uploader.destroy` paths likewise showed no such guard. The `version_ids[]` parameter occurs in `deleteBackedUpAssets`, a different destructive operation. It is not a current-version guard.
- `Api.resourceByAssetID` is available for identity-specific inspection. A separate lookup cannot make deletion atomic. No provider-wide claim is made beyond the inspected SDK paths.

A different asset ID is protected by exact targeting under the provider identity contract. A same-ID mutation after the last lookup remains unprotected. Do not approximate atomic deletion with another preflight lookup. Require an isolated environment with exclusive writers for any future live exercise.

## Orphan reconciliation policy

1. For future approved runs, keep a restricted run ledger outside public reports. Record the run identifier, target environment, reservation time, synthetic digest, size and confirmed upload receipt when available. Never record credentials, temporary authorizations or document bytes. The current handle is memory-only.
2. Treat timeouts, process termination, lost receipts, renames and ambiguous deletion responses as unresolved. Stop automated cleanup and redispatch. Preserve evidence for an authorized operator. A missing public ID alone cannot close the incident.
3. With separate authorization, reconcile only the exact candidate against the run ledger and provider creation evidence. Check the immutable ID when known, account, creation history, original digest, delivery type and any subsequent mutation. A matching public ID, prefix or digest alone cannot prove creation. Without positive ownership evidence, retain the asset and escalate.
4. Check all relevant current and historical references before considering removal. Keep active and replaced REST evidence intact. For B4-managed orphans preserve the existing cleanup state, lease, digest and reference guards. The standalone helper cannot authorize deletion of database-backed evidence.
5. Only an expressly authorized operator in an isolated environment with controlled writers may consider exact-ID cleanup of a proven unreferenced orphan. Verify the per-asset outcome and identity-specific absence before closure. Never delete by folder, prefix, tag or public-ID discovery. Retain unresolved cases for manual review.

## Recommendation and stopping point

Keep shared-account execution blocked. Before enabling live cleanup, separately approve a production adapter review of malformed existing-asset markers and partial deletion acknowledgement semantics against the provider contract. Reject ambiguous ownership before returning a receipt and report uncertain deletion rather than assuming success. The current storage abstraction has already discarded these fields by the time the helper receives control. No speculative adapter changes, workaround, migrations, live REST fixture or B7 work were introduced.
