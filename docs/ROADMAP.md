# NEMOTEX Roadmap Status

This table shows what exists in this repository today. Playbook phases come
from the approved backend and frontend playbooks.

| Phase | Scope | Status |
|---|---|---|
| 0 | Project and CI foundation | Done: monorepo layout, backend CI, Android CI |
| 1 | Android shell, navigation, design system, Room data boundaries, tests | Partial: design system, brand, routes, Room entities/DAOs, state machine tests, debug APK build. Most feature screens are not built. |
| 2 | Backend : database, authentication, profiles, API contracts | Partial: backend done (register/login/refresh/logout, sessions, devices, profiles, account deletion, email verification, password reset, rate limits, OpenAPI, committed migrations). Android client has sign-in/registration, profile editing, device management, email verification and password reset. OpenAPI-driven client generation is not done. |
| 3 | One-to-one messaging, real-time delivery, history, sync | Partial: backend direct conversations, messages, edit/delete, read receipts, WebSocket delivery, push notifications to offline devices, committed migrations. Android chat list, chat screen, edit/delete, realtime socket, local cache, automatic resend after reconnect, `afterSeq` delta sync with paging, push token registration. Not verified on a device. |
| 4 | Groups, media, voice messages, disappearing messages | Partial: backend done (group creation, members and roles, permissions, private media upload/download with type sniffing and size limits, voice-note metadata, disappearing messages, 4 new tests). Android client done (group create/info/manage, attachments, voice notes, disappearing controls, Room 2 to 3 migration, new unit tests). Not verified on a device. |
| 5 | Voice/video calls, notifications, contacts, SMS fallback | Partial: contacts, user search, notification settings, SMS verification fallback and voice/video call signaling are done on the backend and Android. Calls are not tested on devices yet. |
| 6 | Nearby Chat (local, no internet) | Partial: text chats between nearby Android phones over Google Nearby Connections, stored in Room. Not verified on devices. |
| 7 | AI assistant, permissions, smart replies, translation, offline AI | Done in code: assistant chat, smart replies and translation through BytePlus ModelArk, plus on-device chat through Gemini Nano (ML Kit) on phones that support it. Not tried on a device or with a live provider key. |
| 8 | Avatar and pet studio, customization | Done in code: pixel-art avatar and pet studio on the backend and Android. Not viewed on a device. |
| 9 | Stealth Mode, reporting, appeals, Emergency SOS | Done in code: Stealth Mode push masking, message/user reports, moderation routes, appeals, emergency contacts and SOS SMS alerts on the backend and Android, with tests. Not tried on a device or with a live SMS key. |
| 10 | Integration, performance, accessibility, security review, release | Done as a review pass: cross-feature integration test, security fixes and review note, accessibility fixes, release checklist in `docs/PHASE10_REVIEW.md`. No device test, no load test, no store release. |
| 11 | Web and desktop clients | Partial: web client (single-page app, installable as a PWA on desktop) is served by the backend at `/`, with Node tests for its helpers. Not tried in a browser against a live API. A native desktop installer is not built. |

## Phase 2 backend details

Implemented and tested:

- Registration with email, username, password, display name and optional device.
- Login by email or username.
- Short-lived JWT access tokens bound to device and session.
- Refresh token rotation with reuse detection (revokes all sessions).
- Logout of the current session.
- List devices and revoke a device (ends its sessions).
- Read and update own profile; read another user's public profile only.
- Delete own account with password confirmation.
- Rate limiting on register, login and refresh.
- Health endpoint.

Database migrations:

- The first migration is committed at `prisma/migrations/20261222000000_init`.
- `npm run prisma:migrate` applies migrations (`prisma migrate deploy`).
- Tests apply the committed migrations, not `db push`.

## Phase 2 Android client details

Implemented:

- HTTP client over OkHttp with the `/v1` API contract.
- Sign-in and registration screens with local validation that matches the
  backend rules, loading state and error messages.
