# NEMOTEX Release Readiness

## Completed

- Stability audit recorded in `docs/STABILITY_AUDIT.md`.
- Android API configuration supports emulator, RFC1918 LAN and HTTPS
  production endpoints with a production-HTTP guard.
- WebSocket reconnect uses capped exponential backoff with randomized jitter.
- Call capture is guarded by repository permission state for outgoing and
  incoming calls.
- Nearby incoming connections require explicit user approval; rejected
  connections are not stored or opened.
- Backend production token TTL values are validated and invalid values fail
  startup.
- Media storage keys are path-traversal guarded.
- Backend CI validates migrations with `prisma migrate deploy` and is manually
  dispatchable.

## Known limitations

- Physical-device tests passed on a Samsung Galaxy A12 for registration,
  sign-in, session persistence after app restart and profile loading. Calls,
  Nearby Chat, attachments and offline flows are not yet tested on hardware.
- CI debug APKs use a new debug signing key on each run. Uninstall the previous
  debug app before installing a new CI APK.
- Nearby Chat has explicit approval but does not yet implement application-
  cryptographic pairing verification or a peer-identity challenge.
- Google Nearby Connections transport security is not equivalent to a verified
  application-level end-to-end encrypted chat protocol.
- Calls use a foreground service with the `microphone` and `camera` types
  (Android 14+ requires the matching runtime permissions). Android 14+ and
  Android 12+ can refuse a microphone/camera foreground start from a
  background context; the service then stops cleanly and the call screen
  retries while it is visible. A call accepted from a notification opens the
  call screen to ask for permissions and start the service, so it may not
  start until the screen is visible. Ringtone and vibration follow the
  `incoming_calls` notification channel and the system ringer mode; a user
  who changed channel settings keeps those settings. Calls are not yet
  verified on real hardware.
- The backend does not implement end-to-end encrypted message content. The
  server can read stored message bodies and must be disclosed to users as a
  privacy limitation.
- Media storage is local filesystem storage. Production requires a persistent
  volume or object-storage implementation.
- Production push, email, SMS and TURN/ICE providers require credentials and
  real-service testing.
- Android APK generation: passed locally and in GitHub Actions on the upgrade
  branch.

## Deployment requirements

- PostgreSQL with committed migrations applied.
- `JWT_ACCESS_SECRET`, database URL and valid token TTL configuration.
- HTTPS reverse proxy or platform edge for production API and WebSocket traffic.
- Durable private media storage.
- Optional FCM, transactional email, SMS and TURN/STUN providers.
- Android SDK 36 and JDK 17 for builds.

## Testing results

- Backend build: passed.
- Backend test suite: 17 suites and 67 tests passed with an embedded PostgreSQL
  instance running as a non-root user.
- Android unit tests: 124 tests passed locally and in GitHub Actions run
  https://github.com/nanatakyi2009-del/nemotex1.2/actions/runs/51935869914.
- Android debug APK build: passed and uploaded as `nemotex-debug-apk`
  (version 0.1.1, versionCode 2).
- Physical device: registration, sign-in, session persistence after reopening
  the app and profile loading passed on a Samsung Galaxy A12.
- Emulator, instrumentation, other device flows and live-provider tests: not
  run.

## Release blockers

1. Decide and implement production media storage.
2. Complete real-device Nearby pairing and call testing.
3. Decide whether to implement true E2E encryption or explicitly ship
   server-readable privacy semantics.
4. Configure and verify required external providers.
