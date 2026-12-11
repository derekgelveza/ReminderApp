# iOS integration

The app works fully offline without an account. Signing in (Settings › Account) turns on backup, sync and AI guides.

## Files (`reminderapp-ios/App/`)

| File | Purpose |
| --- | --- |
| `Services/Backend/BackendAPIClient.swift` | Every server call, token refresh, error mapping. Access token in memory, refresh token in the Keychain |
| `Services/Backend/BackendModels.swift` | Request and response types, including sync |
| `Services/Backend/KeychainTokenStore.swift` | Refresh token, this device only |
| `Services/Backend/TaskSyncService.swift` | Two-way sync of reminders, custom categories and tutorial status |
| `Services/Backend/LiveTutorialServices.swift` | Guide and video services for the detail screen: saved copy → server → offline mock |
| `Models/SavedTutorial.swift` | The phone's copy of a tutorial, for its own tasks only |
| `Views/AccountSectionView.swift` | Settings › Account: sign in, create account, verify, reset password, AI guides switch, sync status, sign out, delete account |

Changes to existing files are small:

- `ReminderAppApp`: registers `SavedTutorial`, configures sync.
- `SeedDataService`: remembers the sample reminders so they aren't uploaded unless edited.
- `TaskDetailViewModel`: defaults to the live services.
- `AppTabsView`: starts a sync when anything changes or the app opens.
- `SettingsView`: shows the account section.
- `AppInfo.plist`: adds the `APIBaseURL` key.

## Setup

`APIBaseURL` in `AppInfo.plist` is the server's https address. In git it is set to the live backend, `https://reminder.howellsas.com`, which is what the TestFlight build uses. For local testing point it at your own server; an empty value means "no server" and the app runs fully offline.

## How data flows

```text
edit / add / delete a reminder ──► SwiftData (phone, instantly) ──~2 s──► POST /api/sync ──► server copy
                                                                               │
                                       new task + AI guides on ──► server starts its tutorial
                                                                               │
phone ◄── GET /api/tutorials/{id} ◄── sync reports "ready" ◄── library hit (instant) or GPU (15–40 s)
```

- **Sync runs** when the app opens or comes to the foreground, about 1.5 s after any change to a reminder or custom category, after sign-in, and from "Sync now" in Settings. No editor code had to change: sync compares a fingerprint of every task with what it last sent.
- **Another phone:** signing in pulls every reminder and category down and schedules their notifications.
- **Conflicts:** the most recent edit wins per reminder; a deletion beats older edits. An edit made on the phone while a sync is in flight is kept and sent next time.
- **Sample reminders** from first launch stay on the phone and aren't uploaded unless edited.
- **Sign-out** offers to keep the reminders on the phone or remove them (they stay in the account either way). Removing is the right choice on a shared phone.
- **Delete account** removes everything on the server; reminders on the phone stay.

## Tutorials on the detail screen

1. The phone's `SavedTutorial` if it is ready: instant, offline.
2. Otherwise the server. If it has no tutorial (or the title changed), the app asks for one. The server answers at once, from the library or with "pending", and the screen shows its existing "Making a simple plan…" state for up to ~90 s while the GPU works. The result is saved on the phone.
3. Signed out, AI guides off, offline or failed: the built-in mock guide, as before.

Usually step 1 already has it: the server started the tutorial when the new task synced, and the phone downloaded it in the background.

## Guide buttons

Under a guide that came from the server, the detail screen shows:

- **Regenerate:** asks for a brand-new guide (`fresh: true` skips the tutorial library and replaces its entry). Counts toward the daily limit.
- **Report:** a short form that sends the reason to `POST /api/tutorials/{taskId}/report` for review (App Store 1.2 / 1.4).

They're hidden on the offline guide.

## Still to build in the UI

Change password (`changePassword(current:new:)`) and sign out of all devices (`logoutEverywhere()`) are in the client, with no UI yet.

## Errors

The live services fall back to the offline guide on any error, so the detail screen never shows one. Settings shows sync errors as "Backup paused: …".