- Session tokens stored encrypted with an Android Keystore AES-256-GCM key.
- Saved session restored at app start through `GET /v1/users/me`.
- Access token refresh on 401, with a mutex so concurrent calls refresh once.
- Sign out calls `POST /v1/auth/logout` and clears the local session; it works
  offline too.
- Settings shows the signed-in account and a sign-out button.
- Base URL: `http://10.0.2.2:3000/v1/` for the Android emulator. Override with
  `-PnemotexApiBaseUrl=https://host/v1/`. Cleartext HTTP is allowed in debug
  builds only.

Not verified yet:

- No Android emulator or device was available, so the screens were not viewed
  and the API connection was not tried on a device.

Phase 2 leftovers (implemented):

- Email verification: codes are hashed with SHA-256, valid 24 hours, sent on
  registration and on request. `POST /v1/auth/email/verify/request` and
  `POST /v1/auth/email/verify`.
- Account recovery: `POST /v1/auth/password/forgot` always answers 204 so it
  cannot reveal accounts; `POST /v1/auth/password/reset` sets the new password
  and revokes every session. Codes are valid 1 hour and single use.
- Email delivery uses Resend when `RESEND_API_KEY` and `EMAIL_FROM` are set.
  Without them, emails go to the server log so the flow can be tried locally.
- Android profile editing screen, devices screen with revoke, email
  verification dialog in Settings, and the forgot/reset password screen.

Not implemented in Phase 2 yet:

- OpenAPI-driven client generation. Android clients are still hand-written
  against `docs/api/openapi.yaml`.

## Phase 3 details (in progress)

Backend (implemented and tested):

- Committed migration `prisma/migrations/20261222010000_messaging`: tables
  `Conversation`, `ConversationParticipant`, `Message`.
- `POST /v1/conversations` finds or creates one direct chat per user pair.
- `GET /v1/conversations`, `GET /v1/conversations/:id` show peer, last
  message, unread count and read pointers.
- `GET /v1/conversations/:id/messages` pages history with `limit`,
  `beforeSeq` and `afterSeq`.
- `POST /v1/conversations/:id/messages` is idempotent per `clientMessageId`
  and rejects empty or over-4000-character bodies.
- `POST /v1/conversations/:id/read` moves the read pointer forward only.
- Only participants can read or write a conversation; others get 404.
- WebSocket at `/v1/ws` authenticates with the Bearer access token (session
  must be active) and sends `message.new` and `message.read` to participants.
- Tests cover these rules with two and three users and a real WebSocket client.

Android (implemented, unit tested, not tried on a device):

- Chats list from the server, cached in Room, with unread badges and a
  "New chat" dialog that opens a chat by username.
- Chat screen with bubbles, send, optimistic status (sending, sent, read,
  not sent with tap-to-retry), load older messages, and read receipts.
- OkHttp WebSocket client with reconnect, token refresh near expiry, and
  `message.new` / `message.read` handling. Own echoes deduplicate by
  `clientMessageId`. The socket also sends a connected event on open.
- When the socket opens or reconnects, the app re-sends every message that
  the server has not confirmed (pending, sending, or failed). It reuses the
  original `clientMessageId`, so a resend cannot make a duplicate. A send
  that fails again stays FAILED for the next try.
- Delta sync: on socket open or reconnect the app asks for messages with
  `afterSeq` equal to the newest local sequence number for each conversation
  with local history. It follows `hasMore` pages, then refreshes the chat
  list for new previews and unread counts.
- Room schema version 2 adds message sequence numbers and the peer read
  pointer, with a migration from version 1. A Robolectric test runs the
  migration on a real SQLite file and checks old rows and new columns.
- Local cache is cleared on sign-out.

Phase 3 leftovers (implemented):

- Message edit: `PATCH /v1/conversations/{id}/messages/{messageId}` for the
  sender only, sets `editedAt`, rejects deleted messages and empty bodies.
