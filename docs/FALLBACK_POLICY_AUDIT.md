# NEMOTEX Messaging Fallback Policy Audit

## Existing implementation

- Internet messaging persists local `MessageEntity` rows before transmission.
- `MessageStateMachine` covers `PENDING`, `SENDING`, `SENT`, `DELIVERED`,
  `READ` and `FAILED`; retries reuse a stable `clientMessageId`.
- Backend `sendMessage` deduplicates with the conversation/client ID pair.
- `ChatSocket` uses bounded exponential reconnect backoff with jitter.
- Nearby transport requires an explicit approve/reject step before accepting
  a new Nearby connection, but application-level identity verification and
  authenticated encryption are not complete.
- Backend SMS support exists for verification and emergency SOS only.
- The Android app has no ordinary-chat SMS route or charge-consent UI.
- Push notifications are notification delivery only.
- FCM, AI, call and media fallbacks depend on external provider/configuration.

## Added in this phase

- Typed Android route and delivery-state models.
- A pure `FallbackCoordinator` policy for internet-first, trusted Nearby,
  approval-gated SMS and queued fallback behavior.
- Persisted Room fallback attempt and per-conversation policy entities.
- Database migration 5 to 6.
- Unit tests for internet success, Nearby trust gates, SMS consent and bounded
  internet retry delay.

## Missing before fallback is complete

1. Integrate the coordinator with `ChatRepository.sendMessage`,
   `retryMessage` and `resendQueued`.
2. Persist one `FallbackAttemptEntity` per route attempt and reconcile
   provider acknowledgements.
3. Add global/per-conversation fallback policy UI and consent records.
4. Implement Android SMS preview/approval UX and explicit provider integration.
5. Complete Nearby authenticated encryption and stable identity verification.
6. Integrate route-specific delivery acknowledgements and race-safe deduplication.
7. Add app-restart/process-death retry tests.

## SMS safety

No ordinary chat SMS is sent in this implementation. The fallback coordinator
returns `AWAITING_USER_APPROVAL`; it sends only if a future explicit consent
path sets the policy to require no approval and records approval. The Android
app must never infer SMS consent from a phone number or silently incur carrier
charges.
