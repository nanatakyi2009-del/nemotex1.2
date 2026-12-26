# M0 — Quality Baseline

Status: implementation ready for review. No app behavior change.

## 1. Repository identity

The playbook names the repository `nat-takyi/Nemotex`. That is a different,
older repository (last push 2026-12-18, 102 KB).

The active NEMOTEX repository is `nanatakyi2009-del/nemotex1.2`:

- It is the `origin` remote of this workspace.
- Its default branch is `main`.
- `main` contains the merged PR #2 reliability upgrade (`b55e2c2`).
- The GitHub account `nanatakyi2009-del` has admin access to it.

All milestone work uses `nanatakyi2009-del/nemotex1.2`, base branch `main`.
The playbook name is out of date.

## 2. CI workflows on `main`

| File | Workflow name | Trigger |
| --- | --- | --- |
| `.github/workflows/android.yml` | Android CI | push, pull request, manual |
| `.github/workflows/backend.yml` | Backend CI | push, pull request, manual |
| `.github/workflows/migrate-neon.yml` | Apply Neon migrations (manual only) | manual, `main` only |

`main` was not protected before M0.

## 3. Dependency compatibility

Current toolchain: AGP 8.13.2, Kotlin 2.3.20, Gradle 8.13, JDK 17, Compose
BOM 2025.09.01, compileSdk 36, minSdk 26.

| Tool | Result |
| --- | --- |
| Android Lint (AGP 8.13.2) | Compatible. Added to CI. |
| Detekt | Not compatible today. Stable 1.23.8 is not validated for Kotlin 2.3.20. Detekt 2.0 is still alpha and needs Gradle 8.14.3 or newer; this project uses Gradle 8.13. Deferred until a separate Gradle upgrade milestone. |
| Compose UI Test | Compatible. Uses the existing Compose BOM. |
| AndroidX Test runner 1.7.0, ext junit 1.3.0 | Compatible with compileSdk 36 and minSdk 26. |
| CodeQL (`java-kotlin`) | Compatible. Uses a manual Gradle build with a placeholder HTTPS API URL. |
| Dependabot | Compatible. Config only; no dependency upgrade. |
| Macrobenchmark 1.5.0 | Planned for M8 with a separate module and a non-debuggable build type. Not added in M0. |

## 4. M0 checklist

- [x] Add Android Lint gate to Android CI (`./gradlew lintDebug`).
- [x] Set explicit Lint options in `android/app/build.gradle.kts` (errors abort, reports on).
- [x] Fix the one Lint error found at baseline: declare `<uses-feature android:name="android.hardware.camera" android:required="false" />` so devices without a camera can install the app.
- [x] Upload Android unit test report and Lint report as CI artifacts.
- [x] Add Compose UI test setup: instrumentation runner, test dependencies, `src/androidTest`.
- [x] Add one Compose smoke test to prove the UI test runner.
- [x] Add an emulator UI-test job (Android API 30, x86_64) to Android CI and upload its report.
- [x] Add CodeQL workflow for Kotlin.
- [x] Add Dependabot configuration for Gradle, npm and GitHub Actions.
- [x] Keep backend, database, auth and app behavior unchanged.
- [x] Verify unit tests, Lint and both APKs locally.
- [x] CI run on the pull request (after push).
- [x] Emulator UI test on CI (after push).
- [x] Branch protection for `main` configured after the new checks passed on the pull request.

## 5. Local verification

Command:

```
./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest \
  -PnemotexApiBaseUrl=https://nemotex1-2.onrender.com/v1/
```

Result:

- Build successful.
- Unit tests: 124 tests, 0 failures, 0 errors, 0 skipped.
- Android Lint: 0 errors. Warnings remain and do not block the build:
  unused resources, dependency update notices, KTX hints, and small style
  hints. They are not changed in M0.
- Debug APK and androidTest APK built.

Not verified locally: the Compose smoke test on an emulator. This workspace has
no emulator. The new `ui-tests` job runs it on GitHub Actions.

## 5a. Pull request verification

PR #3: https://github.com/nanatakyi2009-del/nemotex1.2/pull/3
Head commit: `8393a850f2bca33176754c4a0d4154ad9103e244`

| Check | Run / job | Result |
| --- | --- | --- |
| Android CI `build` | run 51952405260, job 160627011406 | Success (unit tests, Lint, APKs) |
| Android CI `ui-tests` | run 51952405260, job 160628045669 | Success (Compose smoke test on Android API 30 emulator) |
| CodeQL `analyze-kotlin` | run 51952405256, job 160627011139 | Success (no new alerts in changed code) |

All PR checks for the M0 head commit passed.

## 5b. Camera compatibility

- `AndroidManifest.xml` keeps the `CAMERA` permission and declares
  `android.hardware.camera` as `required="false"`. Devices without a camera can
  install the app.
- Video calls request `CAMERA` only when `kind == "VIDEO"`. Audio calls do not.
- If the permission is denied, the UI shows `error_call_permissions` and does
  not start capture.
- `WebRtcCallEngine.addVideoTrack()` returns without a video track when no
  camera device is available. The audio track remains, so the call can continue
  as audio.
- This compatibility path is covered by code inspection. It was not run on a
  device without a camera; the emulator image has a camera.

## 5c. Dependabot security settings

Repository settings changed through the GitHub integration:

- Vulnerability alerts: enabled.
- Automated security fixes (Dependabot security updates): enabled.
- Detection is operational: 5 open Dependabot alerts were returned
  (4 high, 1 medium), including alerts for `ws` and transitive backend packages.
- Security updates create pull requests automatically when fixes are available.

## 6. Detekt decision

Detekt is approved in principle, but the version check fails:

- `detekt 1.23.8` is the latest stable release and is not validated for Kotlin 2.3.20.
- `detekt 2.0.0-alpha.*` needs Gradle 8.14.3 or newer, and this project uses Gradle 8.13.
- The current 2.0 alphas target newer Kotlin, Gradle and AGP versions.

Adding Detekt now would need a Gradle and plugin upgrade. That is not part of
M0. Android Lint and CodeQL give static analysis in the meantime. Recommended
next step: evaluate a Gradle 8.14+ upgrade as a small, separate milestone, then
add Detekt.

## 7. Follow-ups outside M0

- Dependabot alerts and security updates are enabled; review and merge the generated security update pull requests.
- Branch protection for `main` is configured: required pull request, required checks (`build`, `ui-tests`, `analyze-kotlin`, `build-and-test`), and no force pushes.
- Add Macrobenchmark and real-device Galaxy A12 baselines in M8.
- Start M1 (theme model, repository, validation, Room 6 to 7) only after M0 review.