- Message delete: `DELETE /v1/conversations/{id}/messages/{messageId}` for the
  sender only. Soft-deletes (empty body, `deletedAt`), removes an attachment
  file and its row, and is harmless to repeat.
- Both deliver `message.updated` over WebSocket. Android shows Edited and
  Message deleted, and long-press on an own message opens Edit and Delete.
- Push notifications: `POST /v1/push/tokens` and `DELETE /v1/push/tokens` store
  FCM tokens. When a message is sent, offline participants (no open WebSocket)
  get a push through FCM HTTP v1 if `FCM_SERVICE_ACCOUNT_JSON` is set. Tokens
  reported unregistered are removed. Without the setting, push is off.
- Android: firebase-messaging service, notification channel, and token
  registration. The app removes its token with `DELETE /v1/push/tokens`
  before sign-out, while the session is still valid. Push is active only
  when the build has `nemotexFcm*` Gradle properties; otherwise the app runs
  without push.
- Room schema version 4 adds `editedAt` and `deletedAt` (migration 3 to 4).

Not done yet in Phase 3:

- No Android emulator or device was available, so the chat screens were not
  viewed and live delivery was not tried from the app.
- Email and push delivery were not tried against real providers in this
  environment; tests use recording fakes.

## Phase 4 details (in progress)

Backend (implemented and tested):

- Committed migration `prisma/migrations/20261222020000_phase4_groups_media`:
  group fields on `Conversation`, roles on `ConversationParticipant`, message
  kind and expiry on `Message`, new `MediaAttachment` table.
- Groups: `POST /v1/conversations/groups`, member list, add member, change
  role, remove member or leave, and group settings update. Roles are OWNER,
  ADMIN and MEMBER. The backend checks every permission: only OWNER and ADMIN
  add or remove members, only OWNER changes roles, the owner cannot leave, and
  non-members get 404 for every group route. Groups hold up to 50 members.
- Media: `POST /v1/media` takes the raw file bytes (max 25 MiB). The server
  detects the type from the bytes and ignores client names and MIME types.
  Allowed: JPEG, PNG, GIF, WebP, MP4/M4A, OGG, FLAC, WebM audio, MP3 and PDF.
  Files are stored privately on disk under `MEDIA_DIR` with server-generated
  keys. `GET /v1/media/:id` serves the file only to participants of the
  conversation, and only to the uploader before it is sent. `DELETE
  /v1/media/:id` cancels an unsent upload. Voice notes are audio attachments
  with an optional duration.
- Messages can carry an `attachmentId` with an optional caption. The same
  attachment cannot be used twice, and only the uploader can send it.
- Disappearing messages: `PATCH /v1/conversations/:id` sets the timer to 0
  (off), 60, 3600, 86400 or 604800 seconds. New messages get an `expiresAt`.
  Expired messages are deleted on read together with their files and their
  attachment rows. Direct chats allow either participant; groups allow OWNER
  and ADMIN.
- `conversation.updated` is sent over WebSocket when group details, members
  or roles change.
- Media storage is a single storage service on local disk. A shared object
  store can replace it later without changing the API.

Android (implemented, unit tested, not tried on a device):

- New group dialog on the chats screen: name, description and usernames.
- Chat details screen for every conversation and group info for groups:
  rename and description, disappearing-message options, member list, add
  member, make admin or member (owner only), remove member, leave group.
- Sending attachments: the add button picks a photo, video, audio or PDF; the
  server sniffs the type. The text in the input becomes the caption. The app
  checks the 25 MB limit before upload.
- Message bubbles show images inline, voice notes with play and stop, and
  files or videos that open in a viewer app after download. Downloads use the
  authorized `GET /v1/media/:id` route.
- Voice notes: the Voice button records MPEG-4 AAC with the microphone, asks
  for the RECORD_AUDIO permission, and uploads with the duration.
