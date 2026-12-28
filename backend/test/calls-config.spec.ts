import { ServiceUnavailableException } from '@nestjs/common';
import { createHmac } from 'node:crypto';
import {
  assertCallsEnabled,
  buildCallConfigView,
  createCallConfigFromEnv,
  createTurnCredentials,
  TurnConfig,
} from '../src/calls/calls.config';

const SECRET = '0123456789abcdef0123456789abcdef';
const USER_ID = '11111111-2222-3333-4444-555555555555';
const OTHER_USER_ID = 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee';
const NOW_MS = 1_800_000_000_000;

function expectedCredential(secret: string, username: string): string {
  return createHmac('sha1', secret).update(username).digest('base64');
}

describe('Call transport config', () => {
  it('turns calls off when no ICE server is configured', () => {
    const off = { enabled: false, stunIceServers: [], turn: null, ringingTimeoutMs: 40000 };
    expect(createCallConfigFromEnv({})).toEqual(off);
    expect(createCallConfigFromEnv({ CALL_ICE_SERVERS: '   ' })).toEqual(off);
    expect(() => assertCallsEnabled(createCallConfigFromEnv({}))).toThrow(
      ServiceUnavailableException,
    );
    expect(buildCallConfigView(createCallConfigFromEnv({}), USER_ID, NOW_MS)).toEqual({
      enabled: false,
      iceServers: [],
      ringingTimeoutMs: 40000,
      turnCredentialExpiresAt: null,
    });
  });

  it('parses STUN-only servers from CALL_ICE_SERVERS', () => {
    const config = createCallConfigFromEnv({
      CALL_ICE_SERVERS: JSON.stringify([
        { urls: 'stun:stun.example.org:3478' },
        { urls: ['stun:stun2.example.org:3478', 'stuns:stun.example.org:5349'] },
      ]),
    });
    expect(config).toEqual({
      enabled: true,
      stunIceServers: [
        { urls: ['stun:stun.example.org:3478'] },
        { urls: ['stun:stun2.example.org:3478', 'stuns:stun.example.org:5349'] },
      ],
      turn: null,
      ringingTimeoutMs: 40000,
    });
    expect(() => assertCallsEnabled(config)).not.toThrow();
    expect(buildCallConfigView(config, USER_ID, NOW_MS)).toEqual({
      enabled: true,
      iceServers: [
        { urls: ['stun:stun.example.org:3478'] },
        { urls: ['stun:stun2.example.org:3478', 'stuns:stun.example.org:5349'] },
      ],
      ringingTimeoutMs: 40000,
      turnCredentialExpiresAt: null,
    });
  });

  it('parses CALL_STUN_URLS and removes duplicates', () => {
    const config = createCallConfigFromEnv({
      CALL_STUN_URLS: 'stun:stun.example.org:3478, stuns:stun.example.org:5349, stun:stun.example.org:3478',
    });
    expect(config.enabled).toBe(true);
    expect(config.turn).toBeNull();
    expect(config.stunIceServers).toEqual([
      { urls: ['stun:stun.example.org:3478', 'stuns:stun.example.org:5349'] },
    ]);
  });

  it('rejects static TURN URLs and credentials in CALL_ICE_SERVERS', () => {
    expect(() =>
      createCallConfigFromEnv({
        CALL_ICE_SERVERS: JSON.stringify([{ urls: 'turn:turn.example.org:3478' }]),
      }),
    ).toThrow('must contain STUN URLs only');
    expect(() =>
      createCallConfigFromEnv({
        CALL_ICE_SERVERS: JSON.stringify([
          { urls: 'stun:stun.example.org:3478' },
          { urls: 'turns:turn.example.org:5349', username: 'u', credential: 'p' },
        ]),
      }),
    ).toThrow('must not contain username or credential');
    expect(() =>
      createCallConfigFromEnv({
        CALL_ICE_SERVERS: JSON.stringify([
          { urls: 'stun:stun.example.org:3478', credential: 'p' },
        ]),
      }),
    ).toThrow('must not contain username or credential');
  });

  it('rejects invalid ICE server settings', () => {
    expect(() => createCallConfigFromEnv({ CALL_ICE_SERVERS: 'not json' })).toThrow(
      'CALL_ICE_SERVERS must be valid JSON',
    );
    expect(() => createCallConfigFromEnv({ CALL_ICE_SERVERS: '[]' })).toThrow(
      'non-empty JSON array',
    );
    expect(() => createCallConfigFromEnv({ CALL_ICE_SERVERS: '["stun:x"]' })).toThrow(
      'must be an object',
    );
    expect(() => createCallConfigFromEnv({ CALL_ICE_SERVERS: '[{"urls":[]}]' })).toThrow(
      'urls is required',
    );
    expect(() => createCallConfigFromEnv({ CALL_ICE_SERVERS: '[{"username":"u"}]' })).toThrow(
      'must not contain username or credential',
    );
    expect(() => createCallConfigFromEnv({ CALL_STUN_URLS: 'http://example.org' })).toThrow(
      'stun/stuns URLs only',
    );
    expect(() => createCallConfigFromEnv({ CALL_STUN_URLS: 'stun:a,,' })).toThrow('empty entry');
    expect(() => createCallConfigFromEnv({ TURN_URLS: 'stun:turn.example.org:3478' })).toThrow(
      'turn/turns URLs only',
    );
    expect(() => createCallConfigFromEnv({ TURN_URLS: 'turn:user:pass@turn.example.org:3478' })).toThrow(
      'turn/turns URLs only',
    );
  });

  it('accepts valid STUN/TURN URI formats', () => {
    const valid = [
      'stun:stun.example.org',
      'stun:stun.example.org:3478',
      'stuns:stun.example.org:5349',
      'stun:192.0.2.10:3478',
      'stun:[2001:db8::1]:3478',
      'stuns:[2001:db8::1]',
      'stun:stun.example.org:3478?transport=udp',
      'stun:stun.example.org:3478?transport=tcp',
      'turn:turn.example.org:3478?transport=udp',
      'turns:turn.example.org:5349?transport=tcp',
      'TURN:TURN.EXAMPLE.ORG:3478?Transport=UDP',
      'turn:turn.example.org.',
    ];
    for (const url of valid) {
      const config = createCallConfigFromEnv({
        CALL_STUN_URLS: url.startsWith('stun') ? url : undefined,
        TURN_URLS: /^turns?:/i.test(url) ? url : undefined,
        TURN_SHARED_SECRET: /^turns?:/i.test(url) ? SECRET : undefined,
      });
      expect(config.enabled).toBe(true);
    }
  });

  it('rejects malformed STUN/TURN URIs', () => {
    const invalidStun = [
      'stun:',
      'stun::3478',
      'stun:stun.example.org:',
      'stun:stun.example.org:0',
      'stun:stun.example.org:65536',
      'stun:stun.example.org:abc',
      'stun:stun.example.org:-1',
      'stun:stun.example.org:03478',
      'stun:stun..example.org',
      'stun:-stun.example.org',
      'stun:stun-.example.org',
      'stun:999.1.1.1:3478',
      'stun:2001:db8::1',
      'stun:[2001:db8::1',
      'stun:[2001:db8::1]:3478x',
      'stun:[2001:db8::1]extra',
      'stun:[gggg::1]:3478',
      'stun://stun.example.org:3478',
      'stun:stun.example.org:3478/path',
      'stun:stun.example.org:3478#frag',
      'stun:user@stun.example.org:3478',
      'stun:stun.example.org:3478?transport=sctp',
      'stun:stun.example.org:3478?transport=udp&x=1',
      'stun:stun.example.org:3478?',
      'stun:stun.example.org?transport=udp?x=1',
    ];
    for (const url of invalidStun) {
      expect(() => createCallConfigFromEnv({ CALL_STUN_URLS: url })).toThrow(
        'stun/stuns URLs only',
      );
    }

    const invalidTurn = [
      'turn:',
      'turn:turn.example.org:70000',
      'turn:turn.example.org:abc',
      'turn:turn..example.org:3478',
      'turn:[2001:db8::1',
      'turn:2001:db8::1:3478',
      'turn:turn.example.org:3478/path',
      'turn:turn.example.org:3478#frag',
      'turn:user:pass@turn.example.org:3478',
      'turn:turn.example.org:3478?transport=quic',
      'turn:turn.example.org:3478?transport=tcp&transport=udp',
    ];
    for (const url of invalidTurn) {
      expect(() =>
        createCallConfigFromEnv({ TURN_URLS: url, TURN_SHARED_SECRET: SECRET }),
      ).toThrow('turn/turns URLs only');
    }
  });

  it('rejects malformed entries in CALL_ICE_SERVERS urls arrays', () => {
    const malformed = [
      ['stun:valid.example.org', 123],
      ['stun:valid.example.org', null],
      ['stun:valid.example.org', ''],
      ['stun:valid.example.org', {}],
      ['stun:valid.example.org', ['nested']],
    ];
    for (const urls of malformed) {
      expect(() =>
        createCallConfigFromEnv({
          CALL_ICE_SERVERS: JSON.stringify([{ urls }]),
        }),
      ).toThrow('urls is required');
    }
    // A non-array, non-string urls value is also rejected.
    expect(() =>
      createCallConfigFromEnv({
        CALL_ICE_SERVERS: JSON.stringify([{ urls: 123 }]),
      }),
    ).toThrow('urls is required');
  });

  it('preserves valid single-string and string-array urls', () => {
    const single = createCallConfigFromEnv({
      CALL_ICE_SERVERS: JSON.stringify([{ urls: 'stun:valid.example.org:3478' }]),
    });
    expect(single.stunIceServers).toEqual([
      { urls: ['stun:valid.example.org:3478'] },
    ]);
    const array = createCallConfigFromEnv({
      CALL_ICE_SERVERS: JSON.stringify([
        { urls: ['stun:a.example.org:3478', 'stun:b.example.org:3478'] },
      ]),
    });
    expect(array.stunIceServers).toEqual([
      { urls: ['stun:a.example.org:3478', 'stun:b.example.org:3478'] },
    ]);
  });

  it('requires a long server-only shared secret when TURN is configured', () => {
    expect(() =>
      createCallConfigFromEnv({ TURN_URLS: 'turn:turn.example.org:3478' }),
    ).toThrow('TURN_SHARED_SECRET is required');
    expect(() =>
      createCallConfigFromEnv({
        TURN_URLS: 'turn:turn.example.org:3478',
        TURN_SHARED_SECRET: 'too-short',
      }),
    ).toThrow('at least 32 characters');
    expect(() =>
      createCallConfigFromEnv({ TURN_SHARED_SECRET: SECRET }),
    ).toThrow('TURN_URLS is required');
    expect(() =>
      createCallConfigFromEnv({
        TURN_URLS: 'turn:turn.example.org:3478',
        TURN_SHARED_SECRET: SECRET,
        TURN_CREDENTIAL_TTL_SECONDS: 'not-a-number',
      }),
    ).toThrow('integer number of seconds');
    expect(() =>
      createCallConfigFromEnv({
        TURN_URLS: 'turn:turn.example.org:3478',
        TURN_SHARED_SECRET: SECRET,
        TURN_CREDENTIAL_TTL_SECONDS: '59',
      }),
    ).toThrow('between 60 and 86400');
    expect(() =>
      createCallConfigFromEnv({
        TURN_URLS: 'turn:turn.example.org:3478',
        TURN_SHARED_SECRET: SECRET,
        TURN_CREDENTIAL_TTL_SECONDS: '86401',
      }),
    ).toThrow('between 60 and 86400');
  });

  it('enables calls with TURN only and parses transport URLs', () => {
    const config = createCallConfigFromEnv({
      TURN_URLS: 'turn:turn.example.org:3478?transport=udp, turns:turn.example.org:5349?transport=tcp',
      TURN_SHARED_SECRET: SECRET,
    });
    expect(config.enabled).toBe(true);
    expect(config.stunIceServers).toEqual([]);
    expect(config.turn).toEqual({
      urls: [
        'turn:turn.example.org:3478?transport=udp',
        'turns:turn.example.org:5349?transport=tcp',
      ],
      sharedSecret: SECRET,
      credentialTtlSeconds: 3600,
    });
  });

  it('generates time-limited TURN credentials bound to one user', () => {
    const turn: TurnConfig = {
      urls: ['turn:turn.example.org:3478'],
      sharedSecret: SECRET,
      credentialTtlSeconds: 600,
    };
    const expiresAtSeconds = Math.floor(NOW_MS / 1000) + 600;
    const username = `${expiresAtSeconds}:${USER_ID}`;
    const credentials = createTurnCredentials(turn, USER_ID, NOW_MS);
    expect(credentials).toEqual({
      username,
      credential: expectedCredential(SECRET, username),
      expiresAt: new Date(expiresAtSeconds * 1000).toISOString(),
    });

    const other = createTurnCredentials(turn, OTHER_USER_ID, NOW_MS);
    expect(other.username).toBe(`${expiresAtSeconds}:${OTHER_USER_ID}`);
    expect(other.username).not.toBe(credentials.username);
    expect(other.credential).toBe(expectedCredential(SECRET, other.username));
    expect(other.credential).not.toBe(credentials.credential);
  });

  it('returns STUN plus per-user TURN credentials without the shared secret', () => {
    const config = createCallConfigFromEnv({
      CALL_ICE_SERVERS: JSON.stringify([{ urls: 'stun:stun.example.org:3478' }]),
      TURN_URLS: 'turn:turn.example.org:3478,turns:turn.example.org:5349',
      TURN_SHARED_SECRET: SECRET,
      TURN_CREDENTIAL_TTL_SECONDS: '900',
    });
    const view = buildCallConfigView(config, USER_ID, NOW_MS);
    const expiresAtSeconds = Math.floor(NOW_MS / 1000) + 900;
    const username = `${expiresAtSeconds}:${USER_ID}`;
    expect(view).toEqual({
      enabled: true,
      iceServers: [
        { urls: ['stun:stun.example.org:3478'] },
        {
          urls: ['turn:turn.example.org:3478', 'turns:turn.example.org:5349'],
          username,
          credential: expectedCredential(SECRET, username),
        },
      ],
      ringingTimeoutMs: 40000,
      turnCredentialExpiresAt: new Date(expiresAtSeconds * 1000).toISOString(),
    });
    expect(JSON.stringify(view)).not.toContain(SECRET);
  });

  it('rejects a user id that could break the TURN username format', () => {
    const turn: TurnConfig = {
      urls: ['turn:turn.example.org:3478'],
      sharedSecret: SECRET,
      credentialTtlSeconds: 600,
    };
    expect(() => createTurnCredentials(turn, 'user:extra', NOW_MS)).toThrow('Invalid TURN user id');
    expect(() => createTurnCredentials(turn, '', NOW_MS)).toThrow('Invalid TURN user id');
  });
});
