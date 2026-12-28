# NEMOTEX Architecture

This repository contains the NEMOTEX code through Phase 11. It follows the
approved backend and frontend playbooks.

## Layout

```
backend/   NestJS 11 + TypeScript + Prisma 6 + PostgreSQL API
android/   Kotlin + Jetpack Compose Android app (minSdk 26, compileSdk 36)
web/       Web client (HTML/CSS/JS single-page app, installable PWA)
docs/      Architecture, roadmap, review notes, API contract
.github/   CI workflows for backend and Android
```

## Technology baseline

| Layer | Choice | Version |
|---|---|---|
| API framework | NestJS | 11.x |
| Language (API) | TypeScript | 5.9 |
| ORM | Prisma | 6.19 |
| Database | PostgreSQL | 16 (production) |
| Android UI | Jetpack Compose (BOM) | 2025.09.01 |
| Android language | Kotlin | 2.3.20 |
| Build | Gradle 8.13, AGP 8.13.2, JDK 17 | |
| Local Android data | Room | 2.8.5 |
| Navigation | Navigation Compose | 2.9.0 |

Note: Compose BOM 2026.12.00 requires Android Gradle Plugin 9.1.0 or newer.
The project stays on the pinned AGP 8.13.2 toolchain, so it uses BOM 2025.09.01.

## Backend structure

```
backend/src/
  main.ts                 Bootstrap, global prefix /v1, validation pipe,
                          static web client at /
  web-client.ts           Serves the repository's web/ folder (Phase 11)
  app.module.ts           Config, throttling, modules
  prisma/                 PrismaService (database access)
  health/                 GET /v1/health
  auth/                   Register, login, refresh, logout, JWT guard
  users/                  Profile, public profile, avatar and pet studio,
                          devices, account deletion
  messaging/              Direct and group conversations, messages, edit and
                          delete, read receipts, WebSocket delivery at /v1/ws,
                          expired-message cleanup job
  media/                  Private media upload, download and storage
  email/                  Verification and password reset email delivery
  sms/                    SMS delivery (Sent API) for verification fallback
  push/                   FCM tokens and push delivery to offline devices
  calls/                  Voice/video call signaling and ICE server config
  contacts/               Personal contact list
  assistant/              AI assistant, smart replies, translation (BytePlus)
  safety/                 Stealth settings, reports, appeals, moderation,
                          emergency contacts and SOS alerts
backend/prisma/schema.prisma   Users, profiles, devices, sessions,
                               conversations, participants, messages
backend/test/                  End-to-end tests with a real PostgreSQL server
```

### Security model (implemented)

- Passwords are hashed with Argon2id. Plaintext passwords are never stored.
- Access tokens are short-lived JWTs (default 15 minutes) tied to a session ID
  and a device ID. Every protected request checks that the session is active.
- Refresh tokens are random 48-byte values. Only their SHA-256 hash is stored.
- Refresh rotation: each refresh issues a new token and keeps the previous
  hash. Presenting an old token again revokes every session of that user.
- Logout revokes one session. Revoking a device revokes its sessions.
- Account deletion requires the password and removes all user data (cascade).
- Rate limits: 100 requests/min per client by default, 10/min for register and
  login, 30/min for refresh.
- Input validation: `class-validator` DTOs with `whitelist` and
  `forbidNonWhitelisted`, so unknown fields are rejected.
- Public profile responses never include email or password hash.

### Messaging (implemented, Phase 3)

- A direct conversation has two participants and is unique per user pair.
- Every message has a server sequence number `seq` for ordering, pagination
  and read receipts, and a sender `clientMessageId` unique per conversation
  so retries never create duplicates.
- Read pointers live on the participant row and only move forward.
- Non-participants receive 404 for conversations and messages.
- WebSocket clients connect to `/v1/ws` with the access token in the
  `Authorization` header. The server re-checks that the session is active and
  pushes `message.new` and `message.read` to connected participants only.
- On every socket open or reconnect, the Android client re-sends unconfirmed
  messages with their original `clientMessageId`, then pulls missed messages
  with `afterSeq` from the newest local sequence number per conversation and
  refreshes the chat list.
- The sender can edit or delete a message. Edit sets `editedAt`; delete clears
  the body, sets `deletedAt` and removes any attachment file. Both send
  `message.updated`. Deleted messages refuse edits.
- New messages send `message.new` over WebSocket to connected participants.
  Offline participants get an FCM push when `FCM_SERVICE_ACCOUNT_JSON` is set.
- Email verification and password reset use one-time codes. Only the SHA-256
  hash is stored. Resend sends email when `RESEND_API_KEY` and `EMAIL_FROM` are
  set; otherwise email goes to the server log. A password reset revokes every
  session of that user.

### Groups, media and disappearing messages (implemented, Phase 4 backend)

- Groups are `GROUP` conversations with a title, description and members that
  hold a role: OWNER, ADMIN or MEMBER. The backend checks permissions on every
  action; frontend controls are never trusted. Non-members get 404.