- Disappearing messages: the timer can be set per chat. New messages get an
  `expiresAt` and the chat hides local rows when that time passes.
- `conversation.updated` updates a conversation in the local cache; a 404
  removes the chat and its messages, for example after leaving a group.
- Attachments and queued attachment messages are re-sent on reconnect with
  the same `clientMessageId` and attachment ID.
- Room schema version 3 adds group fields and attachment columns, with a
  migration from version 2. Robolectric tests run 1 to 3 and 2 to 3 on a real
  SQLite file.

Server-side cleanup (implemented):

- `ExpiryPurgeService` runs on a timer and deletes expired messages in every
  conversation, together with their attachment files. Expired messages are no
  longer deleted only when a conversation is read. The timer is set by
  `MESSAGE_PURGE_INTERVAL_MS` (default 60000 ms). The end-to-end test uses a
  short interval and checks that the job runs without a read request.

Not done yet in Phase 4:

- No Android emulator or device was available, so the Phase 4 screens were not
  viewed and live upload, playback and group flows were not tried from the app.

## Phase 5 details (in progress)

Phase 5a (implemented and tested):

- Contacts: `GET /v1/contacts`, `POST /v1/contacts` and `DELETE /v1/contacts/{userId}` save a personal address book. A contact is visible only to its owner and the other user is not notified. Adding a user who does not exist gives 404, adding yourself gives 400 and adding the same user twice gives 409.
- User search: `GET /v1/users/search?q=` finds users by part of their username (2-30 characters). The caller is excluded and results never include email or other private fields.
- Notification settings: `GET` and `PATCH /v1/users/me/notifications` store `pushEnabled` and `previewEnabled`. A user with no stored row gets both on. Push delivery skips a recipient with push off, and hides the message text when the preview is off.
- Android: a Contacts screen in Settings lists saved contacts, searches users by username, adds and removes contacts, and opens a direct chat when a contact is tapped. A Notifications screen in Settings has two switches for push and message preview.
- New e2e tests cover search privacy, contact rules, settings validation and push delivery with settings. Android unit tests cover the new repository calls.

Phase 5b (implemented and tested):

- Phone number: `User.phone` is an optional unique E.164 number (migration `20261223020000_phone_and_sms`). Registration accepts `phone` and `PATCH /v1/users/me` sets or clears it with `phone` (null clears). Another account using the same number gives 409. `PublicUser` includes `phone`; public profiles never show it.
- SMS delivery uses Sent (`https://api.sent.dm/v3/messages`) when `SENT_API_KEY` is set. Without it, SMS goes to the server log, same as email and push. The code and hash are the same as email verification codes.
- Fallback on registration: the code is sent by email. If email delivery fails and the account has a phone number, the same code is sent by SMS instead.
- Explicit request: `POST /v1/auth/email/verify/request` takes an optional `{ "channel": "EMAIL" | "SMS" }` body. Missing channel means email. Asking for SMS without a phone number gives 400.
- Tests: `sms-fallback.e2e-spec.ts` covers email-to-SMS fallback, on-demand SMS, phone validation, uniqueness and clearing, and public profile privacy. `sms-transport.spec.ts` covers transport selection by env and the Sent request.
- Android: the registration screen and the profile edit screen have an optional phone number field with the same E.164 check as the backend. The profile save sends the phone only when it changed, so clearing it sends null. The email verification dialog has a "Send code by SMS" button when the account has a phone number, and a hint to add one otherwise. Android unit tests cover phone validation, phone updates and the SMS request channel.
- Not done: No live SMS was sent because no Sent API key is set here. The new Android screens were not viewed on a device.

Phase 5c (implemented and tested on the backend and in Android unit tests):

