# NEMOTEX Environment Configuration

## Android API configuration

Set the API base URL at Gradle build time. The build fails when no URL is
set. It does not silently use the emulator address.

```bash
# Android emulator only (explicit opt-in)
./gradlew assembleDebug \
  -PnemotexApiBaseUrl=http://10.0.2.2:3000/v1/ \
  -PnemotexApiEnvironment=emulator

# Physical phone on a private LAN (development)
./gradlew assembleDebug -PnemotexApiBaseUrl=http://192.168.1.25:3000/v1/

# Production HTTPS deployment
./gradlew assembleDebug \
  -PnemotexApiBaseUrl=https://api.example.com/v1/ \
  -PnemotexApiEnvironment=production
```

- The same URL can be set with the `NEMOTEX_API_BASE_URL` environment
  variable. `-PnemotexApiBaseUrl` wins when both are set.
- In GitHub Actions, set the repository variable `NEMOTEX_API_BASE_URL` to the
  HTTPS backend URL ending in `/v1/`. The Android CI workflow passes it to
  Gradle and fails the APK build when the variable is missing or is not HTTPS.
  The workflow prints `Building APK with API base URL: ...` so the built URL
  is visible in the log.
- The emulator host `10.0.2.2` is only for an Android emulator. A phone cannot
  reach it.
- A physical phone must use an HTTPS host, or a LAN IP reachable on the same
  network.
- Production builds must use HTTPS. HTTP production configuration is rejected
  when `nemotexApiEnvironment=production`.
- The WebSocket URL is derived from the HTTP URL (`http` -> `ws`, `https` ->
  `wss`) and uses `/v1/ws`.
- Never commit credentials in Gradle properties. Put local overrides in
  `~/.gradle/gradle.properties` or an approved secret-injection system.

Network errors in the Android app are logged under the `NEMOTEX-NET` tag. The
log writes the method, scheme, host, port, path (without query), the
`authenticated` flag and the error type/message. It never writes passwords,
access tokens, refresh tokens or authorization headers.

## Backend environment

Copy `backend/.env.example` to `backend/.env` for local development and set:

- `DATABASE_URL`: PostgreSQL connection URL.
- `JWT_ACCESS_SECRET`: a long random secret. Production startup fails if it is
  missing.
- `JWT_ACCESS_TTL_SECONDS`: access-token lifetime, 60–3600 seconds.
- `REFRESH_TTL_DAYS`: refresh-session lifetime, 1–365 days.
- `MEDIA_DIR`: a private persistent directory or mounted volume.
- Optional provider configuration documented in `.env.example`.

## Voice and video calls (STUN/TURN)

Calls need at least one STUN or TURN URL. With none set, calls are off:
`GET /v1/calls/config` returns `enabled: false` and `POST /v1/calls` returns
503.

- `CALL_ICE_SERVERS`: legacy JSON array of STUN-only ICE server objects.
  TURN URLs, `username` and `credential` are rejected at startup so static
  TURN credentials cannot reach the client.
- `CALL_STUN_URLS`: optional comma-separated `stun:` or `stuns:` URLs.
- `TURN_URLS`: comma-separated `turn:` or `turns:` URLs for a self-hosted
  coturn server. Requires `TURN_SHARED_SECRET`.
- `TURN_SHARED_SECRET`: coturn `static-auth-secret`, at least 32 characters.
  Keep it only in the backend environment. Never put it in the Android app,
  API responses, logs or source control.
- `TURN_CREDENTIAL_TTL_SECONDS`: lifetime of each generated TURN credential,
  60–86400 seconds (default 3600).

The backend generates one TURN REST credential per authenticated user on each
`GET /v1/calls/config` request. The username is `<expiryUnixSeconds>:<userId>`
and the credential is `base64(HMAC-SHA1(TURN_SHARED_SECRET, username))`. The
response also returns `turnCredentialExpiresAt`. The shared secret is never
returned. STUN entries stay separate and carry no credentials.

Self-hosted coturn setup, firewall ports, secret management, rotation and
expiration are documented in [docs/CALLS_TURN.md](CALLS_TURN.md). No TURN
server is deployed by the repository.

## Push notifications (Firebase Cloud Messaging)

Push is optional. Without configuration the app still works and does not
register a token. To turn push on, use the same Firebase project on the phone
build and on the backend.

Backend deployment setting:

- `FCM_SERVICE_ACCOUNT_JSON`: the Firebase service-account JSON, as one line.
  The server signs FCM HTTP v1 requests with it. Never put this value in the
  Android app, Gradle files or source control. Without it the server stores
  tokens but sends no push.

Android build values (Gradle properties or GitHub Actions secrets):

- `nemotexFcmProjectId` / secret `NEMOTEX_FCM_PROJECT_ID`
- `nemotexFcmAppId` / secret `NEMOTEX_FCM_APP_ID`
- `nemotexFcmApiKey` / secret `NEMOTEX_FCM_API_KEY`
- `nemotexFcmSenderId` / secret `NEMOTEX_FCM_SENDER_ID`

When all four values are set, the app creates the `messages` and `calls`
notification channels, registers its FCM token for the signed-in user, and
removes the token on sign-out. Android 13 and newer also ask for
`POST_NOTIFICATIONS` at runtime. The token is tied to the device from the
session. Logout, device revocation and password reset remove the device's
tokens on the server.

Background and terminated-app notifications need a physical device with
Google Play services. Message pushes use the `messages` channel, a per-chat
tag and collapse key, a 24-hour TTL, and private lock-screen visibility.
Stealth Mode and message preview settings are applied on the server before
the payload is sent.

Required Android Firebase options are client values, not secrets in the
service-account sense, but keep them out of source control. Never add a
service-account JSON to the APK.

## Production media storage

The current storage implementation is a private local filesystem. It is suitable
for a single-server deployment only if `MEDIA_DIR` is mounted on durable storage
and included in backup/restore operations. Container-only or ephemeral
filesystem storage is not durable.

Before deployment, configure one of:

1. A persistent volume mounted at `MEDIA_DIR`, with restricted permissions and
   backup/retention policy.
2. A replacement object-storage implementation behind
   `MediaStorageService`, with private bucket access, server-side encryption,
   lifecycle cleanup and authorized download paths.

Do not use the public web root for media storage. Do not place secrets or
credentials in source control or Gradle/Android resource files.
