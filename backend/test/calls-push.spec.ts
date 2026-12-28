import { CallsService } from '../src/calls/calls.service';
import { CallConfig } from '../src/calls/calls.config';
import { PrismaService } from '../src/prisma/prisma.service';
import { RealtimeService } from '../src/messaging/realtime.service';
import { PushMessage, PushService, ringingPushTtlSeconds } from '../src/push/push.service';

interface CapturedPush {
  callId: string;
  ttlSeconds?: number;
}

function createService(ringingTimeoutMs: number) {
  const captured: CapturedPush[] = [];
  const prisma = {
    conversation: {
      findUnique: async () => ({
        id: 'conv-1',
        type: 'DIRECT',
        participants: [
          {
            userId: 'caller',
            user: { id: 'caller', username: 'ada', profile: { displayName: 'Ada', avatarUrl: null } },
          },
          {
            userId: 'callee',
            user: { id: 'callee', username: 'bob', profile: { displayName: 'Bob', avatarUrl: null } },
          },
        ],
      }),
    },
  } as unknown as PrismaService;
  const realtime = {
    emitToUsers: jest.fn(),
    connectedDeviceIds: () => [],
  } as unknown as RealtimeService;
  const push = {
    notifyIncomingCall: jest.fn(async (input: CapturedPush) => {
      captured.push(input);
      return 0;
    }),
  } as unknown as PushService;
  const config: CallConfig = {
    enabled: true,
    stunIceServers: [{ urls: ['stun:stun.example.org:3478'] }],
    turn: null,
    ringingTimeoutMs,
  };
  return { service: new CallsService(prisma, realtime, config, push), captured };
}

describe('Incoming call push TTL', () => {
  it('uses 40 seconds for the default ringing timeout', async () => {
    const { service, captured } = createService(40_000);
    const call = await service.startCall('caller', {
      conversationId: 'conv-1',
      kind: 'AUDIO',
      sdpOffer: 'offer-sdp',
    });
    expect(captured).toHaveLength(1);
    expect(captured[0]).toMatchObject({ callId: call.id, ttlSeconds: 40 });
    service.end('caller', call.id);
  });

  it('matches a custom ringing timeout in whole seconds', async () => {
    const { service, captured } = createService(12_500);
    const call = await service.startCall('caller', {
      conversationId: 'conv-1',
      kind: 'VIDEO',
      sdpOffer: 'offer-sdp',
    });
    expect(captured).toHaveLength(1);
    expect(captured[0]).toMatchObject({ callId: call.id, ttlSeconds: 12 });
    service.end('caller', call.id);
  });
});

describe('Incoming call FCM transport input', () => {
  it('sends a data-only high-priority call message with channel data and short TTL', async () => {
    const sent: PushMessage[] = [];
    const prisma = {
      pushToken: {
        findMany: async () => [{ token: 'device-token-1', deviceId: 'device-1' }],
        deleteMany: async () => undefined,
      },
      notificationSetting: {
        findMany: async () => [],
      },
    } as unknown as PrismaService;
    const transport = {
      send: async (message: PushMessage) => {
        sent.push(message);
        return { token: message.token, ok: true, unregistered: false };
      },
    };
    const push = new PushService(prisma, transport);

    await push.notifyIncomingCall({
      callerId: 'caller',
      callerName: 'Ada',
      callerUsername: 'ada',
      recipientUserId: 'callee',
      callId: 'call-1',
      conversationId: 'conv-1',
      kind: 'AUDIO',
      ttlSeconds: ringingPushTtlSeconds(12_500),
    });

    expect(sent).toHaveLength(1);
    expect(sent[0]).toMatchObject({
      channelId: 'incoming_calls',
      dataOnly: true,
      ttlSeconds: 12,
      data: {
        type: 'call.incoming',
        callId: 'call-1',
        channelId: 'incoming_calls',
      },
    });
  });
});
