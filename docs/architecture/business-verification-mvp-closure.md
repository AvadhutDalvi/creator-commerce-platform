# Business Verification Document Management — MVP closure

Creator Commerce Platform / InfluenceBridge · Milestone 5 · 17 December 2026

## Executive summary

The project owner accepts the Business Verification document management backend as the **MVP implementation** and closes B1–B6 for continued development. Business owners can upload, replace, list and privately download eligible PDFs through authenticated backend APIs. Frontend integration remains pending.

**Live REST-to-Cloudinary verification remains incomplete.** B6.1 is deferred. This decision permits continued MVP development without granting production sign-off, approving shared-account testing or starting B7.

## Final acceptance decision

| Scope | Decision |
| --- | --- |
| B1–B6 | Accepted with the limitations recorded below |
| Business Verification backend | Accepted for the MVP document management scope |
| B6.1 | Deferred and incomplete. No failure verdict was assigned to the milestone. |
| Live Cloudinary integration verification | Deferred pending an isolated environment and safe cleanup plan |
| Advanced Cloudinary response validation | Future hardening |
| Frontend integration and end-to-end user journey | Pending |
| B7 | Not started |

The [B6 report](business-verification-b6.md), [B6.1 preflight](business-verification-b6-1.md) and subsequent reviews record the conditions encountered during individual investigations. Their blocked checks remain historical evidence. The project owner's decision here governs milestone status. Submission completeness and administrator review remain outside this closure.

## Completed backend capabilities