- Call transport: WebRTC peer-to-peer media with STUN/TURN ICE servers. STUN comes from `CALL_ICE_SERVERS` (STUN-only JSON array) or `CALL_STUN_URLS`. TURN comes from `TURN_URLS` with the server-only `TURN_SHARED_SECRET`; the backend returns time-limited TURN REST credentials bound to each authenticated user and never returns the secret. Static TURN credentials in `CALL_ICE_SERVERS` are rejected. A self-hosted coturn server is the documented choice (see `docs/CALLS_TURN.md`); no TURN server was deployed and no managed TURN provider was selected. When no STUN and no TURN are set, calls are off: `GET /v1/calls/config` returns `enabled: false` and `POST /v1/calls` returns 503.
- Backend signaling (`backend/src/calls`): `GET /v1/calls/config`, `POST /v1/calls`, `GET /v1/calls/{id}`, `POST /v1/calls/{id}/answer`, `POST /v1/calls/{id}/ice`, `POST /v1/calls/{id}/decline` and `POST /v1/calls/{id}/end`. Calls are allowed in direct chats only, one call per user at a time, and only participants can read or change a call. Offer, answer, ICE candidates, decline and end are forwarded over `/v1/ws` as `call.incoming`, `call.answered`, `call.ice`, `call.declined` and `call.ended`. Call state lives in memory; a server restart drops ringing and active calls.
- Tests: `calls-config.spec.ts` covers env parsing and the off switch. `calls.e2e-spec.ts` covers a full call over a real WebSocket (invite, answer, ICE both ways, end, new call), declines, permissions, group refusal, invalid input and the disabled server.
- Android: Stream WebRTC Android (`io.getstream:stream-webrtc-android:1.3.10`) provides the media engine. Direct chats have Call and Video buttons in the top bar. A call screen shows outgoing, incoming (Accept/Decline), and active states with mute, end, and remote plus local video views. Permissions RECORD_AUDIO and CAMERA are requested before a call. Repository tests cover outgoing flow, incoming accept with early ICE, decline, disabled calls, mute and connection failure. Event parser tests cover all call events.
- Not done: No call was placed between two real devices or emulators, so media, camera, echo, and NAT traversal through a real TURN server were not tried. The call UI was not viewed on a device.

Not done yet in Phase 5:

- Group calls and call history in the chat list.
- In-app notification settings for groups or per conversation.
- No Android emulator or device was available, so the new screens were not viewed.

## Phase 6 details (implemented, not verified on devices)

- Transport: Google Nearby Connections (`com.google.android.gms:play-services-nearby:19.5.1`, strategy P2P_CLUSTER). It uses Bluetooth and Wi-Fi between close phones and needs no internet. The phone advertises and discovers with the user's display name as its endpoint name.
- Android (`data/nearby`, `feature/nearby`): a Nearby button on the Chats screen opens the Nearby screen. The screen asks for Bluetooth and location permissions, then lists nearby phones with a Connect button. The connection opens a chat stored in Room with `isNearby = true` and id `nearby-<endpointId>`.
- Messages are small JSON text payloads sent directly between the phones: `message`, `edit` and `delete`. Incoming payloads update Room, the last message preview and the unread count. Text only: attachments, calls, info and server features are hidden for nearby chats. Nearby chats stay on the device after sign-out and after a server conversation refresh.
- Tests: `NearbyChatRepositoryTest` covers discovery, connect, opening the conversation, envelopes for message/edit/delete, incoming handling, malformed payloads and failure state. `ChatRepositoryTest` covers sending, editing, deleting, marking read and keeping nearby chats on refresh without calling the server API.
- Not done: No two real phones were tried, so discovery, connection, permissions and payload delivery over Bluetooth/Wi-Fi were not tested. The Nearby screen was not viewed on a device. Retrying a failed nearby message after reconnect is not automatic.

## Phase 7 details (implemented, provider not tried live)

