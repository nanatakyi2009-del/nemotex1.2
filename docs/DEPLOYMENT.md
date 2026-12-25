# Deploy NEMOTEX for phone testing

This guide shows how to build a debug APK in GitHub Actions and connect it to
the NestJS backend on Render with a free Neon PostgreSQL database. It is
written for someone who uses an Android phone.

You do not need a computer for the APK build. You do need a Neon account and
a Render account. Both have free plans. Limits were checked in December 2026;
check the provider pages again before you rely on them.

## 1. Set the API URL for Android builds

The Android app uses an emulator address by default:
`http://10.0.2.2:3000/v1/`. A real phone cannot use that address.

1. Open your repository on GitHub.
2. Go to **Settings → Secrets and variables → Actions**.
3. Open the **Variables** tab and tap **New repository variable**.
4. Set:
   - Name: `NEMOTEX_API_BASE_URL`
   - Value: `https://<your-render-service>.onrender.com/v1`

Use the real Render service address. Start with `https://`. You can add a
trailing `/` or leave it out; Gradle adds it. Do not add spaces. This is a
public URL, so keep it as a variable, not a secret.

The Android workflow passes this value to Gradle as
`-PnemotexApiBaseUrl=...`. When the variable is empty, the build keeps the
emulator default. Pull request builds and normal CI still work without the
variable.

## 2. Build and download the APK

1. Open the repository **Actions** tab.
2. Tap **Android CI**.
3. Tap **Run workflow**, choose the branch to build, then tap **Run workflow**.
   Pushes that change `android/**` also start this workflow.
4. Wait for the run to finish. The unit tests and the debug APK build must be
   green.
5. Open the finished run, scroll to **Artifacts**, and download
   `nemotex-debug-apk`. It is a zip file. Unzip it to get `app-debug.apk`.

On a phone, the GitHub app may not offer artifact downloads. Open the run in
Chrome and use **Desktop site**, or download it on a computer and copy it to
the phone. The APK is a debug build, so Android warns about an unknown app.
Allow the install when Android asks.

The workflow also prints the API URL it used in the "Build debug APK" step.
Check that line if the app cannot reach the server.

## 3. Configure the backend on Render

### The existing service belongs to an older repository

The existing Render service points to `nanatakyi2009-del/NEMOTEX`. This
repository is `nanatakyi2009-del/nemotex1.2`. The existing service is not
automatically suitable for this project. Code changes on this branch do not
deploy to it, and its database and URL are not for this app. Do not change the
existing service.

### Create a separate free service for nemotex1.2

1. Open the Render dashboard and choose **New → Web Service**.
2. Connect the repository `nanatakyi2009-del/nemotex1.2`.
3. Pick a branch. Use `buff/deployment-readiness-phone-apk` for testing now,
   or `main` after the work is approved and merged.
4. Give the service a different name, for example `nemotex-112-api`.
5. Set the options below and choose the **Free** instance type.
6. Create the service. The old service stays as it is.

The free plan is shared by all services in the workspace. A second free
service also sleeps after 15 minutes without traffic. It can use the shared
750 instance hours and 5 GB outbound traffic per month. If the workspace
reaches the outbound limit, Render can suspend all free services in it until
the next month or until a payment method is added.

Settings for the new service:

| Setting | Value |
|---|---|
| Repository | `nanatakyi2009-del/nemotex1.2` |
| Branch | `buff/deployment-readiness-phone-apk` for testing, or `main` after merge |
| Root Directory | `backend` |
| Runtime | Node |
| Build Command | `npm install --include=dev && npm run build` |
| Start Command | `npm start` |
| Health Check Path | `/v1/health` |
| Instance Type | Free |

The build command installs TypeScript and the Prisma CLI even when
`NODE_ENV=production` is set. Without `--include=dev`, the TypeScript build can
fail on a production setting.

Environment variables in **Render → the new service → Environment**:

| Name | Value |
|---|---|
| `DATABASE_URL` | Neon **pooled** connection string, with `sslmode=require` |
| `JWT_ACCESS_SECRET` | A long random value, at least 32 characters |
| `NODE_VERSION` | `24` |

Do not set `PORT`. Render sets it and the backend reads it. Never put these
values in a file in this repository.