- Media files are uploaded raw to `POST /v1/media`. The content type comes from
  sniffing the file bytes against an allowlist; client names and MIME types are
  ignored. Files live in private storage (`MediaStorageService`, local disk under
  `MEDIA_DIR`) with server-generated keys, and are served only through the
  authorized `GET /v1/media/:id` route.
- Attachments are linked to a message in the same transaction that creates the
  message, so one upload cannot be sent twice. Voice notes are audio attachments
  with an optional duration.
- A conversation may set `disappearingSeconds`. New messages then get an
  `expiresAt`; expired messages and their files are deleted when the
  conversation is read. A background job (`ExpiryPurgeService`) also deletes
  expired messages in every conversation on a timer set by
  `MESSAGE_PURGE_INTERVAL_MS` (default 60 seconds). The Android client
  supports groups, media, voice notes and disappearing-message settings
  through `ChatRepository` and the chat and chat-details screens.
- The Android app registers its FCM token for the signed-in user and sends
  `DELETE /v1/push/tokens` before sign-out while the session is still valid.

### Contacts, search and notifications (implemented, Phase 5a)

- Contacts are a personal list: one `Contact` row per owner and contact. The
  contact does not see the entry and is not notified. Search returns only id,
  username, display name and avatar, never email.
- `NotificationSetting` stores `pushEnabled` and `previewEnabled` per user.
  Push delivery reads it: push off means no push, preview off means the push
  body has no message text.

### SMS fallback for verification codes (implemented, Phase 5b)

- `User.phone` is an optional unique E.164 number. It is set at registration
  or with `PATCH /v1/users/me` and is shown only in the caller's own user view,
  never in public profiles or search results.
- `SmsService` uses one transport behind `SMS_TRANSPORT`. Sent
  (`POST https://api.sent.dm/v3/messages`) is used when `SENT_API_KEY` is set;
  otherwise SMS goes to the server log. Tests replace the transport with a
  recording fake.
- On registration, if email delivery fails and the account has a phone number,
  the same verification code is sent by SMS.
- `POST /v1/auth/email/verify/request` accepts an optional `channel` of `EMAIL`
  (default) or `SMS`. SMS without a phone number returns 400. Codes stay
  hashed with SHA-256, single use, and valid for 24 hours.

### Voice and video calls (implemented, Phase 5c)

- Media uses WebRTC peer to peer. The backend only exchanges signaling: SDP
  offer and answer, ICE candidates, decline and end. STUN comes from
  `CALL_ICE_SERVERS` (STUN-only, legacy) or `CALL_STUN_URLS`. TURN comes from
  `TURN_URLS` plus the server-only `TURN_SHARED_SECRET`. Static TURN
  credentials in `CALL_ICE_SERVERS` are rejected. With no STUN and no TURN
  setting calls are off and the API returns 503 for new calls.
- `GET /v1/calls/config` builds the ICE list for the authenticated user. When
  TURN is configured, it creates a time-limited TURN REST credential bound to
  that user (`<expiryUnixSeconds>:<userId>` and `base64(HMAC-SHA1(secret,
  username))`), returns `turnCredentialExpiresAt`, and never returns the
  shared secret. See [CALLS_TURN.md](CALLS_TURN.md). No TURN server is
  deployed yet.
- `CallsService` keeps call state in memory. Only direct-chat participants
  can read or change a call, and a user can be in one call at a time. Events
  go over the existing `/v1/ws` socket: `call.incoming`, `call.answered`,
  `call.ice`, `call.declined`, `call.ended`.
- Android uses `io.getstream:stream-webrtc-android` in `WebRtcCallEngine`.
  `CallRepository` owns the call state and the ICE queue; the call screen
  handles permissions, mute, end, and video views.

### AI assistant (implemented, Phase 7)

- `backend/src/assistant` uses one provider interface (`AiProvider`) with a
  BytePlus ModelArk implementation (OpenAI-compatible chat completions).
  `ARK_API_KEY` and `ARK_MODEL` turn it on; without both, the routes answer
  503 and `GET /v1/assistant/config` says `enabled: false`.
- `AssistantService` builds the prompts for chat, smart replies and
  translation. It reads a chat only when the request names a
  `conversationId` and the caller is a participant of that chat (otherwise
  404). Translation sends only the given text and stores nothing.
- Android `AssistantRepository` wraps the four routes. The assistant screen in
  Settings holds a local chat; the chat screen shows smart-reply suggestions
  and a Translate action on the long-press menu for server chats.
- Offline AI on Android uses the ML Kit GenAI Prompt API (`genai-prompt`)
  with the on-device Gemini Nano model. `OnDeviceAssistant` checks model
  status, downloads the model when asked, and sends a plain-text prompt with
  the last 20 messages. The assistant screen picks the on-device model when
  the server assistant is off or unreachable, and shows a Server / On device
  switch when both work. Text in on-device mode stays on the phone.

### Avatar and pet studio (implemented, Phase 8)

- `Profile.avatarConfig` and `Profile.pet` are optional JSON columns with fixed
  allowlists (`backend/src/users/customization.ts` and `users/dto.ts`). Null
  clears a choice. Both are returned in the own profile, public profile and
  the chat peer object; they contain no secret data.
