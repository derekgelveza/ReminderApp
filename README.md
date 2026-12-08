# Better Reminder App

## Team Members
Derek Gelvez
Jeffrey Fuhriman
Devin Howell
Allen Bulleigh

## Software Description
The purpose of this software is to allow a user to create a reminder, tell user what they might need to complete said task, and provide instructions

## iOS project
Open `reminderapp-ios/ReminderApp.xcodeproj` in Xcode and select the shared `ReminderApp` scheme. The active iOS code and assets are in `reminderapp-ios/App`; the widget is in `reminderapp-ios/HeadsUpWidget`. Both are part of this GitHub repository.

## Architecture
Java/Springboot backend (`User/`): accounts, saved tutorials, AI tutorials on a self-hosted GPU model with web search
Swift frontend (`reminderapp-ios/`)
Postgres db (in-cluster primary, Supabase secondary)

Backend docs: [docs/server/README.md](docs/server/README.md) (setup, [API](docs/server/API.md), [security](docs/server/SECURITY.md), [AI design](docs/server/AI.md), [iOS integration](docs/server/IOS_INTEGRATION.md))

## Local backend testing

From `User/`: copy `.env.example` to `.env`, fill it in (a local Postgres works: run `create role anon nologin; create role authenticated nologin;` and then `User/db/schema.sql` against it first, as the cluster's `db-init` Job does), then `./mvnw spring-boot:run` and check `GET http://localhost:8080/health`. Auth, tutorial, sync and AI endpoints are listed in [docs/server/API.md](docs/server/API.md). The merged backend combines the hardening from the `Week12` and `feature/secure-backend-ai-tutorials` branches; see [docs/MERGE_PLAN.md](docs/MERGE_PLAN.md).

## Software Features

* [ ] Allow user to make a reminder
* [ ] Reminder will inform user of what they need
* [ ] Application will provide instructions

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