Render gives each Free service 512 MB of RAM and 0.1 CPU. The service sleeps
after 15 minutes without traffic and takes about one minute to wake up. Free
services share 750 instance hours and 5 GB outbound traffic per month. Check
`https://<your-render-service>.onrender.com/v1/health` after the deploy. It
must return:

```json
{"status":"ok","service":"nemotex-api"}
```

The health route checks that the API is running. It does not check the
database.

## 4. Create Neon PostgreSQL and apply migrations safely

1. Create a free project at Neon. Pick a region close to your Render region
   (for example Render Oregon with Neon `us-west-2`, or Render Ohio with
   `us-east-2`). The region cannot be changed later.
2. Open the project **Connect** window and copy two connection strings:
   - the **pooled** string (its host name contains `-pooler`). Use it for
     `DATABASE_URL` on Render.
   - the **direct** string (no `-pooler`). Use it only for migrations.
3. Never paste either string in chat, in a commit, in a file, or in a
   screenshot. Neon Free gives 1 GB storage, 100 compute hours per project and
   5 GB egress per month. It suspends after 5 minutes without queries and
   resumes in a short time when a request arrives.
4. Apply the committed migrations with the direct connection. Pick one way:

   **From a phone with GitHub Actions (after activation):**

   GitHub only shows the **Run workflow** button when the workflow file
   exists on the default branch (`main`). The file
   `.github/workflows/migrate-neon.yml` is on the feature branch now, so the
   button is not available yet. Activation needs a change to `main`, so it
   needs owner approval first. Do not merge the feature branch to do this.

   After approval, the safe activation steps are:

   1. Add only `.github/workflows/migrate-neon.yml` to `main`, for example
      with a small pull request that touches only that file.
   2. Open **Settings → Secrets and variables → Actions**.
   3. Add a repository secret named `NEON_DIRECT_URL` with the direct string.
   4. Add a repository variable named `NEMOTEX_NEON_HOST` with only the host
      name from that direct string, for example
      `ep-small-name-123456.us-east-2.aws.neon.tech`. This is not a secret.
   5. Open **Actions → Apply Neon migrations (manual only) → Run workflow**.
   6. Choose the `main` branch, type `MIGRATE`, and tap **Run workflow**.

   The workflow has these guards:

   - It only runs when the branch is `main` and the confirm word is exactly
     `MIGRATE`.
   - It fails if the secret is missing, is not a PostgreSQL URL, points to a
     `-pooler` host, is not a `.neon.tech` host, or its host does not match
     `NEMOTEX_NEON_HOST`.
   - It never prints the connection string.
   - One migration run can wait for another; parallel runs do not start.

   You can add an approval rule to the workflow later with a GitHub
   environment, but the checks above already work without it.

   **From a computer (works now, no activation needed):**

   ```bash
   cd backend
   npm install
   DIRECT_URL="<neon-direct-url>" npm run prisma:migrate
   ```

   The `prisma:migrate` script uses `DIRECT_URL` when it is set. It uses the
   direct connection for migrations and never the pooler. Do not run
   `prisma db push` against Neon. Do not put the connection string in
   `backend/.env` if that file could be committed.

   Before running the script, you can test the target check without a
   database connection:

   ```bash
   cd backend
   DIRECT_URL="<neon-direct-url>" NEMOTEX_NEON_HOST="<neon-direct-host>" \
     node scripts/check-neon-target.mjs
   ```

The new Render service only needs the pooled `DATABASE_URL`. It does not need
`DIRECT_URL` at runtime.

## 5. Media storage on the free service

Uploaded photos, videos, voice notes and files are saved on the Render
service's local disk under `MEDIA_DIR`. Render Free has a temporary disk.
Files are lost when the service restarts, redeploys, or wakes from sleep.
Database rows for old attachments can stay, but download then fails. Do not
treat media on Render Free as permanent storage.

For an initial free test, use text messages. Treat media uploads as temporary.

A practical free option for later is Cloudflare R2. Its free tier was checked
in December 2026: 10 GB-month of Standard storage, 1 million write (Class A)
operations, 10 million read (Class B) operations, and free internet egress.
Extra use is billed, so set a budget alert. R2 needs a Cloudflare account, a
bucket and an API token (new credentials). It also needs a code change in
`backend/src/media/media-storage.service.ts` to store files through S3, plus
new Render environment variables. That change is not done in this branch.
Keep the token in Render settings, never in Git.

