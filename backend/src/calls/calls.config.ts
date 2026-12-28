import { ServiceUnavailableException } from '@nestjs/common';
import { createHmac } from 'node:crypto';
import { isIPv4, isIPv6 } from 'node:net';

export interface IceServer {
  urls: string[];
  username?: string;
  credential?: string;
}

/** Self-hosted TURN settings. The shared secret never leaves the server. */
export interface TurnConfig {
  urls: string[];
  sharedSecret: string;
  credentialTtlSeconds: number;
}

export interface CallConfig {
  enabled: boolean;
  /** STUN-only ICE servers from CALL_ICE_SERVERS / CALL_STUN_URLS. */
  stunIceServers: IceServer[];
  /** TURN REST credential settings. Null when TURN is not configured. */
  turn: TurnConfig | null;
  /** How long a ringing call waits before it is marked missed. */
  ringingTimeoutMs: number;
}

/** Response sent to an authenticated client. It never contains the shared secret. */
export interface CallConfigView {
  enabled: boolean;
  iceServers: IceServer[];
  ringingTimeoutMs: number;
  /** ISO time when the generated TURN username and credential expire. */
  turnCredentialExpiresAt: string | null;
}

export interface TurnCredentials {
  username: string;
  credential: string;
  expiresAt: string;
}

export const CALL_CONFIG = Symbol('CALL_CONFIG');

export const DEFAULT_TURN_CREDENTIAL_TTL_SECONDS = 3600;
export const MIN_TURN_CREDENTIAL_TTL_SECONDS = 60;
export const MAX_TURN_CREDENTIAL_TTL_SECONDS = 86_400;
export const MIN_TURN_SHARED_SECRET_LENGTH = 32;

const STUN_SCHEMES = ['stun', 'stuns'] as const;
const TURN_SCHEMES = ['turn', 'turns'] as const;

/**
 * Reads the WebRTC transport settings from the environment.
 *
 * - `CALL_ICE_SERVERS` (legacy): JSON array of STUN-only ICE server objects.
 *   TURN URLs and credentials are rejected so static TURN credentials can
 *   never reach the client response path.
 * - `CALL_STUN_URLS`: comma-separated `stun:` or `stuns:` URLs.
 * - `TURN_URLS`: comma-separated `turn:` or `turns:` URLs. Requires
 *   `TURN_SHARED_SECRET`.
 * - `TURN_SHARED_SECRET`: coturn `static-auth-secret` value. Server-only.
 * - `TURN_CREDENTIAL_TTL_SECONDS`: lifetime of each generated credential,
 *   60–86400 seconds (default 3600).
 *
 * Calls are enabled when at least one STUN or TURN URL is configured. When
 * neither is set, calls are off.
 */
export function createCallConfigFromEnv(env: NodeJS.ProcessEnv = process.env): CallConfig {
  const ringingTimeoutMs = resolveRingingTimeoutMs(env);

  const legacy = env.CALL_ICE_SERVERS?.trim();
  const stunIceServers = legacy ? parseLegacyStunServers(legacy) : [];
  const stunUrls = parseUrlList(env.CALL_STUN_URLS, 'CALL_STUN_URLS', STUN_SCHEMES);
  if (stunUrls.length > 0) {
    stunIceServers.push({ urls: stunUrls });
  }

  const turnUrls = parseUrlList(env.TURN_URLS, 'TURN_URLS', TURN_SCHEMES);
  const secret = env.TURN_SHARED_SECRET?.trim() ?? '';
  let turn: TurnConfig | null = null;
  if (turnUrls.length > 0) {
    if (!secret) {
      throw new Error('TURN_SHARED_SECRET is required when TURN_URLS is set');
    }
    if (secret.length < MIN_TURN_SHARED_SECRET_LENGTH) {
      throw new Error(
        `TURN_SHARED_SECRET must be at least ${MIN_TURN_SHARED_SECRET_LENGTH} characters`,
      );
    }
    turn = {
      urls: turnUrls,
      sharedSecret: secret,
      credentialTtlSeconds: resolveTurnTtlSeconds(env),
    };
  } else if (secret) {
    throw new Error('TURN_URLS is required when TURN_SHARED_SECRET is set');
  }

  return {
    enabled: stunIceServers.length > 0 || turn !== null,
    stunIceServers,
    turn,
    ringingTimeoutMs,
  };
}

