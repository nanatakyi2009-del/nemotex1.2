# NEMOTEX

Android-first, secure, modular messaging platform.

This repository holds the foundation built from the NEMOTEX development
playbooks:

- `backend/` — NestJS + TypeScript + Prisma + PostgreSQL API.
- `android/` — Kotlin + Jetpack Compose Android app.
- `web/` — single-page web client, installable as a desktop PWA.
- `docs/` — architecture, roadmap status, review notes and API contract.

See [docs/ROADMAP.md](docs/ROADMAP.md) for what is done and what was not
verified. See [docs/PHASE10_REVIEW.md](docs/PHASE10_REVIEW.md) for the
security review and the release checklist.

## Requirements

- Node.js 24+ and npm (backend).
- PostgreSQL 16 for running the API (tests use a bundled PostgreSQL binary
  and need no system install).
- JDK 17 and the Android SDK (platform 36, build-tools 36.0.0) for Android.
- A modern browser for the web client (no build step).

## Backend quick start

```bash
cd backend
cp .env.example .env        # set DATABASE_URL and JWT_ACCESS_SECRET
npm install
npm run prisma:migrate      # applies committed migrations
npm run build
npm start                   # API at http://localhost:3000/v1, web client at http://localhost:3000/
npm test                    # build + e2e tests with a private PostgreSQL
```

Optional server settings (see `backend/.env.example`): `MODERATION_EMAILS`
(comma-separated moderator emails), `RESEND_API_KEY`, `SENT_API_KEY`,
`FCM_SERVICE_ACCOUNT_JSON`, `CALL_ICE_SERVERS` / `CALL_STUN_URLS`,
`TURN_URLS` + `TURN_SHARED_SECRET`, `ARK_API_KEY` + `ARK_MODEL`. Self-hosted
TURN and credential security are described in [docs/CALLS_TURN.md](docs/CALLS_TURN.md).

The API contract is in [docs/api/openapi.yaml](docs/api/openapi.yaml).

## Web client

Open `http://localhost:3000/` while the backend runs. The client is served
from `web/` at `/`. It supports sign-in, account creation, the chats list,
starting a chat by username, reading and sending messages and sign-out. Open
chat messages refresh by polling every 5 seconds (browsers cannot send the
auth header on a WebSocket).

Install as a desktop app: in Chrome or Edge open the site and choose
"Install NEMOTEX" from the address bar or menu. No native desktop installer
is built.

Check the helper functions with `node --test web/app.test.mjs`.

## Android quick start

The API base URL is required at build time. The build stops when it is
missing. It does not fall back to the emulator address for a phone build.

```bash
cd android

# Unit tests with the emulator URL (explicit opt-in):
./gradlew testDebugUnitTest \
  -PnemotexApiBaseUrl=http://10.0.2.2:3000/v1/ \
  -PnemotexApiEnvironment=emulator

# Debug APK for a physical phone. Use the real HTTPS backend URL:
./gradlew assembleDebug -PnemotexApiBaseUrl=https://<backend-host>/v1/
# output: app/build/outputs/apk/debug/app-debug.apk
```

You can also set the `NEMOTEX_API_BASE_URL` environment variable or the
`nemotexApiBaseUrl` property in `~/.gradle/gradle.properties`. In GitHub
Actions, set the repository variable `NEMOTEX_API_BASE_URL` to the HTTPS
backend URL ending in `/v1/`. The Android CI workflow passes it to Gradle and
refuses to build the APK when it is missing or not HTTPS.

## Status

Phases 0–11 are implemented in code on the backend, Android and web client,
with tests where listed in the roadmap. No Android device or emulator was
available in this environment, and no live provider keys (push, email, SMS,
TURN, BytePlus) or browser run were available, so device flows, live provider
delivery and the web UI in a browser are not verified. No store release or
signed build was made.
