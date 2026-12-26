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