/**
 * Creates a time-limited TURN REST credential for one authenticated user.
 * coturn with `use-auth-secret` expects `username = "<expiry>:<user>"` and
 * `credential = base64(HMAC-SHA1(sharedSecret, username))`.
 */
export function createTurnCredentials(
  turn: TurnConfig,
  userId: string,
  nowMs: number = Date.now(),
): TurnCredentials {
  if (userId.length === 0 || userId.includes(':')) {
    throw new Error('Invalid TURN user id');
  }
  const expiresAtSeconds = Math.floor(nowMs / 1000) + turn.credentialTtlSeconds;
  const username = `${expiresAtSeconds}:${userId}`;
  const credential = createHmac('sha1', turn.sharedSecret).update(username).digest('base64');
  return {
    username,
    credential,
    expiresAt: new Date(expiresAtSeconds * 1000).toISOString(),
  };
}

/**
 * Builds the client-facing ICE server list for one authenticated user. TURN
 * credentials are generated for that user only and expire after the configured
 * lifetime. The shared secret is never included.
 */
export function buildCallConfigView(
  config: CallConfig,
  userId: string,
  nowMs: number = Date.now(),
): CallConfigView {
  const iceServers: IceServer[] = config.stunIceServers.map((server) => ({
    urls: [...server.urls],
  }));
  let turnCredentialExpiresAt: string | null = null;
  if (config.turn) {
    const credentials = createTurnCredentials(config.turn, userId, nowMs);
    iceServers.push({
      urls: [...config.turn.urls],
      username: credentials.username,
      credential: credentials.credential,
    });
    turnCredentialExpiresAt = credentials.expiresAt;
  }
  return {
    enabled: config.enabled,
    iceServers,
    ringingTimeoutMs: config.ringingTimeoutMs,
    turnCredentialExpiresAt,
  };
}

function parseLegacyStunServers(raw: string): IceServer[] {
  let parsed: unknown;
  try {
    parsed = JSON.parse(raw);
  } catch {
    throw new Error('CALL_ICE_SERVERS must be valid JSON');
  }
  if (!Array.isArray(parsed) || parsed.length === 0) {
    throw new Error('CALL_ICE_SERVERS must be a non-empty JSON array');
  }
  return parsed.map((item, index) => {
    if (typeof item !== 'object' || item === null) {
      throw new Error(`CALL_ICE_SERVERS[${index}] must be an object`);
    }
    const record = item as Record<string, unknown>;
    if (record.username !== undefined || record.credential !== undefined) {
      throw new Error(
        `CALL_ICE_SERVERS[${index}] must not contain username or credential; set TURN_URLS and TURN_SHARED_SECRET for TURN`,
      );
    }
    const rawUrls = record.urls;
    const rawList = Array.isArray(rawUrls)
      ? rawUrls
      : typeof rawUrls === 'string'
        ? [rawUrls]
        : [];
    if (rawList.length === 0) {
      throw new Error(`CALL_ICE_SERVERS[${index}].urls is required`);
    }
    const urls: string[] = [];
    for (const candidate of rawList) {
      if (typeof candidate !== 'string' || candidate.trim().length === 0) {
        throw new Error(`CALL_ICE_SERVERS[${index}].urls is required`);
      }
      const url = candidate.trim();
      if (!isValidUrl(url, STUN_SCHEMES)) {
        throw new Error(
          `CALL_ICE_SERVERS[${index}].urls must contain STUN URLs only; set TURN_URLS and TURN_SHARED_SECRET for TURN`,
        );
      }
      if (!urls.includes(url)) urls.push(url);
    }
    return { urls };
  });
}

function parseUrlList(
  raw: string | undefined,
  label: string,
  schemes: readonly string[],
): string[] {
  if (!raw?.trim()) return [];
  const urls: string[] = [];
  for (const part of raw.split(',')) {
    const url = part.trim();
    if (!url) {
      throw new Error(`${label} contains an empty entry`);
    }
    if (!isValidUrl(url, schemes)) {
      throw new Error(`${label} must contain ${schemes.join('/')} URLs only`);
    }
    if (!urls.includes(url)) urls.push(url);
  }
  return urls;
}

/**
 * Validates a WebRTC STUN/TURN URI:
 *   scheme ":" host [ ":" port ] [ "?transport=" ("udp" | "tcp") ]
 * Host is a DNS name, an IPv4 address, or a bracketed IPv6 address. Paths,
 * fragments, user-info and unknown query parameters are rejected.
 */
