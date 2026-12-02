# Better Reminder App

## Team Members
Derek Gelvez
Jeffrey Fuhriman
Devin Howell
Allen Bulleigh

## Software Description
The purpose of this software is to allow a user to create a reminder, tell user what they might need to complete said task, and provide instructions

## Architecture
Java/Springboot backend
Swift frontend
Supabase db

## Local auth testing

Start the Spring Boot API from `User/` with `./mvnw spring-boot:run`. The local `.env` is configured for PostgreSQL at `localhost:5432/better_planner`; replace `your_local_postgres_password` with your local password first. The SwiftUI app uses `http://localhost:8080` when running in the iOS Simulator. On a physical device, update `baseURL` in `frontend/ReminderApp/Services/AuthAPI.swift` to the computer's LAN IP.

Email verification is disabled for local testing. After signup, copy the verification code from the Spring Boot log and enter it in the app. Set `APP_EMAIL_VERIFICATION_ENABLED=true` when Gmail SMTP is configured.

Available auth endpoints:

* `GET /api/health`
* `POST /auth/signup` with `{ "username": "Ada", "email": "ada@example.com", "password": "password" }`
* `POST /auth/login` with `{ "email": "ada@example.com", "password": "password" }`
* `POST /auth/verify` with `{ "email": "ada@example.com", "verificationCode": "123456" }`
* `POST /auth/resend-verification` with `{ "email": "ada@example.com" }`

Each `/auth/*` endpoint allows 10 requests per minute per client IP (HTTP 429 after that). Five wrong passwords lock an account for 15 minutes, and five wrong verification codes cancel the code so a new one must be requested.

* `DELETE /users/me` with `Authorization: Bearer <token>` permanently deletes the signed-in user's account (returns 401 if the session expired)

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
