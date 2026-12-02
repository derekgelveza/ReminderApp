# iOS integration

New files in `reminderapp-ios/ReminderApp/Services/Backend/` (picked up automatically by the Xcode project's synchronized folder):

| File | Purpose |
| --- | --- |
| `BackendAPIClient.swift` | All endpoints, token refresh, error mapping |
| `BackendModels.swift` | Codable request/response types |
| `KeychainTokenStore.swift` | Refresh token in the Keychain (this device only) |
| `LiveTutorialServices.swift` | `LiveAIStepsService` and `LiveVideoRecommendationService`, drop-in replacements for the mocks |

Nothing existing was changed: the app still runs on the mocks until you switch.

## 1. Set the server URL

Target → Info → add `APIBaseURL` (String) = `https://api.example.com`. Only `https` URLs are accepted. The URL isn't secret; no keys ever go in the app.

## 2. Switch the detail screen to live services

```swift
TaskDetailViewModel(aiService: LiveAIStepsService(), videoService: LiveVideoRecommendationService())
```

Both share one request per task (`TutorialRepository`). They return the saved tutorial if one exists, otherwise generate one, but only for a signed-in user who has opted in.

## 3. Screens the app still needs (App Store)

- **Sign in / sign up / verify / reset password**, using `BackendAPIClient.shared.signup`, `.verify(email:code:password:)`, `.login`, `.requestPasswordReset`, `.confirmPasswordReset`. Keep reminders usable without an account (guideline 5.1.1(v)); ask for sign-in only when the user taps an AI guide.
- **AI consent** before the first guide: say the task title, category and prep items are processed on your server and the title may be used to search the web, then call `setAIConsent(true)`. Offer a toggle in Settings to withdraw (`setAIConsent(false)`). Guideline 5.1.2(i).
- **Settings → Delete account**: confirm, ask for the password, call `deleteAccount(password:)`.
- **"Generate guide" button** instead of auto-generating on open (set `generateIfMissing: false` on both services and call `TutorialRepository.shared.regenerate(for:)` from the button). Saves quota.
- **Report this guide** → `reportTutorial(taskID:reason:)`.
- Show `disclaimer` (already appended to safety notes by `LiveAIStepsService`) and render all AI text as plain `Text`, never Markdown with links.

Generation takes 15–40 s on the GPU (the client allows 100 s), so show a progress state and don't block the rest of the screen. Cached guides come back instantly.

## Errors to handle

| `BackendError` | Show |
| --- | --- |
| `.notConfigured` | Fall back to the mock guide |
| `.signedOut` | Sign-in sheet |
| `.consentRequired` | Consent screen |
| `.server(429, "AI_DAILY_LIMIT", msg)` | `msg` |
| `.server(503, "AI_BUSY", msg)` | `msg` (GPU busy; let them retry) |
| `.server(403, "EMAIL_NOT_VERIFIED", _)` | Verify-code screen |
| anything else | `error.localizedDescription` |
