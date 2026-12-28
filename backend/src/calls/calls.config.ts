import { ServiceUnavailableException } from '@nestjs/common';

export interface IceServer {
  urls: string[];
  username?: string;
  credential?: string;
}

export interface CallConfig {
  enabled: boolean;
  iceServers: IceServer[];
  /** How long a ringing call waits before it is marked missed. */
  ringingTimeoutMs: number;
}

export const CALL_CONFIG = Symbol('CALL_CONFIG');

/**
 * Reads the WebRTC transport settings from `CALL_ICE_SERVERS`: a JSON array of
 * ICE server objects such as
 * `[{"urls":"stun:stun.example.org:3478"},{"urls":"turn:turn.example.org:3478","username":"u","credential":"p"}]`.
 * When the variable is unset or empty, calls are off.
 */
export function createCallConfigFromEnv(env: NodeJS.ProcessEnv = process.env): CallConfig {
  const timeoutMs = resolveRingingTimeoutMs(env);
  const raw = env.CALL_ICE_SERVERS?.trim();
  if (!raw) return { enabled: false, iceServers: [], ringingTimeoutMs: timeoutMs };
  let parsed: unknown;
  try {
    parsed = JSON.parse(raw);
  } catch {
    throw new Error('CALL_ICE_SERVERS must be valid JSON');
  }
  if (!Array.isArray(parsed) || parsed.length === 0) {
    throw new Error('CALL_ICE_SERVERS must be a non-empty JSON array');
  }
  const iceServers: IceServer[] = parsed.map((item, index) => {
    if (typeof item !== 'object' || item === null) {
      throw new Error(`CALL_ICE_SERVERS[${index}] must be an object`);
    }
    const record = item as Record<string, unknown>;
    const rawUrls = record.urls;
    const urls = (Array.isArray(rawUrls) ? rawUrls : [rawUrls]).filter(
      (url): url is string => typeof url === 'string' && url.trim().length > 0,
    );
    if (urls.length === 0) {
      throw new Error(`CALL_ICE_SERVERS[${index}].urls is required`);
    }
    const server: IceServer = { urls: urls.map((url) => url.trim()) };
    if (typeof record.username === 'string' && record.username.length > 0) {
      server.username = record.username;
    }
    if (typeof record.credential === 'string' && record.credential.length > 0) {
      server.credential = record.credential;
    }
    return server;
  });
  return { enabled: true, iceServers, ringingTimeoutMs: timeoutMs };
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
