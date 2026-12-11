# Better Reminder App

## Team Members
Derek Gelvez
Jeffrey Fuhriman
Devin Howell
Allen Bulleigh

## Software Description
The purpose of this software is to allow a user to create a reminder, tell user what they might need to complete said task, and provide instructions

## Status (Dec 10, 2026)

- **Backend is live** at `https://reminder.howellsas.com` (`GET /health`), hosted on Devin's k3s homelab behind a Cloudflare Tunnel.
- **iOS app is on TestFlight**, pointed at the live backend (`APIBaseURL` in `reminderapp-ios/AppInfo.plist`).
- `main` now contains everything from `integration`, `Week12` and `feature/secure-backend-ai-tutorials` (see [docs/MERGE_PLAN.md](docs/MERGE_PLAN.md)).

Still needed before App Store submission:

- [ ] Privacy policy (and the App Store privacy label / age-rating answers that cover the AI guides)
- [ ] A pre-verified demo account and Review Notes for Apple's reviewer
- [ ] Change password / sign out of all devices screens (the API and the Swift client calls exist; no UI yet)

See [ReminderApp — App Store Publishing Risk Review.md](<ReminderApp — App Store Publishing Risk Review.md>) for the full checklist.

## iOS project
Open `reminderapp-ios/ReminderApp.xcodeproj` in Xcode and select the shared `ReminderApp` scheme. The active iOS code and assets are in `reminderapp-ios/App`; the widget is in `reminderapp-ios/HeadsUpWidget`. Both are part of this GitHub repository.

## Architecture
```text
iPhone app (SwiftUI + SwiftData, works offline)
   │ HTTPS, JWT
   ▼
Cloudflare Tunnel ─> Traefik (k3s) ─> reminder-api (Spring Boot, User/)
                                        ├─> Postgres (in-cluster primary) ──nightly copy──> Supabase (secondary)
                                        ├─> Ollama on the homelab GPU (via gpu-gate in production)
                                        ├─> SearXNG (self-hosted web search) + guarded page reader
                                        ├─> YouTube Data API (optional)
                                        └─> SMTP (verification and reset codes)
```

- **Swift frontend** (`reminderapp-ios/`): reminders live on the phone and work without an account. Signing in turns on backup/sync, restore on a new phone, and AI how-to guides.
- **Java/Spring Boot backend** (`User/`): accounts (email verification, password reset, account deletion), reminder sync, a shared tutorial library, and AI guides generated in the background on a self-hosted model with web search. No hosted AI provider; AI output always carries a safety note and videos are plain links out to YouTube.
- **Postgres**: in-cluster primary, Supabase kept as a secondary and failover target.

Full architecture and setup: [docs/server/README.md](docs/server/README.md) ([API](docs/server/API.md), [security](docs/server/SECURITY.md), [AI design](docs/server/AI.md), [iOS integration](docs/server/IOS_INTEGRATION.md))

## Local backend testing

From `User/`: copy `.env.example` to `.env`, fill it in (a local Postgres works: run `create role anon nologin; create role authenticated nologin;` and then `User/db/schema.sql` against it first, as the cluster's `db-init` Job does), then `./mvnw spring-boot:run` and check `GET http://localhost:8080/health`. Auth, tutorial, sync and AI endpoints are listed in [docs/server/API.md](docs/server/API.md). The merged backend combines the hardening from the `Week12` and `feature/secure-backend-ai-tutorials` branches; see [docs/MERGE_PLAN.md](docs/MERGE_PLAN.md).

## Software Features

* [x] Allow user to make a reminder (categories incl. custom ones, priorities, two reminder times, notifications, widget, live activities)
* [x] Reminder will inform user of what they need (prep items per task)
* [x] Application will provide instructions (AI how-to guide plus YouTube tutorial links, with Regenerate and Report buttons)
* [x] Optional account: sign up, email verification, password reset, delete account
* [x] Backup and sync of reminders across devices
* [ ] Change password and sign out everywhere in the app UI
* [ ] Published on the App Store

## Team Communication
Text
In class

## Team Responsibility

|Responsibility                      |Team Member(s)              |
|------------------------------------|----------------------------|
|Conducting Meetings                 |               Allen/Devin             |
|Maintaining Team Assignment List    |        Derek/Jeff                    |
|Ensuring GitHub is Working          |           Allen/Derek                 |
|Maintaining Documentation           |         Devin/Derek                   |
|Create & Display Presentations      |      Jeff/Devin                      |
|Submit Team Assignments             |      Derek                      |

## Reflections
