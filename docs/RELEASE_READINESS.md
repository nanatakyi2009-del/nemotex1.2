# NEMOTEX Release Readiness

## Completed

- Stability audit recorded in `docs/STABILITY_AUDIT.md`.
- Android API configuration supports emulator, RFC1918 LAN and HTTPS HTTPS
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

- No physical Android device or emulator was available for this task.
- Nearby Chat has explicit approval but does not yet implement application-
  cryptographic pairing verification or a peer-identity challenge.
- Google Nearby Connections transport security is not equivalent to a verified
  application-level end-to-end encrypted chat protocol.
- Calls have permission and cleanup improvements, but foreground-call support
  is not implemented. Calls should be treated as foreground/session-limited
  until verified on real hardware.
- The backend does not implement end-to-end encrypted message content. The
  server can read stored message bodies and must be disclosed to users as a
  privacy limitation.
- Media storage is local filesystem storage. Production requires a persistent
  volume or object-storage implementation.
- Production push, email, SMS and TURN/ICE providers require credentials and
  real-service testing.
- Android APK generation could not complete in this environment because the
  Gradle plugin dependencies could not be resolved from the configured network.

## Deployment requirements

- PostgreSQL with committed migrations applied.
- `JWT_ACCESS_SECRET`, database URL and valid token TTL configuration.
- HTTPS reverse proxy or platform edge for production API and WebSocket traffic.
- Durable private media storage.
- Optional FCM, transactional email, SMS and TURN/STUN providers.
- Android SDK 36 and JDK 17 for builds.

## Testing results

- Backend build: passed.
- Backend test suite: 17 suites and 63 tests passed with an embedded PostgreSQL
  instance running as a non-root user.
- Android baseline/build: not passed; AGP plugin resolution was blocked by
  unavailable network dependencies.
- Real-device, emulator, instrumentation and live-provider tests: not run.

## Release blockers

1. Resolve Android dependency network access and produce/verify the APK.
2. Decide and implement production media storage.
3. Complete real-device Nearby pairing and call testing.
4. Decide whether to implement true E2E encryption or explicitly ship
   server-readable privacy semantics.
5. Configure and verify required external providers.
