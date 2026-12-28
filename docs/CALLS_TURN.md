# WebRTC Calls: Self-Hosted TURN and Credential Security

This document covers Stage 4, Milestone 1: STUN/TURN connectivity and TURN
credential security. It describes how to run a self-hosted coturn server and
how the NEMOTEX backend issues short-lived TURN credentials.

No TURN server is deployed or configured by this milestone. The code works
with STUN only. TURN stays off until an operator sets `TURN_URLS` and
`TURN_SHARED_SECRET` on the backend and runs a coturn server.

## How credentials work

The backend keeps `TURN_SHARED_SECRET` only in its environment. For every
`GET /v1/calls/config` request it creates a TURN REST credential for the
authenticated user:

```
username   = "<expiryUnixSeconds>:<userId>"
credential = base64(HMAC-SHA1(TURN_SHARED_SECRET, username))
```

- The expiry is the current time plus `TURN_CREDENTIAL_TTL_SECONDS`
  (default 3600, allowed 60–86400).
- The user id is the authenticated JWT user. Another user gets a different
  username and a different credential.
- The response contains `iceServers` with the generated TURN username and
  credential, plus `turnCredentialExpiresAt` (ISO 8601). It never contains
  the shared secret.
- The STUN list is separate from the TURN settings. STUN entries carry no
  credentials.
- When `TURN_URLS` is unset, responses contain STUN servers only and
  `turnCredentialExpiresAt` is `null`.
- Static TURN credentials in `CALL_ICE_SERVERS` are rejected at startup so
  they cannot reach the client response path.

coturn with `use-auth-secret` recomputes the HMAC and checks the expiry itself.
Expired usernames are refused by coturn.

## Backend settings

| Variable | Required | Description |
|---|---|---|
| `CALL_ICE_SERVERS` | No | Legacy JSON array of STUN-only ICE server objects. TURN URLs, `username` and `credential` are rejected. |
| `CALL_STUN_URLS` | No | Comma-separated `stun:` or `stuns:` URLs. |
| `TURN_URLS` | With TURN | Comma-separated `turn:` or `turns:` URLs, for example `turn:turn.example.org:3478,turns:turn.example.org:5349`. |
| `TURN_SHARED_SECRET` | With `TURN_URLS` | coturn `static-auth-secret`. At least 32 characters. Server-only. |
| `TURN_CREDENTIAL_TTL_SECONDS` | No | Credential lifetime, 60–86400 seconds. Default 3600. |

Calls are enabled when at least one STUN or TURN URL is configured. With no
STUN and no TURN setting, calls stay off and `POST /v1/calls` returns 503.

Example STUN-only local configuration:

```bash
CALL_STUN_URLS="stun:stun.example.org:3478"
```

Example with self-hosted TURN:

```bash
CALL_STUN_URLS="stun:turn.example.org:3478"
TURN_URLS="turn:turn.example.org:3478,turns:turn.example.org:5349"
TURN_SHARED_SECRET="<64 hex characters from a random generator>"
TURN_CREDENTIAL_TTL_SECONDS="3600"
```

## Self-hosted coturn setup

Use your own host and domain, for example `turn.example.org`. Do not use
public shared TURN servers. Do not use a paid managed TURN provider without
approval.

### 1. Install coturn

Install coturn from your operating system package or build it from
`https://github.com/coturn/coturn`. coturn is free and open source.

### 2. Generate the shared secret

Generate a random secret on the server and store it in your secret manager or
deployment secret store:

```bash
openssl rand -hex 32
```

Place the same value in the backend `TURN_SHARED_SECRET` and in the coturn
configuration. Never commit it, never put it in Android, and never write it
in logs or tickets.

### 3. Configure coturn

Example `/etc/coturn/turnserver.conf`:

