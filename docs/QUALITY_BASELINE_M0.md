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
- [ ] CI run on the pull request (after push).
- [ ] Emulator UI test on CI (after push).
- [ ] Branch protection for `main` after the new checks pass on the pull request.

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

- Enable Dependabot alerts and security updates in the repository security settings.
- Add branch protection for `main` after the new checks pass on a pull request.
- Add Macrobenchmark and real-device Galaxy A12 baselines in M8.
- Start M1 (theme model, repository, validation, Room 6 to 7) only after M0 review.
