# NEMOTEX Environment Configuration

## Android API configuration

Set the API base URL at Gradle build time:

```bash
# Android emulator
./gradlew assembleDebug -PnemotexApiBaseUrl=http://10.0.2.2:3000/v1/

# Physical phone on a private LAN
./gradlew assembleDebug -PnemotexApiBaseUrl=http://192.168.1.25:3000/v1/

# Production HTTPS deployment
./gradlew assembleDebug \
  -PnemotexApiBaseUrl=https://api.example.com/v1/ \
  -PnemotexApiEnvironment=production
```

- The emulator host `10.0.2.2` is only for an Android emulator.
- A physical phone must use a host or IP reachable on the same LAN.
- Production builds must use HTTPS. HTTP production configuration is rejected
  when `nemotexApiEnvironment=production`.
- The WebSocket URL is derived from the HTTP URL (`http` -> `ws`, `https` ->
  `wss`) and uses `/v1/ws`.
- Never commit credentials in Gradle properties. Put local overrides in
  `~/.gradle/gradle.properties` or an approved secret-injection system.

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