```ini
# Listener
listening-port=3478
tls-listening-port=5349
fingerprint
realm=turn.example.org
server-name=turn.example.org

# Long-term credential mechanism with time-limited TURN REST credentials.
lt-cred-mech
use-auth-secret
static-auth-secret=<same value as TURN_SHARED_SECRET>

# TLS for turns: URLs. Use a valid certificate for the TURN host name.
cert=/etc/letsencrypt/live/turn.example.org/fullchain.pem
pkey=/etc/letsencrypt/live/turn.example.org/privkey.pem

# Relay port range
min-port=49152
max-port=65535

# Safety limits: refuse internal, loopback, link-local and multicast peers.
no-multicast-peers
denied-peer-ip=0.0.0.0-0.255.255.255
denied-peer-ip=10.0.0.0-10.255.255.255
denied-peer-ip=100.64.0.0-100.127.255.255
denied-peer-ip=127.0.0.0-127.255.255.255
denied-peer-ip=169.254.0.0-169.254.255.255
denied-peer-ip=172.16.0.0-172.31.255.255
denied-peer-ip=192.168.0.0-192.168.255.255
denied-peer-ip=::1
denied-peer-ip=fc00::-fdff:ffff:ffff:ffff:ffff:ffff:ffff:ffff
denied-peer-ip=fe80::-febf:ffff:ffff:ffff:ffff:ffff:ffff:ffff
denied-peer-ip=ff00::-ffff:ffff:ffff:ffff:ffff:ffff:ffff:ffff

# Basic abuse controls
user-quota=12
total-quota=1200
stale-nonce=600

# Do not expose the telnet CLI
no-cli
```

Adjust limits for your host. Keep the relay range reachable in the firewall.

### 4. Firewall

Open only what TURN needs:

- TCP 3478 and UDP 3478 for `turn:`.
- TCP 5349 for `turns:` with TLS.
- UDP relay range `49152-65535` (or your configured range).

### 5. Verify

- Check that the coturn process runs and listens on the configured ports.
- Check the backend configuration validation at startup.
- Request `GET /v1/calls/config` with a valid access token and confirm:
  - STUN entries have no `username` or `credential`.
  - The TURN entry has a `username` of the form `<expiry>:<userId>`.
  - The TURN entry has a `credential` value.
  - `turnCredentialExpiresAt` matches the expiry in the username.
  - The shared secret does not appear anywhere in the response.
- Request the same route with a second user and confirm a different username
  and credential.
- With TURN URLs unset, confirm the response has STUN only and calls still
  work.

## Secret management

- Keep `TURN_SHARED_SECRET` in the backend deployment secret store only.
- Restrict who can read the backend environment and coturn configuration.
- Do not write the secret to logs, monitoring, analytics, crash reports or
  API responses. The backend code does not log it.
- Do not store TURN credentials in Android build files, Gradle properties or
  resources. The app receives them at runtime from the authenticated API.
- Rotate the secret if it is exposed. To rotate, generate a new value, update
  coturn and the backend together, then restart both. Existing TURN
  credentials become invalid at coturn immediately; new calls fetch new
  credentials on the next config request. Rotate during low call traffic.
- Review access logs and coturn logs for unexpected allocation volume.

## Credential expiration and long calls

Credentials are valid until the username expiry timestamp. The default
lifetime is one hour. Choose a TTL that covers a normal call while limiting
the time a leaked credential is useful.

Current limitation: an active call does not fetch new credentials mid-call.
If a call runs longer than the TTL, its existing TURN allocation may expire.
A future milestone (ICE restart and call recovery) should refresh config and
restart ICE before expiry. Until then, set `TURN_CREDENTIAL_TTL_SECONDS` above
the expected maximum call length, up to 86400 seconds.

## What this milestone does not do

- No TURN server is deployed or hosted.
- No managed or paid TURN provider is selected.
- No public shared TURN server is used.
- No ICE restart, WebSocket resync, audio routing or camera change is added.
- No database migration is added.

Real device tests on mobile networks, forced TURN relay, TLS, and network
handover still need a deployed coturn host and physical phones. That testing
is not part of this milestone.