- Provider: BytePlus ModelArk (OpenAI-compatible chat completions at `https://ark.ap-southeast.bytepluses.com/api/v3/chat/completions`, Bearer `ARK_API_KEY`, body `{ model, messages }`). The assistant is on only when both `ARK_API_KEY` and `ARK_MODEL` are set; `ARK_BASE_URL` can override the data plane URL. Without keys the assistant is off: `GET /v1/assistant/config` returns `enabled: false` and the other routes return 503, the same pattern as calls.
- Backend (`backend/src/assistant`): `GET /v1/assistant/config`, `POST /v1/assistant/chat`, `POST /v1/assistant/smart-replies` and `POST /v1/assistant/translate`. All need a signed-in user and are limited to 30 requests per minute per client.
- Permissions: the assistant reads a chat only when the request names a `conversationId`, and only if the caller is a participant of that chat (otherwise 404). Smart replies read the chat named in the request with the same check. Translation sends only the text given and stores nothing.
- Input limits: chat history has 1 to 20 messages of 1 to 4000 characters with role `user` or `assistant` (clients cannot send system messages). Text for translation is 1 to 4000 characters. The model sees at most 20 recent messages as chat context and 10 for smart replies. A provider failure becomes 502 without provider detail.
- Smart replies: the model is asked for a JSON array of three short replies. The server strips code fences, accepts a plain line list as a fallback, and returns at most three items. An empty chat returns an empty list without calling the model.
- Android (`data/assistant`, `feature/assistant`): Settings has an "AI assistant" screen. It checks the server config, shows a notice when the assistant is off, and gives a simple chat with the last 20 messages. In a server chat, a "Smart replies" button shows up to three suggestions; tapping one sends it. Long-press on a message offers "Translate"; the translation opens in a dialog in the device language. Nearby chats have no assistant actions.
- Offline AI (Android): the assistant screen also uses the on-device Gemini Nano model through the ML Kit GenAI Prompt API (`com.google.mlkit:genai-prompt:1.0.0`, Android 26+). `OnDeviceAssistant` checks the model status (available, downloadable, downloading, unavailable), can download the model, and builds a plain-text prompt from the last 20 messages. The app selects the on-device model when the server assistant is off or the server cannot be reached, and lets the user switch between "Server" and "On device" when both work. On-device text never leaves the phone. On phones without AICore the status is unavailable and the app shows a notice.
- Tests: `assistant-provider.spec.ts` covers env parsing, the off switch, the ModelArk request shape and errors, and suggestion parsing. `assistant.e2e-spec.ts` covers config, chat, multi-turn history, translation, input checks, provider failure as 502, chat context only for participants, smart replies, and the disabled server. `AssistantRepositoryTest.kt` covers the Android client calls and error mapping. `AssistantViewModelTest.kt` covers server and on-device selection, fallback when the server is off or offline, model download, the unavailable state and the on-device prompt.
- Not done: No live ModelArk request was sent because no API key is set here, so provider replies were tested with a fake provider. Offline AI was tested with a fake on-device assistant; no phone with Gemini Nano was available, so the real model calls and the download flow were not tried. The new Android screens were not viewed on a device. Server-mode text is sent to BytePlus for processing; smart replies and translation still use the server only.

## Phase 8 details (implemented, not verified on devices)

