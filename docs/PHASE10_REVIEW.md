# Phase 10: integration, quality and release review

This note records what Phase 10 checked and changed. It is a working record,
not a claim that the app is ready for a store release.

## Integration

- `backend/test/phase10-flow.e2e-spec.ts` runs one journey across features:
  health check, registration, profile studio (avatar and pet), direct chat
  with peer avatar, send / read / edit / delete, message report, moderation
  decision, appeal and appeal decision, Stealth Mode push with generic text,
  Emergency SOS SMS with map link, sign-out and session revocation.
- `backend/test/web-client.e2e-spec.ts` checks that the backend serves the web
  client (Phase 11) at `/` and that `/v1` routes keep their auth.

## Security review (what was checked)

- Passwords stay Argon2id hashes; refresh tokens stay hashed and rotate.
- Every route uses `JwtAuthGuard` except register, login, refresh, logout,
  forgot/reset password, health and verify/request. The new `/reports`,
  `/appeals`, `/sos/*` and `/moderation/*` routes all require a valid
  session; moderation routes also require the account email to be listed in
  `MODERATION_EMAILS` (unset means every moderation call answers 403).
- Reports about a message need membership in that message's chat; people
  outside the chat get 404, so a report cannot be used to probe other chats.
  Own messages cannot be reported. Reports survive message deletion.
- Appeals are visible only to the reporter or the reported user of that
  report; unknown reports give 404. One open appeal per person per report.
- SOS alerts go only to the caller's own contacts (maximum 5). A failing SMS
  does not stop the other alerts and never throws to the client.
- Input validation stays strict: `whitelist` + `forbidNonWhitelisted`, length
  limits on report details (500), appeal text (10-1000), pet names (1-20),
  SOS message (300) and notes (300).
- Rate limits: 20/min for reports, 10/min for appeals and SOS triggers,
  20/min for adding emergency contacts; the global limits stay in place.
- Public responses still exclude email, phone (except own account) and
  password hashes. Report responses reveal the reported user's public name
  only.
- Stealth Mode removes the sender name and message text from push payloads,
  not only from the visible title.

Known gaps (not fixed here):

- No content moderation scanner, no account ban/suspension flow, no admin web
  console. Moderators use the `/v1/moderation/*` API directly.
- No reverse proxy, TLS or security headers in this repository. Run the API
  behind a TLS reverse proxy that sets `Strict-Transport-Security`,
  `X-Content-Type-Options`, `Content-Security-Policy` and `Referrer-Policy`.
- No antivirus or content scanning for uploaded media beyond type sniffing
  and size limits.
- No penetration test or external audit was done.

## Accessibility

- The Android top bar back button now uses the translated "Back" label.
- `NemoErrorState` no longer has a hard-coded English retry label; callers
  pass a string resource, and the button is hidden when no label is given.
- Icon-only buttons in the chats, chat, auth and profile screens already have
  content descriptions. New Phase 8/9 screens use text buttons for actions.
- The web client uses real labels, `role="alert"` for errors, `role="tablist"`
  for the sign-in / create-account tabs and `aria-live="polite"` on the view
  container. It has a visible focus outline and a dark high-contrast palette.
- Not done: no screen-reader walkthrough on a device (no device available),
  no font-scale test, no contrast audit tool run.

## Performance

- New Phase 9 tables have indexes for the queries used: reports by status
  and creation time, reports by reporter, appeals by user and status, SOS
  events by user and time, and a unique index on emergency contacts.
- The web client polls every 5 seconds only while a chat is open and stops
  when the user leaves the chat or signs out.
- No load, latency or memory measurement was done. No benchmark numbers are
  claimed.

## Release checklist (to do before a store release)

1. Run the backend and Android checks (see ROADMAP) on CI and on a clean
   machine.
2. Test on at least two real Android phones: sign-in, chat, media, calls,
   Nearby Chat, AI assistant server and on-device modes, studio, reports,
   SOS SMS and Stealth Mode push.
3. Set production secrets on the server: `DATABASE_URL`,
   `JWT_ACCESS_SECRET`, `MODERATION_EMAILS`, and as needed `ARK_*`, Resend,
   `SENT_API_KEY`, `FCM_SERVICE_ACCOUNT_JSON`, `CALL_ICE_SERVERS`. Start
   PostgreSQL, run `npm run prisma:migrate`, serve behind TLS.
4. Build the Android release APK/AAB with a private keystore (not in this
   repository), check the API base URL with `-PnemotexApiBaseUrl`.
5. Decide the web client deployment: the backend serves `web/` at `/`; add a
   Content-Security-Policy that allows only `'self'` for scripts and styles.
6. Write the privacy policy and terms: outbound text goes to BytePlus when
   server mode is on, SOS messages go by SMS to the user's contacts, and
   report/appeal data is stored for moderation.
7. Check store requirements (data safety form, permissions: location is
   optional and used for SOS and older Nearby Android versions).
