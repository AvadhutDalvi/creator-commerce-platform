# State Transitions

**Project:** Creator–Business Marketplace
**Status:** Design draft — revised for review
**Scope:** Creator social-account linking, OAuth transaction, and credential lifecycle
**Related documents:** `database-design.md`, `erd.md`

This document defines the intended lifecycle. It is a design proposal, not an implemented migration or application behavior.

## 1. Core design distinction

There are two separate concepts:

1. **OAuth linking transaction** — a short-lived attempt to connect an account. It can succeed, fail, expire, or be cancelled.
2. **Creator social account** — a persistent, verified provider account stored in `creator_platform_profiles`.

A failed or cancelled linking attempt must not create a persistent social-account row. A social-account row is created or reused only after the provider has authorized the user and the backend has obtained and verified the provider's stable account ID.

A creator selects the category before starting OAuth. The selected category is stored with the OAuth transaction and assigned to the social-account record when linking succeeds.

## 2. Persistent social-account lifecycle

A linked social account is represented by `creator_platform_profiles`. Its row is retained after disconnect so the creator's account identity, selected category, and history can be preserved.

### States

| State | Meaning |
|---|---|
| `CONNECTED` | Provider account identity has been verified and usable credentials are available. |
| `REAUTH_REQUIRED` | Credentials are expired, invalid, or require the creator to authorize again. |
| `DISCONNECTED` | The creator intentionally disconnected the account. Local credentials have been deleted or invalidated. |
| `REVOKED` | Provider-side authorization was revoked or invalidated and this has been detected. Local credentials have been deleted or invalidated. |

`PENDING`, `VERIFICATION_FAILED`, and `CANCELLED` are **not** social-account states. They belong to the temporary linking transaction.

### Allowed transitions

```mermaid
stateDiagram-v2
    [*] --> CONNECTED: First link succeeds and provider identity is verified

    CONNECTED --> REAUTH_REQUIRED: Token expires or becomes invalid
    REAUTH_REQUIRED --> CONNECTED: Reauthorization succeeds for same provider account

    CONNECTED --> DISCONNECTED: Creator disconnects
    REAUTH_REQUIRED --> DISCONNECTED: Creator disconnects

    CONNECTED --> REVOKED: Provider revocation detected
    REAUTH_REQUIRED --> REVOKED: Provider revocation detected

    DISCONNECTED --> CONNECTED: Reconnect same provider account succeeds
    REVOKED --> CONNECTED: Reconnect same provider account succeeds
```

### Transition rules

1. A social-account row is created only after OAuth succeeds and the backend verifies the provider's stable account ID.
2. On successful first-time linking, create a row with `CONNECTED`.
3. When the access token expires or becomes invalid, transition `CONNECTED` to `REAUTH_REQUIRED` if the application cannot refresh it.
4. Successful reauthorization of the same provider account returns the existing row to `CONNECTED` and replaces its credentials.
5. Creator-initiated disconnect transitions `CONNECTED` or `REAUTH_REQUIRED` to `DISCONNECTED`.
6. Provider-side revocation, when detected, transitions `CONNECTED` or `REAUTH_REQUIRED` to `REVOKED`.
7. Reconnecting the same provider account reuses the existing row. Do not create a duplicate.
8. Reconnecting a different provider account creates a separate row after successful verification.
9. Reconnect retains the account's category. The creator may change the category explicitly.
10. A provider account ID must not be linked to more than one creator.
11. `DISCONNECTED` and `REVOKED` accounts must not be synchronized or used for provider API calls.
12. `is_verified` means the provider's public verification badge only. It does not represent OAuth ownership verification.

## 3. OAuth linking transaction lifecycle

The OAuth transaction is temporary and separate from `creator_platform_profiles`. It records the creator's intent to connect a specific platform and category.

### States

| State | Meaning |
|---|---|
| `PENDING` | Transaction created; OAuth callback has not been accepted. |
| `PROCESSING` | A valid callback has atomically claimed the transaction; code exchange and provider account verification are in progress. |
| `SUCCEEDED` | Provider identity was verified and the social-account record was created or reused. |
| `FAILED` | Authorization, code exchange, provider identity verification, or linking failed. |
| `EXPIRED` | Transaction lifetime elapsed before it was claimed. |
| `CANCELLED` | Creator declined/cancelled authorization or explicitly cancelled the attempt. |

### Allowed transitions

```mermaid
stateDiagram-v2
    [*] --> PENDING: Creator starts linking

    PENDING --> PROCESSING: Valid callback atomically claims transaction
    PENDING --> EXPIRED: Expiration reached
    PENDING --> CANCELLED: Creator cancels or denies consent

    PROCESSING --> SUCCEEDED: Provider identity verified and account saved
    PROCESSING --> FAILED: Code exchange or identity verification fails
    PROCESSING --> FAILED: Account already linked to another creator
```

`PROCESSING` is a one-time claim: a callback must atomically change `PENDING` to `PROCESSING`. A replayed callback cannot claim the same transaction again. If processing is interrupted, the backend may safely mark the transaction failed after a defined timeout; the creator starts a new transaction.

### OAuth transaction rules

