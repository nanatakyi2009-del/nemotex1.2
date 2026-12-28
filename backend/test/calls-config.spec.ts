import { ServiceUnavailableException } from '@nestjs/common';
import {
  assertCallsEnabled,
  createCallConfigFromEnv,
} from '../src/calls/calls.config';

describe('Call transport config', () => {
  it('turns calls off when CALL_ICE_SERVERS is not set', () => {
    expect(createCallConfigFromEnv({})).toEqual({ enabled: false, iceServers: [], ringingTimeoutMs: 40000 });
    expect(createCallConfigFromEnv({ CALL_ICE_SERVERS: '   ' })).toEqual({
      enabled: false,
      iceServers: [],
      ringingTimeoutMs: 40000,
    });
    expect(() => assertCallsEnabled(createCallConfigFromEnv({}))).toThrow(
      ServiceUnavailableException,
    );
  });

  it('parses STUN and TURN servers and keeps credentials', () => {
    const config = createCallConfigFromEnv({
      CALL_ICE_SERVERS: JSON.stringify([
        { urls: 'stun:stun.example.org:3478' },
        {
          urls: ['turn:turn.example.org:3478', 'turns:turn.example.org:5349'],
          username: 'nemotex',
          credential: 'secret',
        },
      ]),
    });
    expect(config).toEqual({
      enabled: true,
      iceServers: [
        { urls: ['stun:stun.example.org:3478'] },
        {
          urls: ['turn:turn.example.org:3478', 'turns:turn.example.org:5349'],
          username: 'nemotex',
          credential: 'secret',
        },
      ],
      ringingTimeoutMs: 40000,
    });
    expect(() => assertCallsEnabled(config)).not.toThrow();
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
    expect(() => createCallConfigFromEnv({ CALL_ICE_SERVERS: '[{"username":"u"}]' })).toThrow(
      'urls is required',
    );
  });
});
