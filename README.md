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
security review and the release checklist. See
[docs/DEPLOYMENT.md](docs/DEPLOYMENT.md) for the phone testing deployment
guide (GitHub Actions APK, Render backend, Neon database).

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
`FCM_SERVICE_ACCOUNT_JSON`, `CALL_ICE_SERVERS`, `ARK_API_KEY` + `ARK_MODEL`.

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

```bash
cd android
./gradlew testDebugUnitTest
./gradlew assembleDebug     # output: app/build/outputs/apk/debug/app-debug.apk
```

The default API URL is `http://10.0.2.2:3000/v1/` for the Android emulator.
For a real phone or a hosted backend, set `-PnemotexApiBaseUrl=https://host/v1/`
or set the GitHub repository variable `NEMOTEX_API_BASE_URL`. The Android CI
workflow passes that variable to Gradle and uploads the debug APK as the
`nemotex-debug-apk` artifact. When the variable is not set, CI keeps using
the emulator default.

## Phone testing deployment

See [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md) for step-by-step phone
instructions:

- Set `NEMOTEX_API_BASE_URL` and run **Android CI** to build the APK.
- Download the `nemotex-debug-apk` artifact from GitHub Actions.
- The existing Render service points to the older `NEMOTEX` repository. Do
  not change it. Create a separate free Render service for
  `nanatakyi2009-del/nemotex1.2` (root `backend`, build
  `npm install --include=dev && npm run build`, start `npm start`, health
  `/v1/health`).
- Create Neon PostgreSQL, set the repository secret `NEON_DIRECT_URL` and the
  variable `NEMOTEX_NEON_HOST`, and apply migrations with
  `npm run prisma:migrate` from a computer now. The manual **Apply Neon
  migrations (manual only)** workflow needs `main` to contain its file before
  GitHub shows the Run workflow button. That activation needs owner approval.
- Uploaded media is stored on the Render Free local disk, which is
  temporary. Files can disappear after a restart or sleep. Cloudflare R2 is
  the suggested free option for later; it needs new credentials and a code
  change.

Optional features (email, SMS, push, calls, server AI, moderation) stay off
until their credentials or settings are configured on Render.

## Status

Phases 0–11 are implemented in code on the backend, Android and web client,
with tests where listed in the roadmap. No Android device or emulator was
available in this environment, and no live provider keys (push, email, SMS,
TURN, BytePlus) or browser run were available, so device flows, live provider
delivery and the web UI in a browser are not verified. No store release or
signed build was made. Phone testing on Render and Neon is documented in
[docs/DEPLOYMENT.md](docs/DEPLOYMENT.md); media storage on the Render Free
disk is temporary.
