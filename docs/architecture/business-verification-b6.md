# Business Verification · Milestone 5 B6 verification

17 December 2026 · Creator Commerce Platform / InfluenceBridge

**Verdict — PASS WITH DOCUMENTED LIMITATIONS.** The local HTTP and PostgreSQL checks passed after two fixes. B6.1 remains **BLOCKED**. The dedicated Cloudinary integration flag was off in the process environment. No credentials were loaded from files. No provider request, provider-side deletion or deployment took place. This report gives no live end-to-end or production sign-off.

## Scope and change inventory

The pre-B6 snapshot covered 197 source, test, migration, configuration and documentation files, including existing local work. Hash comparisons identify changes relative to that starting point. They cannot attribute uncommitted work to individual authors. Git was not used.

| Repository-relative path | Change |
| --- | --- |
| `backend/src/main/java/com/creatorcommerce/platform/businessverification/controller/BusinessVerificationDocumentController.java` | Handle an unusable servlet response during transfer while preserving stream closure |
| `backend/src/main/resources/application.properties` | Bound Tomcat's rejected-body drain allowance at 7 MiB |
| `backend/src/test/java/com/creatorcommerce/platform/businessverification/controller/VerificationDocumentHttpTest.java` | New loopback HTTP, JWT, PostgreSQL, concurrency and disconnect tests |
| `backend/src/test/java/com/creatorcommerce/platform/businessverification/service/BusinessVerificationDocumentUploadTest.java` | Add recovery cases for undispatched reservations, mismatched provider metadata and referenced assets |
| `backend/src/test/java/com/creatorcommerce/platform/businessverification/storage/cloudinary/CloudinaryDocumentStorageServiceTest.java` | Exercise cancellation of a pending private download when the deadline expires |
| `docs/architecture/business-verification-b6.md` | This report |

