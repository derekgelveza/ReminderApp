# API reference

Base URL: your HTTPS host (e.g. `https://api.example.com`). All bodies are JSON (`Content-Type: application/json`, max 32 KB). Timestamps are ISO-8601 UTC with whole seconds.

Authenticated endpoints need `Authorization: Bearer <accessToken>`.

## Errors

Every error looks like this:

```json
{ "code": "VALIDATION_FAILED", "message": "Some fields are invalid.", "fields": ["email"] }
```

`message` is safe to show to users. `fields` appears only on validation errors.

| Status | Common codes |
| --- | --- |
| 400 | `VALIDATION_FAILED`, `MALFORMED_REQUEST`, `INVALID_CODE`, `WEAK_PASSWORD`, `INVALID_INPUT`, `TUTORIAL_LIMIT` |
| 401 | `UNAUTHORIZED`: missing/expired token or wrong credentials. Try `/auth/refresh` once, then sign in |
| 403 | `EMAIL_NOT_VERIFIED`, `AI_CONSENT_REQUIRED`, `WRONG_PASSWORD`, `FORBIDDEN` |
| 404 | `NOT_FOUND` (also returned for other users' data) |
| 413 / 415 | `PAYLOAD_TOO_LARGE`, `UNSUPPORTED_MEDIA_TYPE` |
| 429 | `RATE_LIMITED`, `AI_DAILY_LIMIT` |
| 503 | `AI_BUSY` / `AI_UNAVAILABLE`: generation queue full or model down; retry later |
| 500 | `INTERNAL_ERROR` (details only in server logs) |

## Auth (public)

| Method | Path | Body | Success |
| --- | --- | --- | --- |
| POST | `/auth/signup` | `{email, password, displayName}` | 202 `{message}` |
| POST | `/auth/resend-verification` | `{email}` | 202 `{message}` |
| POST | `/auth/verify` | `{email, code, password}` | 200 tokens |
| POST | `/auth/login` | `{email, password}` | 200 tokens |
| POST | `/auth/refresh` | `{refreshToken}` | 200 tokens (new refresh token every time) |
| POST | `/auth/logout` | `{refreshToken}` | 204 |
| POST | `/auth/password-reset/request` | `{email}` | 202 `{message}` |
| POST | `/auth/password-reset/confirm` | `{email, code, newPassword}` | 200 `{message}` |

Tokens:

```json
{ "accessToken": "eyJ...", "expiresIn": 900, "refreshToken": "q1w2...", "tokenType": "Bearer" }
```

Notes:

- Passwords: 10–72 characters (bcrypt's limit), not a common password, not containing the email name.
- Signup, resend and reset-request always return the same 202 whether or not the email has an account.
- `/auth/verify` needs the **password from signup** as well as the 6-digit code. It signs the user in.
- Codes expire in 15 minutes. 5 wrong tries burns a code; resend has a 60-second cooldown and 10/day cap.
- Login: 10 wrong passwords locks the account for 15 minutes. The error is the same generic 401 throughout.
- Refresh tokens rotate. Reusing an old one revokes that whole login session (all devices from that login).
- Store the refresh token in the Keychain. Keep the access token in memory.

## Account (authenticated)

| Method | Path | Body | Success |
| --- | --- | --- | --- |
| GET | `/users/me` | | 200 user |
| PATCH | `/users/me` | `{displayName}` | 200 user |
| PUT | `/users/me/ai-consent` | `{consent: true\|false}` | 200 user |
| POST | `/users/me/password` | `{currentPassword, newPassword}` | 204, signs out everywhere |
| POST | `/users/me/logout-all` | `{}` | 204, revokes every token |
| DELETE | `/users/me` | `{password}` | 204, permanently deletes account + all data |

User:

```json
{ "id": "uuid", "email": "a@b.com", "displayName": "Dev", "aiConsent": true, "aiConsentAt": "2026-12-01T18:00:00Z",
  "aiGuidesUsedToday": 3, "aiGuidesDailyLimit": 20, "createdAt": "2026-12-01T17:00:00Z" }
```

## Tutorials (authenticated)

`{taskId}` is the iOS `TaskItem.id` UUID. Users can only ever see their own tutorials.

| Method | Path | Body | Success |
| --- | --- | --- | --- |
| GET | `/api/tutorials` | | 200 `{tutorials: [tutorial]}` (newest first, max 500) |
| GET | `/api/tutorials/{taskId}` | | 200 tutorial, or 404 if none saved |
| PUT | `/api/tutorials/{taskId}` | save body | 200 tutorial (create or replace, `source: "user"`) |
| DELETE | `/api/tutorials/{taskId}` | | 204 |
| POST | `/api/tutorials/{taskId}/generate` | generate body | 200 tutorial (`status: "ready"`, from the library) or 202 (`status: "pending"`) |
| POST | `/api/tutorials/{taskId}/report` | `{reason}` | 204 |

Generate body (mirrors `TaskSnapshot`):

```json
{ "title": "Change the oil", "categoryId": "cars", "prepItems": ["Motor oil"], "completionMode": "diy", "fresh": false }
```

- `fresh: true` ("Regenerate") skips the tutorial library and writes a new guide, which replaces the library entry. It counts toward the daily limit.
- `title` ≤ 100 chars, `prepItems` ≤ 20 × 60 chars. No links, email addresses or `< > { } [ ] | \ ``.
- `categoryId` ∈ `cars, house, yard, personal, general, health, pets, work, finance` or a custom `custom-<uuid>` (the model sees custom categories as "other").
- `completionMode` ∈ `diy, professional`.
- Needs AI consent (`403 AI_CONSENT_REQUIRED`), 10/minute burst limit, daily quota (`429 AI_DAILY_LIMIT`).
- **Never waits for the GPU.** A library hit returns `ready` immediately. Otherwise the tutorial is queued and returned as `pending`; poll `GET /api/tutorials/{taskId}` every ~2 s (usually 15–40 s) until `status` is `ready` or `failed` (`failureCode`: `AI_DAILY_LIMIT`, `AI_BUSY`, `AI_UNAVAILABLE`, `INTERRUPTED`, `ERROR`). You normally don't need to call this: syncing a new task starts its tutorial automatically.

Save body:

```json
{ "taskTitle": "Change the oil", "categoryId": "cars", "summary": "…", "steps": ["…"],
  "toolsAndSupplies": ["…"], "safetyNotes": ["…"], "videoIds": ["dQw4w9WgXcQ"] }
```

Tutorial:

```json
{
  "taskId": "uuid", "status": "ready", "failureCode": null, "taskTitle": "Change the oil", "categoryId": "cars",
  "scope": "in_scope", "source": "ai",
  "summary": "…", "steps": ["…"], "toolsAndSupplies": ["…"], "safetyNotes": ["…"],
  "videos": [ { "platform": "YouTube", "title": "…", "channel": "…", "url": "https://www.youtube.com/watch?v=…", "videoId": "…" } ],
  "disclaimer": "AI-generated. Check your owner's manual and stop if anything seems unsafe.",
  "createdAt": "…", "updatedAt": "…"
}
```

`status` is `pending`, `ready` or `failed`; content fields are empty until `ready`. `scope` is `in_scope`, `high_risk` (fixed "hire a licensed professional" card, no steps or videos) or `out_of_scope` (refusal card). When no specific videos were found, `videos` holds one YouTube **search** link with `videoId: null`.

## Sync (authenticated)

`POST /api/sync` (body up to 512 KB, 60 calls/minute) keeps the phone's reminders and custom categories backed up and restores them on other devices.

```json
{
  "cursor": "1733600000000",
  "tasks": [{ "id": "uuid", "title": "Change the oil", "categoryId": "cars", "dueDate": "2026-12-20T17:00:00Z",
              "reminderOffsetsMinutes": [10080, 0], "prepItems": ["Motor oil"], "completionMode": "diy",
              "recurrence": "never", "priority": "medium", "prepReminderEnabled": true, "alarmEnabled": false,
              "liveActivityEnabled": false, "completed": false, "createdAt": "2026-12-07T19:00:00Z",
              "updatedAt": "2026-12-07T19:05:00Z" }],
  "deletedTaskIds": ["uuid"],
  "categories": [{ "id": "custom-uuid", "name": "Boat", "updatedAt": "2026-12-07T19:00:00Z" }],
  "deletedCategoryIds": []
}
```

Response: `{cursor, tasks, deletedTaskIds, categories, deletedCategoryIds, tutorials: [{taskId, status, updatedAt}]}`. It holds everything that changed on the server since `cursor` (everything when `cursor` is null). Store the returned `cursor` for the next call.

Rules:

- Send only tasks changed since the last sync, at most 300 per call (batch larger uploads). Limits: 2,000 reminders and 100 custom categories per account.
- **Last edit wins** per task, by `updatedAt` (the phone's edit time). Deletions are tombstones that beat older edits and are kept for 90 days. Edit times more than 5 minutes in the future are treated as "now".
- A task's `id` is the phone's UUID, scoped to the account: one user's ids can never touch another user's rows.
- Deleting a task also deletes the user's copy of its tutorial; the shared library keeps the guide.
- **New or renamed tasks start their tutorial** (users with AI guides on). The `tutorials` list reports state changes, so the phone downloads `ready` ones with `GET /api/tutorials/{taskId}`.
- The returned cursor overlaps the previous call by a few seconds, so expect occasional duplicate rows; apply them idempotently.

## AI status (authenticated)

`GET /api/ai/status` → `{"available": true, "queued": 0}`. `available` means the model server is up and has the model. `queued` is the number of guides waiting or generating.

## Health (public)

`GET /health` → `{"status":"ok"}`