## 6. Features that stay off until you add credentials

The API and Android app work without these. The related features answer with
an error or stay hidden until the settings exist.

| Feature | Needed on Render | Notes |
|---|---|---|
| Email verification and password reset emails | `RESEND_API_KEY`, `EMAIL_FROM` | Without them, codes are written to the Render logs. Login does not need a verified email. |
| SMS verification and SOS SMS | `SENT_API_KEY` | Without it, SMS text goes to the logs. SOS does not call emergency services. |
| Push notifications | `FCM_SERVICE_ACCOUNT_JSON` and an APK built with the `nemotexFcm*` Gradle properties | The CI workflow does not pass FCM properties yet. Push is off by default. |
| Voice and video calls | `CALL_ICE_SERVERS` (STUN/TURN JSON) | Without it, calls are off and the API returns 503. |
| Server AI assistant, smart replies, translation | `ARK_API_KEY`, `ARK_MODEL` | On-device AI can still work on phones that support Gemini Nano. |
| Moderation routes | `MODERATION_EMAILS` | Without it, every moderation call returns 403. |

Other free-tier behaviour:

- Rate limits are in memory. They reset when the service restarts.
- WebSocket connections and call state are in memory. A restart drops open
  sockets; the app reconnects. Active calls end.
- Run one instance only. Do not scale the Free service to more instances.
- The first request after a sleep can fail. The Android connect timeout is
  15 seconds and the read timeout is 20 seconds. Wake the service first, then
  try again.

## 7. Test on the Samsung Galaxy A12

1. Open `https://<your-render-service>.onrender.com/v1/health` in Chrome on
   the phone. Wait until it shows the JSON health reply. This wakes Render.
2. Install `app-debug.apk`.
3. Open NEMOTEX and create an account. If you see
   "Cannot reach the server. Check your connection.", check the API URL in
   the workflow log and wake the service again.
4. Create a second account on the NEMOTEX web client
   (`https://<your-render-service>.onrender.com/`) or on another phone.
5. Send a text message from the phone to the second account, and reply.
6. Close the app and open it again. The session must restore. Sign out and
   sign in again.
7. Leave the service idle for 15 minutes. The next request can fail once while
   Render wakes. Wait about one minute and try again.

The Galaxy A12 runs Android 12 or newer, which meets the app minimum
(Android 8 / API 26). The debug build allows plain HTTP only for local
development; the phone build should use `https://`, so traffic is encrypted.

## 8. Common problems

| Problem | Check |
|---|---|
| App says it cannot reach the server | Is `NEMOTEX_API_BASE_URL` set to `https://.../v1`? Is the Render service awake? Does `/v1/health` open in the phone browser? |
| App still uses `10.0.2.2` | The variable was empty or the workflow ran on an old branch without the workflow change. Re-run **Android CI** on the new branch. |
| Render build fails | Check that the service uses repository `nanatakyi2009-del/nemotex1.2`, not the older `NEMOTEX` repository. Root Directory must be `backend`. Use `npm install --include=dev && npm run build`. |
| Login fails with 500 after deploy | Check `JWT_ACCESS_SECRET` is set and `DATABASE_URL` is the Neon pooled URL with `sslmode=require`. Check Render logs. |
| Database error about connections | Use the pooled Neon URL on Render, not the direct URL. |
| No Run workflow button for Neon migrations | The workflow file must be on `main`. Ask the owner to approve activation, then follow the steps in section 4. |
| Migrations fail | Use the direct Neon URL (`NEON_DIRECT_URL` or `DIRECT_URL`) and check that `DATABASE_URL` in the migration step is not the pooler. For the GitHub workflow, also check that `NEMOTEX_NEON_HOST` matches the direct host. |
| Old media does not download | The Render Free disk is temporary. Uploaded media is lost after a restart or sleep. |

## 9. What this branch does not do

- It does not deploy to Render or change the existing `NEMOTEX` service.
- It does not add the migration workflow to `main`. That needs owner approval.
- It does not apply migrations to the Neon production database.
- It does not merge into `main`.
- It does not add object storage or live provider credentials.