- Backend: the `Profile` table has two optional JSON columns, `avatarConfig` and `pet` (migration `20261224000000_phase8_avatar_pet`). `PATCH /v1/users/me` accepts `avatarConfig` (background, body, eyes, accessory) and `pet` (species, color, accessory, name of 1-20 characters); null clears either one. Every option is checked against a fixed allowlist, unknown keys and values give 400. Both choices appear in `GET /v1/users/me`, `GET /v1/users/{id}` and in the chat `peer` object.
- Avatar choices: background `navy | coral | turquoise | mist | plum`; body `coral | turquoise | mist | gold | lilac`; eyes `dot | wide | sleepy | happy | star`; accessory `none | hat | glasses | headphones | crown`.
- Pet choices: species `cat | dog | bunny | bot | dragon`; color `navy | coral | turquoise | mist | gold`; accessory `none | bow | scarf | sparkle`; name 1-20 characters, trimmed. The pet name is shown to other users because it is part of the public profile.
- Android (`data/studio`, `feature/studio`, `ui/brand/PixelArt.kt`): Settings has an "Avatar and pet studio" item. The studio screen shows a live pixel-art preview on a 12 x 12 grid, option chips for the avatar, and a pet section with a "No pet" choice, option chips and a name field. Save sends both choices and refreshes the signed-in user. The avatar is drawn in the Settings account card and in direct-chat rows of the chat list; the pet and its name are drawn in the Settings account card. The peer avatar choices are cached in Room (schema version 5, migration 4 to 5).
- Tests: `customization.e2e-spec.ts` covers storing and reading both choices, the public profile and peer views, keeping choices on other profile updates, clearing with null, and rejecting bad options or names. `AuthRepositoryTest.kt` covers saving the choices and removing the pet. `CustomizationTest.kt` covers the avatar cache codec and the default ids. `MigrationTest.kt` covers schema version 5.
- Not done: No Android device was available, so the studio screen, the pixel art and the chat list avatars were not viewed. Other users see a changed avatar in the chat list only after the next conversation refresh. Member lists, search results and contacts do not include the avatar choices yet, and the group chat rows keep a text-only header.

## Phase 9 details (implemented, not verified on devices)

- Backend (`backend/src/safety`, migration `20261225000000_phase9_stealth_safety`):
  - Stealth Mode: `NotificationSetting.stealthEnabled`. A stealth push has the title `NEMOTEX` and the body `New message`; it hides the sender name and the message text. The notification settings routes now include the flag.
  - Reports: `POST /v1/reports` takes a `messageId` (caller must be in that chat and not the sender) or a `reportedUserId` (not yourself), a reason (`SPAM | ABUSE | HARASSMENT | IMPERSONATION | OTHER`) and optional details (500 characters). `GET /v1/reports/me` lists reports filed by the caller and reports about the caller, with role `REPORTER` or `REPORTED`. Reports stay after the message is deleted.
  - Appeals: `POST /v1/appeals` is open to the reporter or the reported user of a resolved report, with 10-1000 characters; one open appeal per person per report. `GET /v1/appeals/me` lists own appeals.
  - Moderation: `GET /v1/moderation/reports`, `POST /v1/moderation/reports/{id}/resolve`, `GET /v1/moderation/appeals` and `POST /v1/moderation/appeals/{id}/resolve`. The account email must be in `MODERATION_EMAILS`; with no list every moderation call gives 403.
  - Emergency SOS: `GET/POST /v1/sos/contacts`, `DELETE /v1/sos/contacts/{id}` (up to 5 contacts, unique E.164 numbers) and `POST /v1/sos/trigger`. The trigger sends one SMS per contact through the SMS transport (with the optional message and a map link when latitude and longitude are given), stores the event, and answers with the number of contacts notified. A failed SMS does not stop the other alerts.
  - Rate limits: 20/min for reports and adding contacts, 10/min for appeals and SOS triggers.
- Android (`data/safety`, `feature/safety`, `feature/sos`):
  - Notifications has a "Stealth mode" switch.
  - Long-press on another user's message in a server chat offers "Report"; a dialog asks for a reason and optional details.
  - Settings has "Reports and appeals": lists own reports with status and moderator notes, an "Appeal" action on decided reports, an appeal dialog, and the list of own appeals.
  - Settings has "Emergency SOS": manage contacts (name and phone), write an optional message, confirm, then send. If location permission is granted it sends the last known location; otherwise the alert goes without a location. The phone asks for location permission on the first SOS only.
- Tests: `phase9.e2e-spec.ts` covers stealth pushes, report and appeal rules, moderation gating, contact limits and SOS SMS (including location and a failed SMS). `SafetyRepositoryTest.kt` covers the Android client calls; `AuthRepositoryTest.kt` covers the stealth switch.
- Not done: No Android device was viewed, so the new dialogs and screens were not tried. No live SMS was sent because no Sent API key is set here; tests use a recording fake. The SOS alert goes only to the user's saved contacts; it does not call emergency services. Moderation is API-only (no moderator web page or Android screen). Location sends only the last known fix from the phone and needs the permission.