No Flyway migration, delivery model, authorization architecture, operation transition or acceptance limit changed. Existing B1–B5 documentation is preserved. See the [owner API contract](private-business-pdfs.md#owner-document-api).

## Execution record

Maven commands ran from `backend/` with an isolated PostgreSQL 17 setup. The full suite also needs a disposable default datasource, independent of the per-class Testcontainers databases. Do not point the suite at a shared database.

| Command | Actual result |
| --- | --- |
| `.\mvnw.cmd "-Dtest=VerificationDocumentHttpTest" test` | Initial failure. 8 tests, 7 passed, 1 transport error, 0 assertion failures, 0 skips |
| `.\mvnw.cmd "-Dtest=VerificationDocumentHttpTest,BusinessVerificationDocumentUploadTest" test` | After fixes, 22 passed (8 HTTP and 14 upload/recovery), no failures, errors or skips |
| `.\mvnw.cmd clean test` | BUILD SUCCESS. 43 suites, 311 tests, 300 passed, 0 failed, 0 errors, 11 skipped |

Surefire XML confirmed all 166 Business Verification tests passed, including 8 HTTP, 14 orchestration, 18 adapter and 15 V11–V14 migration tests. The 11 skips were disabled Instagram cases. The default datasource was confirmed empty before execution, migrated through V14 and removed afterward. Live Cloudinary, production rollout and sustained load testing were not executed.

## REST and multipart evidence

An embedded servlet server listened on a random loopback port. The Java HTTP/1.1 client sent multipart bytes directly. The application used signed JWTs, actual B3 PDF parsing, B4 transaction handling and V14 PostgreSQL persistence. Storage was mocked. All four routes were exercised. The tests checked JSON envelopes and screened responses for provider references, URLs and internal detail.

| Request | Observed HTTP result |
| --- | --- |
| Valid synthetic PDF including exactly 5 MiB, completed replay, replacement and replacement replay | 200 |
| Document list, operation lookup and eligible private download | 200 |
| Missing file or type, empty, malformed or encrypted PDF, missing or malformed key | 400 |
| Unsupported file media type | 415 |
| 5 MiB plus one byte, or 5 MiB file plus 1 MiB form field and multipart overhead | 413 with JSON after fix |
| Stale predecessor or closed application write | 409 |
| Simulated definitive provider rejection on replacement | 502, then prior PDF downloaded with matching SHA-256 |
| Missing, malformed or expired authentication | 401 |
| Wrong role or inactive account | 403 |
| Foreign upload, listing, download or operation, substituted child IDs, replaced, deletion-marked or legacy evidence | 404 |

The HTTP test linked the API result to the committed operation and document. It checked the reserved key, simulated asset ID and digest supplied to storage, and independently hashed downloaded bytes. Only a live run can prove the corresponding Cloudinary association and actual provider behavior.

**Oversized request.** Before the fix the HTTP client encountered an aborted chunked response on a request just above 6 MiB. The installed Tomcat connector default discarded at most 2 MiB. With `server.tomcat.max-swallow-size=7MB`, the same request received the complete 413 envelope. This setting affects rejected request draining connector-wide. The servlet still accepts at most 5 MiB per file and 6 MiB per multipart request. The verification controller is the only multipart handler found under backend production sources. Much larger requests may still lose their response when draining stops. Apply upstream body and time limits.

## Download resources

Four simultaneous requests for one synthetic 5 MiB document used separate buffer copies and a barrier before transfer. The test held 20 MiB of server-side payload buffers at that point, checked each response length and SHA-256 and counted four stream closures. This figure counts payload bytes only. Process heap use was not measured. The real adapter assembles a bounded byte array before verification. Each maximum-size original holds 5 MiB of payload plus transient HTTP chunks, servlet buffers and JVM overhead. The stream wraps that array without a second controller copy.

A socket reset while retrieval was pending previously reached the generic unexpected-error logger. The controller now handles Spring's unusable response exception only during transfer and closes the original through try-with-resources. The repeated reset test observed closure and the earlier error log disappeared. The adapter test forces a deadline during an unfinished HTTP future and checks cancellation and sanitized failure. A client disconnect cannot guarantee immediate cancellation of provider I/O already underway. Stream closure does not prove immediate garbage collection, memory erasure or production capacity. No heap profiling, sustained load test or production sizing was performed.

## Recovery and persistence

The recovery tests use real PostgreSQL and simulated provider outcomes. RESERVED without dispatch becomes FAILED and a fresh key can proceed. Stale UPLOADING is reclaimed with attempt fencing. COMPLETED and FAILED replay without dispatch. Missing objects, metadata mismatches and digest failures stay in RECONCILIATION_REQUIRED. A forced document insert failure rolls back replacement and reconciliation can publish the matching original. A draft closing in flight moves an orphan to CLEANUP_PENDING. An eligible simulated deletion retries after timeout and reaches CLEANED_UP. A separate test created an independent active reference after cleanup was queued, replaced it, and verified that neither the current nor historical reference permitted deletion. No uncertain upload was automatically resent.

The suite includes competing keys, concurrent replacement, retry during recovery, active uniqueness, reservation persistence, rollback and predecessor history. Flyway validation checked 14 applied migrations on the HTTP fixture. Dedicated migration tests also cover clean install and V13 upgrade with legacy evidence. These results do not establish rollout safety against production data.

## Production-readiness checklist

| Area | Evidence or action still needed |
| --- | --- |
| Private storage and credentials | Live verification blocked. Confirm dedicated account, secret injection, rotation and access separation before deployment. |
| Delivery | Adapter tests cover authenticated private retrieval, integrity and rejection of fallback. Verify actual provider configuration separately. |
| Authorization | Local signed JWT, persisted account, profile, application and resource isolation checks passed. |
| Size and abuse | Local limits passed. Configure gateway limits, rate limiting, timeouts and upload quotas. |
| Malware and hostile PDFs | No malware scanning or quarantine. Decide policy before production. |
| Parser resources | B3 uses a child JVM, 96 MiB heap, two parser slots and a ten-second deadline. Confirm deployment process permissions and memory budget. |
| Reconciliation | Local recovery tests passed. Monitor old leases, persistent uncertainty, cleanup retries and provider failures. Define escalation ownership and alerts. |
| Retention | Define evidence retention, deletion authority, legal holds and provider backup erasure. |
| Capacity | Four local downloads only. Benchmark concurrent real uploads, provider downloads and memory under representative load. |
| Backup and recovery | Test coordinated database and private asset restore, then validate object links and digests. |
| Deployment | Test production-like migration, rollback procedures, secure configuration and smoke checks in isolation. No deployment performed. |

**Recommended follow-up.** Run the blocked live REST verification with explicitly enabled dedicated test credentials and synthetic PDFs, including controlled cleanup and confirmation of provider-side identity. Resolve operational readiness items before rollout. No later milestone was started.