- Android draws the pixel art on a 12 x 12 grid (`ui/brand/PixelArt.kt`).
  The studio screen (`feature/studio`) edits a copy and saves it through
  `AuthRepository.updateCustomization`. The chosen avatar is cached with the
  peer in Room schema version 5 and shown in the chat list and Settings.

### Safety: Stealth Mode, reports, appeals, SOS (implemented, Phase 9)

- `backend/src/safety` holds reports, appeals, moderation and SOS. The
  migration `20261225000000_phase9_stealth_safety` adds the tables.
- Stealth Mode is `NotificationSetting.stealthEnabled`. A stealth push has
  the fixed title `NEMOTEX` and body `New message`; sender and text are left
  out of the payload.
- A report names a message (the caller must be a participant of its chat
  and not the sender) or a user (not the caller), a reason and optional
  details. Reports are kept after the message is deleted.
- Appeals belong to a resolved report and to its reporter or reported user.
  Moderation routes check that the caller's email is in `MODERATION_EMAILS`;
  with the list unset every moderation call gives 403.
- Emergency contacts are up to 5 unique E.164 numbers per user. An SOS
  trigger sends one SMS per contact through the SMS transport (optional text
  and map link when coordinates are given), stores the event and returns the
  count of notified contacts. A failed SMS does not stop the rest.
- Android screens: `feature/safety` (reports and appeals), `feature/sos`
  (contacts, message, send), a stealth switch in Notifications and a Report
  action on other users' messages in `ChatScreen`.

### Web client (implemented, Phase 11)

- `web/` holds `index.html`, `styles.css`, `app.js`, `manifest.webmanifest`,
  `sw.js` and `icon.svg`. No build step or framework.
- `configureWebClient` in `backend/src/web-client.ts` serves `web/` at `/`
  with `useStaticAssets`; it returns false when the folder is missing. The
  `/v1` prefix keeps the API separate. The service worker caches only the
  static shell, never `/v1/` responses.
- The client signs in or registers, stores the token pair in
  `sessionStorage`, rotates the access token once on 401, lists chats, opens
  a chat, sends messages with a `clientMessageId`, marks messages read and
  signs out. The open chat and the chat list refresh by polling every 5
  seconds because browsers cannot set the `Authorization` header on a
  WebSocket.
- The manifest and service worker make the client installable as a
  standalone desktop app (PWA). No native desktop installer is built.

### API

See [docs/api/openapi.yaml](api/openapi.yaml) for the full contract.

## Android structure

```
android/app/src/main/java/com/nemotex/app/
  MainActivity.kt
  navigation/       Routes and NavHost (welcome, account, chats, settings)
  ui/theme/         Navy/coral/turquoise color scheme and typography
  ui/components/    Buttons, fields, cards, top bar, screen scaffold, states
  ui/brand/         Pixel-art speech bubble, wordmark, avatar and pet
  feature/          Welcome, auth, chats list, chat, settings screens
  data/local/       Room entities, DAOs, database, message state machine
  data/chat/        ChatRepository (cache, send/retry, read, socket events)
  data/realtime/    OkHttp WebSocket client and event parser
  data/nearby/      Nearby Connections transport and local nearby chat store
  data/assistant/   AI assistant client (chat, smart replies, translation)
  feature/calls/    Call screen and view model (WebRTC signaling UI)
  feature/nearby/   Nearby chat discovery screen
  feature/assistant/ AI assistant chat screen (server and on-device modes)
  data/studio/      Avatar and pet option ids, defaults and avatar cache codec
  feature/studio/   Avatar and pet studio screen
  data/safety/      Reports, appeals, emergency contacts and SOS client
  feature/safety/   Reports and appeals screen
  feature/sos/      Emergency SOS screen (contacts, message, send)
```

### Local data boundaries (implemented)

- `ConversationEntity` and `MessageEntity` are the Room tables for cached
  conversations and messages.
- Every message has a stable `clientMessageId` with a unique index. Retries
  reuse it, so a resend cannot create a duplicate message.
- `MessageStatus` defines the message lifecycle. `MessageStateMachine` is the
  only allowed way to change status. Confirmed states never move backwards.
- `MessageDao.queuedForSync()` returns messages that are not yet confirmed by
  the server (pending, sending, failed).
- `MessageDao.maxSeqByConversation()` gives the `afterSeq` value for delta
  sync on reconnect.

## Not yet built or verified

- Real-device checks for calls, Nearby Chat, the AI assistant (server and
  on-device modes), the avatar and pet studio, reports, appeals and SOS.
- Live provider checks (Resend, Sent, FCM, TURN, BytePlus); tests use fakes.
- OpenAPI-driven client generation.
- Group calls and call history.
- Automatic retry of failed nearby messages.
- Avatar choices in member lists, search results, contacts and group chats.
- Moderation is API-only (no moderator web page or Android screen), and no
  account ban or suspension flow exists.
- Web client: attachments, calls, assistant, studio, reports, SOS and
  moderation are not included; real-time updates use polling, not WebSocket.
- Native desktop installers are not built; desktop use is the PWA install.
- No store signing, release build or release checklist run (see
  `docs/PHASE10_REVIEW.md`).
