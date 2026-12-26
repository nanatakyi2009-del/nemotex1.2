# NEMOTEX Stability Upgrade Report

## A. What was fixed

- Work was performed on the `stability/reliability-upgrade` branch.
- Added an initial full stability/security audit.
- Replaced fixed WebSocket reconnect delay with exponential backoff capped at
  30 seconds plus randomized jitter.
- Added Android API base-url validation and explicit emulator/LAN/production
  environment configuration.
- Added repository-level call permission denial guards and incoming-call retry
  messaging.
- Changed Nearby incoming connections to require explicit approval and added
  approval/rejection state and tests.
- Added bounded media-file reads and media size-error handling.
- Added backend startup validation for access/refresh TTL values.
- Guarded local media storage keys against path traversal.
- Changed backend CI to deploy committed Prisma migrations and added manual
  workflow dispatch.
- Added typed messaging fallback routes and delivery states.
- Added a policy-safe `FallbackCoordinator` with internet-first, trusted-Nearby
  and approval-gated SMS decisions.
- Added persisted fallback attempts and per-conversation fallback policies with
  Room migration 5 to 6.
- Fixed Android registration by always sending `device.platform = "ANDROID"`
  and added specific auth error messages.
- Added safe network and HTTP error logs under `NEMOTEX-NET`, including DNS,
  SSL, timeout and connection-refused failure kinds. No secrets are logged.
- Raised OkHttp timeouts so a sleeping Render free service can wake before the
  client times out.
- Backend registration now returns specific duplicate email, username and
  phone messages.

## B. What was improved

- Messaging reconnect behavior and logout cleanup remain covered by existing
  socket lifecycle code; the reconnect delay and storm behavior are improved.
- Authentication and local session encryption were reviewed and retained.
- Database schema, migrations, authorization boundaries and media authorization
  were reviewed.
- CI now has a manual backend entry point and migration replay.
- Documentation now separates emulator, LAN and production configuration.

## C. Test results

| Test | Passed | Actually ran | Limitation |
|---|---:|---:|---|
| Backend TypeScript build | Yes | Yes | `npm run build` passed |
| Backend Jest suite | Yes | Yes | 17 suites, 67 tests; run under non-root with PostgreSQL |
| Android unit tests | Yes | Yes | 124 tests; local run and GitHub Actions run 51935869914 |
| Android debug APK | Yes | Yes | `app-debug.apk` built and uploaded (version 0.1.1, code 2) |
| Physical device: registration, sign-in, session persistence, profile loading | Yes | Yes | Samsung Galaxy A12 against the deployed HTTPS backend |
| Android instrumentation | No | No | No emulator available |
| Nearby two-device pairing | No | No | Physical devices not tested |
| Voice/video real-device calls | No | No | Physical devices and TURN provider unavailable |
| Other physical-device flows | No | No | Not yet tested on hardware |

## D. Remaining issues

- Application-level Nearby identity verification and encryption must be
  completed before Nearby Chat is presented as cryptographically protected.
- The fallback coordinator is not yet integrated into `ChatRepository`.
- Ordinary-chat SMS sending and charge-consent UI are not implemented.
- True end-to-end message encryption is not implemented.
- Production media storage is not durable across ephemeral deployments.
- Incoming and outgoing calls need real foreground/background lifecycle testing.
- Provider integrations require real credentials and external testing.

## E. APK information

- Filename: `app-debug.apk`
- Build date: 2026-12-26
- Build variant: `debug`
- Version: `0.1.1` / `2`
- File size: 60,998,892 bytes (61.00 MB)
- GitHub Actions run: https://github.com/nanatakyi2009-del/nemotex1.2/actions/runs/51935869914
- GitHub Actions artifact: https://github.com/nanatakyi2009-del/nemotex1.2/actions/runs/51935869914/artifacts

## F. Physical-device testing checklist

- [x] Install the APK on Android 26–36 devices (Samsung Galaxy A12).
- [x] Confirm HTTPS production or LAN HTTP API configuration.
- [x] Registration, sign-in, profile loading and session persistence after app restart.
- [ ] Sign in and refresh a session after access-token expiry.
- [ ] Send/receive text and media messages across network loss.
- [ ] Verify delivery, retry, duplicate prevention and missed-message sync.
- [ ] Grant and deny microphone/camera permissions for outgoing calls.
- [ ] Grant and deny permissions for incoming calls.
- [ ] Test call interruption, lock-screen, background and termination cleanup.
- [ ] Pair two devices and approve/reject pairing requests.
- [ ] Test Nearby Chat with airplane mode and no Wi-Fi/cellular.
- [ ] Verify unauthorized nearby devices cannot join.
- [ ] Test Bluetooth off and denied Bluetooth/location permissions.
- [ ] Test image/file/audio attachment limits and interruption.
- [ ] Verify database persistence after app restart and server restart.
