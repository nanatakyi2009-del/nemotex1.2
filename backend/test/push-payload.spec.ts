import {
  buildFcmMessage,
  DEFAULT_CALL_PUSH_TTL_SECONDS,
  DEFAULT_PUSH_TTL_SECONDS,
  isUnregisteredFcmError,
  MESSAGE_CHANNEL_ID,
  ringingPushTtlSeconds,
} from '../src/push/push.service';

describe('FCM payload', () => {
  const base = {
    token: 'device-token-1',
    title: 'Ada',
    body: 'Hello',
    data: { type: 'message.new', conversationId: 'conv-1' },
  };

  it('uses the messages channel, conversation tag, collapse key and TTL', () => {
    const message = buildFcmMessage(base);

    expect(message.token).toBe('device-token-1');
    expect(message.notification).toEqual({ title: 'Ada', body: 'Hello' });
    expect(message.data).toEqual({ type: 'message.new', conversationId: 'conv-1' });
    expect(message.android).toEqual({
      priority: 'HIGH',
      ttl: `${DEFAULT_PUSH_TTL_SECONDS}s`,
      collapse_key: 'conversation-conv-1',
      notification: {
        channel_id: MESSAGE_CHANNEL_ID,
        tag: 'conversation-conv-1',
        visibility: 'PRIVATE',
      },
    });
  });

  it('honours a future call channel and explicit tag', () => {
    const message = buildFcmMessage({
      ...base,
      channelId: 'calls',
      tag: 'call-1',
      collapseKey: 'call-1',
      ttlSeconds: 60,
    });

    expect(message.android).toEqual({
      priority: 'HIGH',
      ttl: '60s',
      collapse_key: 'call-1',
      notification: { channel_id: 'calls', tag: 'call-1', visibility: 'PRIVATE' },
    });
  });

  it('omits tag and collapse key when there is no conversation', () => {
    const message = buildFcmMessage({
      token: 't',
      title: 'NEMOTEX',
      body: 'New message',
      data: { type: 'notice' },
    });

    expect(message.android).toEqual({
      priority: 'HIGH',
      ttl: `${DEFAULT_PUSH_TTL_SECONDS}s`,
      notification: { channel_id: 'messages', visibility: 'PRIVATE' },
    });
  });
});

describe('Ringing push TTL', () => {
  it('matches the default 40 second ringing timeout', () => {
    expect(ringingPushTtlSeconds(40_000)).toBe(40);
    expect(ringingPushTtlSeconds(40_000)).toBe(DEFAULT_CALL_PUSH_TTL_SECONDS);
  });

  it('rounds custom timeouts down so expiry never exceeds the ring time', () => {
    expect(ringingPushTtlSeconds(15_000)).toBe(15);
    expect(ringingPushTtlSeconds(12_500)).toBe(12);
    expect(ringingPushTtlSeconds(12_501)).toBe(12);
    expect(ringingPushTtlSeconds(1_000)).toBe(1);
    expect(ringingPushTtlSeconds(999)).toBe(0);
    expect(ringingPushTtlSeconds(500)).toBe(0);
    expect(ringingPushTtlSeconds(1)).toBe(0);
    expect(ringingPushTtlSeconds(0)).toBe(DEFAULT_CALL_PUSH_TTL_SECONDS);
    expect(ringingPushTtlSeconds(Number.NaN)).toBe(DEFAULT_CALL_PUSH_TTL_SECONDS);
  });

  it('uses the configured TTL in the FCM call message', () => {
    const message = buildFcmMessage({
      token: 't',
      title: 'Ada',
      body: 'Incoming voice call',
      data: { type: 'call.incoming', callId: 'call-1' },
      channelId: 'incoming_calls',
      tag: 'call-call-1',
      collapseKey: 'call-call-1',
      ttlSeconds: ringingPushTtlSeconds(15_000),
    });
    expect((message.android as { ttl: string }).ttl).toBe('15s');
  });
});

