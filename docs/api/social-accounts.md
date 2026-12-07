# Creator Social Accounts API

## List the authenticated creator's social accounts

```http
GET /api/social/accounts
Authorization: Bearer <creator JWT>
```

The endpoint requires an authenticated user with the `CREATOR` role. It derives the creator from the authenticated principal; the request does not accept a creator ID. The response contains only accounts owned by that creator.

The YouTube-only MVP returns safe account metadata. Disconnected YouTube profiles remain in the list with `connectionStatus` set to `DISCONNECTED`. Instagram profiles are not exposed by this endpoint while Instagram runtime support is disabled.

Example success response:

```json
{
  "success": true,
  "message": "Social accounts fetched successfully",
  "data": [
    {
      "profileId": "<social profile UUID>",
      "platform": "YOUTUBE",
      "platformUsername": "<channel name>",
      "profileUrl": "https://www.youtube.com/channel/<channel ID>",
      "followerCount": 123,
      "verified": false,
      "connectionStatus": "CONNECTED"
    }
  ],
  "timestamp": "<response timestamp>"
}
```

If the creator has no YouTube social profiles, `data` is an empty array:

```json
{
  "success": true,
  "message": "Social accounts fetched successfully",
  "data": [],
  "timestamp": "<response timestamp>"
}
```

The response never includes access tokens, refresh tokens, encrypted credentials, encryption-key versions, provider account IDs, or OAuth transaction details.

Requests without authentication receive `401`. Users without the `CREATOR` role receive `403`.

## Disconnect a social account

```http
DELETE /api/social/accounts/{profileId}
Authorization: Bearer <creator JWT>
```

The endpoint disconnects a social account owned by the authenticated creator.

The creator identity is derived from the authenticated principal. The endpoint does not accept a creator ID from the request.

For the YouTube-only MVP, Instagram disconnect requests are rejected because Instagram runtime support is disabled.

### Successful response

A successful disconnect returns HTTP `200`.

The operation:

- Deletes the locally stored social account credential.
- Updates the social profile's connection status to `DISCONNECTED`.
- Cancels pending or processing YouTube OAuth transactions for the creator to prevent an outstanding callback from restoring a disconnected connection.
- Retains the social profile record so it can still appear in the creator's account list.

Repeated disconnect requests are idempotent: disconnecting an already disconnected account does not create another connection or restore credentials.

**Important:** This operation removes credentials from the application. It does not revoke the application's access remotely through Google's OAuth revocation endpoint. The user may separately revoke application access through their Google Account settings.

### Error responses

| HTTP status | Meaning |
|---|---|
| `401 Unauthorized` | The request has no valid authentication. |
| `403 Forbidden` | The authenticated user does not have the `CREATOR` role. |
| `404 Not Found` | The social profile does not exist or does not belong to the authenticated creator. The same response is used to avoid disclosing another creator's account. |
| `409 Conflict` | The disconnect cannot proceed because of lock contention or because the requested platform is unsupported by the MVP. |

The endpoint never returns credential values, encrypted tokens, encryption-key versions, or internal OAuth transaction details.