function isValidUrl(url: string, schemes: readonly string[]): boolean {
  const match = /^([a-z][a-z0-9+.-]*):(.+)$/i.exec(url);
  if (!match) return false;
  if (!schemes.includes(match[1].toLowerCase())) return false;
  const rest = match[2];
  if (/\s/.test(rest) || /[#@/\\]/.test(rest)) {
    return false;
  }

  let hostPort = rest;
  const queryIndex = rest.indexOf('?');
  if (queryIndex !== -1) {
    hostPort = rest.slice(0, queryIndex);
    const query = rest.slice(queryIndex + 1);
    if (query.includes('?') || !/^transport=(udp|tcp)$/i.test(query)) {
      return false;
    }
  }

  return isValidHostPort(hostPort);
}

function isValidHostPort(hostPort: string): boolean {
  if (hostPort.length === 0) return false;

  let host: string;
  let port: string | undefined;

  if (hostPort.startsWith('[')) {
    const closeIndex = hostPort.indexOf(']');
    if (closeIndex === -1) return false;
    host = hostPort.slice(1, closeIndex);
    const after = hostPort.slice(closeIndex + 1);
    if (after.length > 0) {
      if (!after.startsWith(':')) return false;
      port = after.slice(1);
    }
    if (!isIPv6(host)) return false;
  } else {
    if (/[\[\]]/.test(hostPort)) return false;
    const colonIndex = hostPort.indexOf(':');
    if (colonIndex !== -1) {
      // A second colon would mean an unbracketed IPv6 address or extra data.
      if (hostPort.indexOf(':', colonIndex + 1) !== -1) return false;
      host = hostPort.slice(0, colonIndex);
      port = hostPort.slice(colonIndex + 1);
    } else {
      host = hostPort;
    }
    if (!isValidHost(host)) return false;
  }

  if (port !== undefined) {
    if (!/^[1-9]\d{0,4}$/.test(port)) return false;
    const parsed = Number(port);
    if (parsed < 1 || parsed > 65535) return false;
  }
  return true;
}

function isValidHost(host: string): boolean {
  if (host.length === 0) return false;
  // A single trailing dot is allowed for a fully qualified domain name.
  const name = host.endsWith('.') ? host.slice(0, -1) : host;
  if (name.length === 0 || name.length > 253) return false;
  // Hosts made only of digits and dots must be a valid IPv4 address.
  if (/^[0-9.]+$/.test(name)) return isIPv4(name);
  const labels = name.split('.');
  return labels.every(
    (label) =>
      label.length >= 1 &&
      label.length <= 63 &&
      /^[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?$/.test(label),
  );
}

function resolveTurnTtlSeconds(env: NodeJS.ProcessEnv): number {
  const raw = env.TURN_CREDENTIAL_TTL_SECONDS?.trim();
  if (!raw) return DEFAULT_TURN_CREDENTIAL_TTL_SECONDS;
  if (!/^\d+$/.test(raw)) {
    throw new Error('TURN_CREDENTIAL_TTL_SECONDS must be an integer number of seconds');
  }
  const parsed = Number(raw);
  if (
    !Number.isFinite(parsed) ||
    parsed < MIN_TURN_CREDENTIAL_TTL_SECONDS ||
    parsed > MAX_TURN_CREDENTIAL_TTL_SECONDS
  ) {
    throw new Error(
      `TURN_CREDENTIAL_TTL_SECONDS must be between ${MIN_TURN_CREDENTIAL_TTL_SECONDS} and ${MAX_TURN_CREDENTIAL_TTL_SECONDS}`,
    );
  }
  return parsed;
}

function resolveRingingTimeoutMs(env: NodeJS.ProcessEnv): number {
  const direct = env.CALL_RINGING_TIMEOUT_MS?.trim();
  if (direct) {
    const parsed = Number(direct);
    if (Number.isFinite(parsed) && parsed > 0) return Math.floor(parsed);
  }
  const seconds = env.CALL_RINGING_TIMEOUT_SECONDS?.trim();
  if (seconds) {
    const parsed = Number(seconds);
    if (Number.isFinite(parsed) && parsed > 0) return Math.floor(parsed * 1000);
  }
  return 40_000;
}

export function assertCallsEnabled(config: CallConfig): void {
  if (!config.enabled) {
    throw new ServiceUnavailableException('Calls are not enabled on this server');
  }
}