describe('Incoming call FCM message', () => {
  it('is data-only with high priority, call channel data and short TTL', () => {
    const message = buildFcmMessage({
      token: 't',
      title: 'Ada',
      body: 'Incoming voice call',
      data: {
        type: 'call.incoming',
        callId: 'call-1',
        conversationId: 'conv-1',
        kind: 'AUDIO',
        callerId: 'caller-1',
        callerDisplayName: 'Ada',
        channelId: 'incoming_calls',
      },
      channelId: 'incoming_calls',
      dataOnly: true,
      tag: 'call-call-1',
      collapseKey: 'call-call-1',
      ttlSeconds: ringingPushTtlSeconds(12_500),
    });

    expect(message.notification).toBeUndefined();
    expect(message.token).toBe('t');
    expect(message.data).toMatchObject({
      type: 'call.incoming',
      callId: 'call-1',
      channelId: 'incoming_calls',
    });
    expect(message.android).toEqual({
      priority: 'HIGH',
      ttl: '12s',
      collapse_key: 'call-call-1',
    });
    expect((message.android as Record<string, unknown>).notification).toBeUndefined();
  });

  it('keeps ordinary message FCM messages unchanged with a notification payload', () => {
    const message = buildFcmMessage({
      token: 't',
      title: 'Ada',
      body: 'Hello',
      data: { type: 'message.new', conversationId: 'conv-1' },
      channelId: 'messages',
      tag: 'conversation-conv-1',
      collapseKey: 'conversation-conv-1',
      ttlSeconds: DEFAULT_PUSH_TTL_SECONDS,
    });

    expect(message.notification).toEqual({ title: 'Ada', body: 'Hello' });
    expect(message.android).toEqual({
      priority: 'HIGH',
      ttl: `${DEFAULT_PUSH_TTL_SECONDS}s`,
      collapse_key: 'conversation-conv-1',
      notification: {
        channel_id: 'messages',
        tag: 'conversation-conv-1',
        visibility: 'PRIVATE',
      },
    });
  });
});

describe('FCM token error classification', () => {
  const detail = (errorCode: string, field?: string) =>
    JSON.stringify({
      error: {
        code: 400,
        message: 'Request contains an invalid argument.',
        status: 'INVALID_ARGUMENT',
        details: [
          {
            '@type': 'type.googleapis.com/google.firebase.fcm.v1.FcmError',
            errorCode,
            ...(field ? { fieldViolations: [{ field }] } : {}),
          },
        ],
      },
    });

  it('treats 404 and UNREGISTERED as an invalid token', () => {
    expect(isUnregisteredFcmError(404, '')).toBe(true);
    expect(isUnregisteredFcmError(404, JSON.stringify({ error: { status: 'NOT_FOUND' } }))).toBe(
      true,
    );
    expect(isUnregisteredFcmError(400, detail('UNREGISTERED'))).toBe(true);
  });

  it('treats a token field violation and invalid registration token text as invalid', () => {
    expect(isUnregisteredFcmError(400, detail('INVALID_ARGUMENT', 'message.token'))).toBe(true);
    expect(
      isUnregisteredFcmError(
        400,
        JSON.stringify({
          error: {
            code: 400,
            message: 'The registration token is not a valid FCM registration token',
            status: 'INVALID_ARGUMENT',
          },
        }),
      ),
    ).toBe(true);
  });

  it('does not delete tokens for payload errors or transient failures', () => {
    expect(isUnregisteredFcmError(400, detail('INVALID_ARGUMENT', 'message.data'))).toBe(false);
    expect(isUnregisteredFcmError(400, detail('INVALID_ARGUMENT'))).toBe(false);
    expect(isUnregisteredFcmError(400, 'INVALID_ARGUMENT')).toBe(false);
    expect(isUnregisteredFcmError(500, 'UNREGISTERED')).toBe(false);
    expect(isUnregisteredFcmError(503, 'internal error')).toBe(false);
    expect(isUnregisteredFcmError(403, JSON.stringify({ error: { status: 'PERMISSION_DENIED' } }))).toBe(
      false,
    );
  });
});
