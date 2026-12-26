# NEMOTEX Stability and Reliability Audit

## Audit scope

This is the initial source audit for the `stability/reliability-upgrade` branch.
It covers the Android app, backend, database schema, messaging, media, calls,
Nearby Chat, authentication, CI workflows and environment configuration.

## Baseline results

- Backend test suite: attempted, but 13 suites failed in this environment
  because `initdb` refuses to run as root. The failures are environmental;
  unit suites that do not require PostgreSQL passed.
- Android unit tests/build: attempted, but Gradle's daemon disappeared during
  startup in the first environment run. This is a build-environment failure,
  not a recorded passing test result.

## Findings

| Severity | Issue | Location | Why it matters | Proposed solution | Verification |
|---|---|---|---|---|---|
| Critical | Nearby incoming connections are accepted automatically | `android/app/src/main/java/com/nemotex/app/data/nearby/NearbyTransport.kt` | An adjacent or discovered device can start a transport connection and receive chat payloads without explicit approval. | Require an in-app approval state, reject unsolicited requests, issue a pairing confirmation and bind an endpoint to the approved session. | Unit-test accept/reject/expired states; perform two-device pairing test. |
| Critical | Nearby transport has no application-level identity verification or data confidentiality | `NearbyTransport.kt`, `NearbyChatRepository.kt` | Endpoint identity can be spoofed or reassigned and payloads are only protected by Play Services transport assumptions. | Add pairing-code verification and authenticated encryption with a per-session key; never expose private data before approval. | Pairing, wrong-code and unauthorized-device tests on two devices. |
| High | API base URL defaults to emulator-only `10.0.2.2` | `android/app/build.gradle.kts`, `android/app/src/debug/AndroidManifest.xml` | Physical phones cannot reach the emulator loopback address; cleartext is enabled for debug builds. | Add validated environment/product configuration for emulator, LAN and HTTPS production endpoints; reject insecure production HTTP. | Unit-test URL validation and realtime conversion; physical-device LAN/HTTPS connection test. |
| High | WebSocket reconnect uses a fixed 3-second delay forever | `android/app/src/main/java/com/nemotex/app/data/realtime/ChatSocket.kt` | Repeated outages can create synchronized reconnect storms and battery/network waste. | Exponential, jittered backoff with a maximum; reset after a stable connection and stop completely on logout/token failure. | Unit-test backoff sequence and stop behavior. |
| High | Call capture starts independently of confirmed permissions | `CallScreen.kt`, `CallRepository.kt`, `WebRtcCallEngine.kt` | Permission launch and state are not linked to media engine preparation; UI/session state can start before grants are verified. | Gate outgoing and incoming media creation behind a verified, ordered permission result; show retry/permanent-denial guidance. | Permission granted/denied/permanent-denied tests and call cancellation tests. |
| High | Incoming call and outgoing call lifecycle lacks foreground-call support | `AndroidManifest.xml`, `CallRepository.kt`, `CallScreen.kt` | A backgrounded/locked app may lose call media or signaling and Android target-SDK restrictions may prevent reliable call continuation. | Add a foreground call service only if confirmed call continuation is supported, with the correct service type and notification, or document current screen/session limitation. | Instrumented lifecycle test and real-device background test. |
| High | Media selection reads the whole file into memory | `android/app/src/main/java/com/nemotex/app/feature/chats/MediaHelpers.kt`, `ApiClient.kt`, `ChatRepository.kt` | Large attachments can exhaust memory and all upload/download failures are all-or-nothing. | Stream multipart uploads/downloads, enforce size limits before read, compress images, expose progress/cancellation and clean cache. | Unit-test size limits and stream failure/cancellation. |
| High | Voice recording and playback cache cleanup is incomplete | `MediaHelpers.kt` | Recording output and playback temp files can accumulate or remain after process interruption. | Move temp-file lifecycle to bounded cache cleanup and retain no full-file byte arrays longer than needed. | Cache cleanup and interrupted-recording tests. |
| High | Downloads load complete media into memory | `ApiClient.kt`, `ChatRepository.kt`, `MediaHelpers.kt` | 25 MiB downloads and repeated files can trigger low-memory pressure. | Stream to private cache with a size guard and notify the user before opening. | Low-memory and interrupted-download tests. |
| High | Backend media uses ephemeral local filesystem storage | `backend/src/media/media-storage.service.ts` | Container restarts or replacement deployments can lose all permanent media. | Require persistent volume/object storage and document/configure a production storage provider or volume. | Restart and redeployment persistence test. |
| High | Abandoned unattached uploads need lifecycle cleanup | `media.service.ts`, `media.controller.ts` | Failed sends or interrupted uploads leave private files and database rows. | Add an expiry timestamp/cleanup job for unattached media and a cancellable Android upload flow. | Insert expired unattached media and verify cleanup job. |
| High | Private message content is readable by the server | `backend/src/messaging/*`, `backend/prisma/schema.prisma`, Android chat code | There is no cryptographic end-to-end encryption; this is a privacy gap, not a client-side secrecy feature. | Do not claim E2E encryption. Use a documented server-side design or implement protocol-level E2E encryption with key management and migration planning. | Threat-model review and cryptographic integration test. |
| Medium | Fixed backend token TTL and fallback secrets require deployment validation | `backend/src/auth/auth.config.ts`, `.env.example` | Production can accidentally start with a weak secret or invalid TTL values. | Fail startup for missing/weak production secrets and validate TTL/env values. | Production-like startup negative tests. |
| Medium | Backend rate limiting is enabled but not Redis/distributed or route-specific | `backend/src/app.module.ts` | Limits reset per process and do not protect all abuse patterns consistently across replicas. | Document single-instance behavior; add route-specific limits and shared state for multi-instance production. | Load test and replica integration test. |
| Medium | WebSocket missed-event recovery depends on REST polling in the app; no server cursor is pushed | `ChatSocket.kt`, `RealtimeService`, `ChatRepository.kt` | Socket reconnection can miss events if REST cursor sync does not cover every local conversation or event type. | Keep cursor sync on every connection and add resumable server event cursor/sequence support where practical. | Reconnect test with network drop and missed messages. |
| Medium | Conversation refresh replaces server-confirmed rows after deleting synced messages | `ChatRepository.kt` | Refresh ordering and local pending/failed rows require careful merge behavior to avoid losing state. | Preserve local queued/failed rows and merge server metadata atomically with client IDs. | Offline queue and refresh race tests. |
| Medium | Database migration workflow uses `db push` in Android/backend CI instead of committed migrations | `.github/workflows/backend.yml`, `backend/prisma/migrations` | CI may validate a schema that differs from migration replay or mask migration drift. | Deploy with `prisma migrate deploy`; CI should use a fresh database and migrations. | Run migrations from empty DB in CI. |
| Medium | Backend CI does not run on `workflow_dispatch` and test DB setup is root-incompatible in this host | `.github/workflows/backend.yml`, `backend/test/embedded-db.ts` | Manual runs are not available and local/container test execution fails as root. | Add workflow_dispatch and run embedded PostgreSQL under a non-root user or require the CI PostgreSQL service. | GitHub Actions run and non-root local test run. |
| Medium | Android CI lacks emulator/instrumentation and package install validation | `.github/workflows/android.yml` | Unit/build success does not verify app startup, navigation or real permissions. | Add emulator smoke test and APK artifact verification where infrastructure permits. | CI emulator and `adb install` smoke test. |
| Low | Location and nearby permissions are broader than strictly needed on older devices | `AndroidManifest.xml`, `NearbyScreen.kt` | Users may be prompted for location even when not needed for Nearby Chat; permission rationale is weak. | Request only version-required permissions and explain Bluetooth/location use. | Permission denial and Android 12+/older API tests. |

## External features currently not verified

- Two separate physical Android devices and real Bluetooth/Wi-Fi Nearby pairing.
- A real Internet/LAN/HTTPS backend connection.
- Incoming and outgoing voice/video calls on real networks.
- Push/email/SMS/AI provider delivery.
- Android foreground/background call behavior.
- APK installation on API 26+ hardware.