1. Generate a cryptographically random `state` value for each linking attempt.
2. Store only a hash of the state value.
3. Bind the transaction to the authenticated user, provider/platform, selected category, creation time, and expiry time.
4. Consume/claim state atomically before exchanging the authorization code. Reject replay attempts.
5. Validate state, expiry, user binding, and provider before exchanging the authorization code.
6. Use the exact redirect URI registered with the provider.
7. Use PKCE when supported by the selected provider flow; follow the provider's current requirements.
8. Do not place access tokens, refresh tokens, client secrets, or authorization codes in frontend URLs, logs, or API responses.
9. A failed, expired, or cancelled transaction cannot be reused. The creator must start a new linking attempt.
10. If the provider account is already linked to another creator, fail the transaction with a generic response that does not reveal the other creator's identity.

## 4. Linking and reconnect behavior

### First-time link

1. Creator chooses Instagram or YouTube and selects one category.
2. Backend creates an OAuth transaction.
3. Creator authorizes the provider.
4. Backend validates and claims the transaction.
5. Backend exchanges the code and obtains the stable provider account ID.
6. Backend checks that the provider account is not linked to another creator.
7. Backend creates the social-account row and stores credentials securely.
8. Transaction becomes `SUCCEEDED`; frontend receives only public account information and connection status.

### Reconnect

1. Creator starts a new OAuth transaction for the platform.
2. Backend verifies the provider account ID returned after authorization.
3. If it matches an existing account owned by this creator, reuse that row.
4. Keep the existing category unless the creator explicitly changes it.
5. Replace credentials and update profile fields; set status to `CONNECTED`.
6. If the provider account ID differs, treat it as a separate account and apply uniqueness checks.

## 5. Credential lifecycle

Credentials are stored separately from public social-account profile information, in a one-to-one credential record associated with the social account.

| Event | Expected handling |
|---|---|
| OAuth succeeds | Store issued credentials encrypted at rest. |
| Access token expires | Refresh only if provider supports refresh and a valid refresh token exists. |
| Refresh succeeds | Securely replace token values and expiry metadata. |
| Refresh fails or authorization is needed | Mark account `REAUTH_REQUIRED`; avoid endless retry loops. |
| Creator disconnects | Attempt provider revocation when supported; delete or invalidate local credentials; set `DISCONNECTED`. |
| Provider revokes authorization | Delete or invalidate local credentials; set `REVOKED` when detected. |
| Account reconnects | Verify the same provider account ID, then securely replace credentials. |

Encryption keys must be managed outside the database and source control. Tokens must never be returned to the React client or written to logs. Provider-specific refresh, expiry, and revocation behavior must be implemented separately.

## 6. Data invariants

- Each social account belongs to exactly one creator.
- Each social account has exactly one creator-selected category.
- A creator may connect multiple accounts on the same platform.
- `(platform, provider_account_id)` is globally unique.
- Existing `(creator_profile_id, platform, normalized platform_username)` uniqueness remains.
- `follower_count` is nullable and non-negative when present.
- `is_verified` represents the provider's public badge only.
- OAuth ownership verification is represented by successful linking, not by `is_verified`.
- Disconnect does not delete the social-account row.
- Only `CONNECTED` accounts with usable credentials may be synchronized.
- OAuth transaction records are short-lived and do not replace persistent social-account records.

## 7. Provider-specific verification notes

These are implementation notes to verify again when building each provider adapter.

### YouTube

- Use OAuth 2.0 for the authenticated creator's channel.
- Use `channels.list` with `mine=true` to identify the authenticated channel.
- For read-only channel access, request the least-privilege `youtube.readonly` scope.
- Persist the stable YouTube channel ID as `provider_account_id`, not just the mutable/display username.

Official documentation:
- https://developers.google.com/youtube/data/guides/authentication
- https://developers.google.com/youtube/data/guides/implementation/channels
- https://developers.google.com/youtube/data/reference/rest/v3/channels/list

### Instagram

- The Instagram Login API is intended for professional Instagram Creator and Business accounts.
- The basic read permission for Instagram Login is `instagram_business_basic`.
- Instagram Login does not require a Facebook Page; this differs from the Instagram API with Facebook Login.
- Confirm current account eligibility, app review, token lifetime, refresh, and revocation requirements before implementation.
- Persist the stable Instagram user/account ID as `provider_account_id`, not only the username.

Official documentation:
- https://developers.facebook.com/docs/instagram/platform/instagram-api/changelog/
- https://developers.facebook.com/docs/instagram-platform/instagram-graph-api/reference/ig-user/

## 8. Decisions still required before migration

- Confirm exact database column names and enum/check constraint values.
- Decide OAuth transaction retention and cleanup policy.
- Decide whether multiple active OAuth transactions per user/platform are allowed (recommended: allow, each with independent state and category).
- Define a timeout and recovery policy for transactions stuck in `PROCESSING`.
- Confirm provider-specific OAuth scopes, eligibility, redirect URIs, PKCE, token refresh, and revocation from current official docs at implementation time.
- Define audit events for connect, reconnect, disconnect, verification failure, and provider revocation.
- Confirm safe, non-disclosing API behavior when a provider account is already linked to another creator.

No migration or application code should be created until this document and the ERD/database design are reviewed and approved.