| Area | Implemented behavior |
| --- | --- |
| PDF validation and multipart handling | Accepts PDF only. Rejects empty, malformed, encrypted and oversized files. Limits are 5 MiB per file and 6 MiB per multipart request. The validator normalizes display names and computes SHA-256 over the original bytes. |
| Private storage | A provider-independent storage interface separates orchestration from the Cloudinary adapter. The adapter uses authenticated image resources restricted to PDF, disables overwrite and retrieves originals through the SDK's private download mechanism. It verifies length and digest before backend delivery. No public delivery fallback is provided. |
| Persistence and replacement | [V14](../database/database-design.md#v14-managed-documents) stores managed document metadata, predecessor links and upload operations. New writes require a draft. Replacement checks the expected predecessor and commits both document changes together. A failed publication leaves the previous active record intact. |
| Idempotency and recovery | An application-scoped client UUID and request fingerprint distinguish replay from conflicting reuse. The recovery worker inspects uncertain or interrupted operations without automatically uploading again. Cleanup checks include current and historical database references. Some unresolved operations require manual investigation. |
| Authenticated owner APIs | Upload and replacement, metadata history, private download and operation status use a bearer JWT. The backend checks the persisted business-owner role, active account, profile, application and requested resource association. |
| Download eligibility | Only active, undeleted documents qualify. Replaced and legacy records remain visible as history. The backend serves verified PDF bytes with a generated attachment name and private no-store caching. Clients receive no provider URLs or storage identifiers. |
| Offline cleanup safeguards | The standalone test helper retains a validated upload receipt and targets its original asset ID. Mocked tests cover conflicts, lost receipts, key reuse and cleanup failures. This helper does not authorize deletion of database-backed evidence. |

## Historical test evidence

No tests were run for this documentation-only closure. These are separate historical runs with overlapping coverage. Do not add their totals together.

| Recorded run | Total | Passed | Failed | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: | ---: |
| [B6 full backend regression](business-verification-b6.md) · 43 suites | 311 | 300 | 0 | 0 | 11 |
| [B6 targeted HTTP and recovery rerun](business-verification-b6.md) | 22 | 22 | 0 | 0 | 0 |
| [B6.1 initial offline cleanup hardening](business-verification-b6-1-safety-review.md) | 14 | 14 | 0 | 0 | 0 |
| [B6.1 final offline hardening](business-verification-b6-1-final-hardening.md) | 35 | 35 | 0 | 0 | 0 |

- All **166 Business Verification tests** in the B6 full run passed. The 11 skips were disabled Instagram cases. B6 used disposable PostgreSQL 17, validated migrations through V14 and exercised real loopback HTTP with synthetic PDFs and mocked external storage. The targeted rerun passed eight HTTP and fourteen upload/recovery tests after fixing the oversized-request response and disconnect handling.
- The final offline run included the earlier 14 selected tests plus 21 combined helper and adapter cases. **Five passing cases reproduced known limitations.** The [response-validation investigation](business-verification-b6-1-adapter-remediation.md) stopped before changes or tests because local SDK evidence did not establish both provider contracts.
- [B3 recorded two successful standalone live adapter runs](../development-status.md). Those runs did not exercise the complete REST, PostgreSQL and live provider workflow together. They do not establish current account isolation or validate the later cleanup changes against the provider.

## Frontend integration dependencies

Use the [owner document API contract](private-business-pdfs.md#owner-document-api) and [requirements behavior](../development-status.md) as the integration references.

1. Configure an environment with document storage enabled and a business-owner session. Load the requirements and current application. Respect conditional GST and Udyam applicability and the application's pinned checklist.
2. Enable uploads and replacements only for drafts. Send a multipart PDF, document type and client-generated idempotency UUID. Include the current document UUID for a replacement. Retain the same key for an identical retry.
3. Handle completion and replay, poll operation status after HTTP 202, and refresh metadata on conflicts. Show pending reconciliation without forcing another upload. Keep historical records visible and offer download only for eligible active documents.
4. Test the browser journey from authentication through upload, replay, replacement, history and download. Include denied access, invalid PDFs, stale predecessors and interrupted operations. This journey has not been verified.

## Deferred backlog and production-readiness requirements

| Work item | Evidence or decision still needed |
| --- | --- |
| Dedicated isolated Cloudinary environment | Confirm non-production account identity, exclusive writers, explicit test credential routing and a disposable database before any live run. Variable presence alone cannot establish isolation. |
| Live Cloudinary integration | Verify authenticated REST upload, operation and provider association, original-byte SHA-256, replay without duplication, replacement, failed replacement preservation and safe cleanup. |
| Upload response contract | Establish the provider's rules for missing, false, null or malformed existing-asset markers. Unexpected markers can currently reach receipt creation. Reject ambiguous ownership before registration. |
| Deletion acknowledgement | Establish per-asset success and partial-failure semantics. A missing public ID alone cannot distinguish deletion from rename or prove provider acknowledgement. |
| Same-asset mutation race | The inspected SDK exposed no atomic version precondition. Exact ID targeting cannot prevent concurrent same-ID modification. Evaluate enforceable writer isolation and verified provider capabilities. |
| Orphan reconciliation | Define a restricted run ledger, escalation owner and reconciliation procedure for lost receipts, timeouts, renames and crashes. Preserve referenced assets. Never authorize deletion solely by public ID, prefix or folder. |
| Malware scanning | Define scanning, quarantine and scanner-failure handling. PDF structural validation cannot establish that a document is safe. |
| Production secrets and rotation | Establish secure injection, least privilege, rotation and revocation. Verify sensitive values cannot appear in logs or test output. |
| Retention and deletion | Approve evidence retention, legal holds, deletion authority, backup erasure and coordinated database and asset restoration. |
| Monitoring and alerts | Monitor unresolved operations, expired leases, cleanup failures and provider errors. Set alert thresholds, escalation paths and recovery procedures. |
| Capacity and abuse protection | Validate rate limits, ingress timeouts, parser isolation and concurrent transfer memory under realistic load. Four local simultaneous 5 MiB downloads do not establish production capacity. |
| Frontend integration and end-to-end testing | Complete the owner journey and verify success, failure, recovery and access controls in an approved environment. |
| Deployment verification | Rehearse production-like migration, backup restoration, rollback and smoke checks before release approval. |

**Closure boundary.** B1–B6 are accepted for MVP development. B6.1 remains deferred and incomplete. B7 has not started.