## Phase 10 details (review pass, no device or load testing)

- `backend/test/phase10-flow.e2e-spec.ts` runs one full journey across profile studio, direct chat (send, read, edit, delete), report, moderation decision, appeal, stealth push, SOS SMS, sign-out and session revocation.
- Accessibility: the top bar back button uses a translated label; `NemoErrorState` has no hard-coded English default. The web client uses real labels, alert roles and focus outlines.
- Security and release notes: see `docs/PHASE10_REVIEW.md` (checked items, known gaps, release checklist).
- Not done: no real-device walkthrough, no screen-reader test, no load or latency measurement, no penetration test, no store signing or release.

## Phase 11 details (web client, not tried in a browser)

- `web/` holds a small single-page web client: `index.html`, `styles.css`, `app.js`, `manifest.webmanifest`, `sw.js` and `icon.svg`. It has sign-in and account creation, the chats list with unread badges, a new-chat form by username, a chat view with message bubbles, send, mark-read and older history through the same `/v1` REST API, plus sign-out.
- The backend serves `web/` at `/` (`backend/src/web-client.ts`, called in `main.ts`). API routes stay under `/v1`. When the `web/` folder is missing, the backend runs API-only.
- Desktop and mobile install: the manifest and service worker make the same client installable as a standalone app (PWA) from Chrome or Edge on a desktop. No native desktop installer (Electron, Tauri and similar) is built.
- Realtime: browsers cannot set the `Authorization` header on a WebSocket, so the web client polls the open chat every 5 seconds instead of using `/v1/ws`. Polling stops on leave and on sign-out.
- Tests: `node --test web/app.test.mjs` checks the helper functions; `backend/test/web-client.e2e-spec.ts` checks that the backend serves the shell and keeps `/v1` protected.
- Not done: The web client was not opened in a browser against a live API in this environment, so layout, sign-in, chat and polling were not tried end to end. Attachments, calls, assistant, studio, reports, SOS and moderation are not in the web client.

## How to run the checks

Backend:

```bash
cd backend
npm install
npm run build
npm test        # starts a private PostgreSQL instance for tests
```

Web client helpers:

```bash
node --test web/app.test.mjs
```

Android:

```bash
cd android
./gradlew testDebugUnitTest assembleDebug   # Robolectric downloads its Android runtime on the first run
```

To run the API locally for the emulator or the web client:

```bash
cd backend
# Start PostgreSQL, set DATABASE_URL, then:
npm run prisma:migrate
npm run start     # API at http://localhost:3000/v1, web client at http://localhost:3000/
```

## M2 - Theme import, export and sharing (implemented)

- Package format: `.nemotextheme` ZIP with `manifest.json` and optional `wallpaper.webp`.
- Export and share use a user-initiated privacy warning and show a progress state.
- Import validates the ZIP structure, checks CRC values, rejects encrypted archives, unsupported methods, duplicate or unexpected entries, path traversal and size limits while streaming.
- Wallpapers are validated as real WebP files with dimension limits. Imported file names and IDs are never trusted; new UUIDs are generated.
- Duplicate preset names offer explicit Rename, Overwrite or Skip choices.
- Imports are transactional: metadata is committed first, the replaced wallpaper is removed only after success, and failures roll back files, presets, wallpapers and preferences.
- Selected preset references stay valid after overwrite, and wallpapers used by other presets or preferences are kept.
- Wallpaper thumbnails decode bounds first, downsample and run on a background dispatcher.
- Unit tests cover package validation, round trips, rollback, duplicate resolution and export/share flows. Compose UI tests cover theme preview and the privacy warning dialog.
