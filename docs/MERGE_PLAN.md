# Repository audit and merge plan (Dec 7, 2026)

> **Done (Dec 8, 2026):** `integration` was merged into `main`, followed by PR #3 (iOS `APIBaseURL` → `https://reminder.howellsas.com`). `main` is now the branch to work from and the one production builds from.

## Branches on GitHub

| Branch | Last commit | What it holds |
| --- | --- | --- |
| `main` | Dec 7, Jeffrey: "Consolidate iOS project and update reminders" | iOS app moved to `reminderapp-ios/App`, tabs (Add / Home / Settings), calendar, widget, live activities, alarms, custom categories, priorities, two reminder times. Backend: Derek's original `User` module |
| `Week12` | Dec 2, Derek | Auth hardening on the original backend: lockout, code-attempt limits, `/auth/*` rate limit, `DELETE /users/me`, `/api/health`, H2 tests |
| `feature/secure-backend-ai-tutorials` | Dec 1, Devin | Full backend rewrite: refresh tokens, password reset, tutorials API, local-GPU AI guides, Supabase schema, k3s deploy, iOS API client |
| `integration` (new, this bundle) | Dec 7 | All three merged with conflicts resolved, plus sync, tutorial library and account UI |

## How the merge was done

1. Branched `integration` from today's `main`.
2. Merged `feature/secure-backend-ai-tutorials`: no conflicts. The iOS API client was moved from the old `reminderapp-ios/ReminderApp/Services/Backend` (no longer part of the Xcode project after Jeffrey's restructure) to `reminderapp-ios/App/Services/Backend`.
3. Merged `Week12`: 13 conflicts, all in the backend, because both branches rewrote the same auth files. Resolution keeps the feature branch's implementation, which already does everything Week12 added:

| Week12 piece | Kept as |
| --- | --- |
| `AuthRateLimitFilter` (10/min per IP) | `RequestGuardFilter` + `RateLimitService` (per IP and per email, per endpoint) |
| Lockout after 5 wrong passwords | Lockout after 10 (15 min), same generic error |
| 5 wrong codes cancel the code | Same, plus HMAC-hashed codes |
| `DELETE /users/me` (no password) | `DELETE /users/me` with password confirmation |
| `GET /api/health` | `GET /health` |
| `response/UserResponse` | `dto.UserDtos.UserResponse` |
| `AuthenticationExceptionHandler` | `GlobalExceptionHandler` |
| Default `JWT_SECRET_KEY` in `application.properties` | **Removed.** `JWT_SECRET` is required and has no default |
| `AccountDeletionTests`, `AuthSecurityTests` (H2) | Removed: they test Week12's request shapes, and the merged backend uses Postgres-only SQL (atomic upserts). Follow-up below |

4. Added the new work on top (next section).

### Merging into `main` without conflicts

`integration` contains every commit of all three branches, so:

1. Push `integration` and open **one** PR: `integration` → `main`. GitHub shows it as conflict-free, because `main` is already merged into it.
2. After it merges, `Week12` and `feature/secure-backend-ai-tutorials` show as fully merged; delete them.
3. If anyone pushes to `main` before the PR merges, merge `main` into `integration` again. Only files both sides touched can conflict.

## Audit: what the code does today

### iOS (main)

| Feature | Status |
| --- | --- |
| Add / Home / Settings tabs, calendar on Home | Working, local only |
| Reminders with two reminder times, priority, repeat, prep items | Working, SwiftData |
| Notifications, alarms (AlarmKit), Lock Screen live activities, widget | Working |
| Custom categories (`custom-<uuid>`) | Working locally. **The server rejected these ids** (and the new `general` category) → fixed |
| How-to guide and videos on the detail screen | Mock only (`MockAIStepsService`) → now live with offline fallback |
| Settings › Account | "Login coming soon" → now real sign-in |
| iOS API client from the backend branch | Sat in a folder the Xcode project no longer includes → moved into `App/` |
| `APIBaseURL` | Missing from `AppInfo.plist` → added (empty; fill in your server's https URL) |

### Backend (merged)

Accounts and sessions, password reset, account deletion, tutorials, AI guides on the local GPU, rate limits. See [server/API.md](server/API.md).

### Found during the audit, still open

- **Derek's `AuthAPI.swift`** (referenced in the Week12 README) was never pushed. If it exists, it targets Week12's request shapes (`username`, `verificationCode`). The merged API uses `displayName` and `code` + `password`; `BackendAPIClient.swift` already implements every call.
- **Week12's tests** need rewriting for the merged API against a real Postgres (Testcontainers), since the backend uses Postgres-only SQL.
- **The committed JWT key** is still in `Week12`'s history on GitHub. The merged code never uses it; never set it as `JWT_SECRET` anywhere.
- ~~Video links: TikTok and Instagram search pages~~ removed; the offline guide links YouTube only.
- ~~Deployment target mismatch~~ fixed: the project default was iOS 26.5 while both targets were 18.6. iOS 26 features (AlarmKit) are already behind `#available` checks, so everything is now 18.6.
- **`AI_SETUP.md`** describes the earlier plan; [server/AI.md](server/AI.md) and [server/IOS_INTEGRATION.md](server/IOS_INTEGRATION.md) describe what's built.

## New in `integration`

1. **Sign-in is server-side.** Settings › Account signs in, creates an account, verifies the emailed code, resets a password, signs out and deletes the account, all through the server. The phone keeps only the refresh token, in the Keychain.
2. **Reminders are backed up.** Every task and custom category is saved on the phone first and synced to the server (`POST /api/sync`): changes go up within ~2 seconds of an edit and whenever the app opens. Signing in on another phone restores everything. The rules are in [server/API.md](server/API.md#sync-authenticated).
3. **Tutorials live in both places.** The server keeps the whole tutorial library: every guide ever generated, reused instantly for anyone with the same task. Each phone stores only the tutorials for its own tasks (`SavedTutorial` in SwiftData), so they open instantly and offline.
4. **New tasks get a tutorial automatically.** When a new task reaches the server (users with AI guides on), the server starts its tutorial right away: from the library at once, or on the GPU in the background (usually 15–40 s). The phone downloads it on the next sync, and keeps checking every 3 s while one is generating. Opening the task waits for it if it isn't ready yet.
5. **The model stays loaded.** The server warms the model at startup and every 20 minutes, so a new tutorial doesn't wait for the model to load.
6. **Guide buttons:** Regenerate and Report under server guides on the detail screen.
7. **Deploy packager:** `deploy/package.py --host reminder.howellsas.com` checks the hostname is free, builds the image, and renders the manifests plus a private Secrets file (see [server/README.md](server/README.md)).
