import { CallsService } from '../src/calls/calls.service';
import { CallConfig } from '../src/calls/calls.config';
import { PrismaService } from '../src/prisma/prisma.service';
import { RealtimeService } from '../src/messaging/realtime.service';

function createService() {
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
  const config: CallConfig = {
    enabled: true,
    stunIceServers: [{ urls: ['stun:stun.example.org:3478'] }],
    turn: null,
    ringingTimeoutMs: 40000,
  };
  const service = new CallsService(prisma, realtime, config);
  return { service, realtime };
}

async function activeCall(service: CallsService) {
  const call = await service.startCall('caller', {
    conversationId: 'conv-1',
    kind: 'AUDIO',
    sdpOffer: 'offer-sdp',
  });
  service.answer('callee', call.id, { sdpAnswer: 'answer-sdp' });
  return call.id;
}

describe('ICE restart expiration and takeover (fake timers)', () => {
  beforeEach(() => jest.useFakeTimers());
  afterEach(() => jest.useRealTimers());

  it('an unanswered restart offer actually expires', async () => {
    const { service } = createService();
    const callId = await activeCall(service);
    const begin = service.beginIceRestart('caller', callId);
    service.submitIceRestartOffer('caller', callId, {
      restartId: begin.restartId,
      generation: begin.generation,
      sdpOffer: 'offer-sdp',
    });
    // Offer now pending answer; advance past answer timeout.
    jest.advanceTimersByTime(10_001);
    expect(() =>
      service.submitIceRestartAnswer('callee', callId, {
        restartId: begin.restartId,
        generation: begin.generation,
        sdpAnswer: 'answer-sdp',
      }),
    ).toThrow();
  });

  it('an expired offer can be taken over by the authorized participant', async () => {
    const { service } = createService();
    const callId = await activeCall(service);
    const first = service.beginIceRestart('caller', callId);
    // Caller begins a restart offer window.
    jest.advanceTimersByTime(10_001);
    // Authorized callee fallback takes ownership after expiry.
    const taken = service.beginIceRestart('callee', callId);
    expect(taken.restartId).not.toBe(first.restartId);
    expect(taken.generation).toBeGreaterThan(first.generation);
  });

  it('a non-expired offer cannot be taken over prematurely', async () => {
    const { service } = createService();
    const callId = await activeCall(service);
    service.beginIceRestart('caller', callId);
    expect(() => service.beginIceRestart('callee', callId)).toThrow();
  });

  it('the former owner cannot submit signaling after takeover', async () => {
    const { service } = createService();
    const callId = await activeCall(service);
    const first = service.beginIceRestart('caller', callId);
    jest.advanceTimersByTime(10_001);
    const taken = service.beginIceRestart('callee', callId);
    expect(() =>
      service.submitIceRestartOffer('caller', callId, {
        restartId: first.restartId,
        generation: first.generation,
        sdpOffer: 'offer-old',
      }),
    ).toThrow();
    expect(() =>
      service.submitIceRestartAnswer('caller', callId, {
        restartId: taken.restartId,
        generation: taken.generation,
        sdpAnswer: 'answer',
      }),
    ).toThrow();
  });

  it('simultaneous takeover attempts cannot both succeed', async () => {
    const { service } = createService();
    const callId = await activeCall(service);
    service.beginIceRestart('caller', callId);
    jest.advanceTimersByTime(10_001);
    const first = service.beginIceRestart('callee', callId);
    expect(() => service.beginIceRestart('caller', callId)).toThrow();
    // Second grant attempt by another user after a live owner exists is rejected.
    const reread = service.beginIceRestart('callee', callId);
    expect(reread.restartId).toBe(first.restartId);
  });

  it('expired answers are rejected', async () => {
    const { service } = createService();
    const callId = await activeCall(service);
    const begin = service.beginIceRestart('caller', callId);
    service.submitIceRestartOffer('caller', callId, {
      restartId: begin.restartId,
      generation: begin.generation,
      sdpOffer: 'offer-sdp',
    });
    jest.advanceTimersByTime(10_001);
    expect(() =>
      service.submitIceRestartAnswer('callee', callId, {
        restartId: begin.restartId,
        generation: begin.generation,
        sdpAnswer: 'answer-sdp',
      }),
    ).toThrow();
  });

  it('only the original caller can start a fresh restart', async () => {
    const { service } = createService();
    const callId = await activeCall(service);
    expect(() => service.beginIceRestart('callee', callId)).toThrow();
    const begin = service.beginIceRestart('caller', callId);
    expect(begin.restartId).toBeTruthy();
  });

  it('old restart ids and generations cannot be reused after a new grant', async () => {
    const { service } = createService();
    const callId = await activeCall(service);
    const first = service.beginIceRestart('caller', callId);
    service.submitIceRestartOffer('caller', callId, {
      restartId: first.restartId,
      generation: first.generation,
      sdpOffer: 'offer-sdp',
    });
    service.submitIceRestartAnswer('callee', callId, {
      restartId: first.restartId,
      generation: first.generation,
      sdpAnswer: 'answer-sdp',
    });
    const second = service.beginIceRestart('caller', callId);
    expect(second.restartId).not.toBe(first.restartId);
    expect(second.generation).toBeGreaterThan(first.generation);
    expect(() =>
      service.submitIceRestartOffer('caller', callId, {
        restartId: first.restartId,
        generation: first.generation,
        sdpOffer: 'offer-2',
      }),
    ).toThrow();
  });

  it('competing takeover requests grant exactly one new identity', async () => {
    const { service } = createService();
    const callId = await activeCall(service);
    service.beginIceRestart('caller', callId);
    jest.advanceTimersByTime(10_001);
    // Race two participants; only the first grant succeeds.
    let granted: { restartId: string; generation: number } | null = null;
    try {
      granted = service.beginIceRestart('callee', callId);
    } catch (_e) {
      granted = null;
    }
    expect(granted).not.toBeNull();
    // The losing participant cannot begin (sees a live restart).
    expect(() => service.beginIceRestart('caller', callId)).toThrow();
    // The losing participant cannot signal with the granted identity.
    expect(() =>
      service.submitIceRestartOffer('caller', callId, {
        restartId: granted!.restartId,
        generation: granted!.generation,
        sdpOffer: 'offer-loser',
      }),
    ).toThrow();
  });

  it('completed restart offers cannot be reused', async () => {
    const { service } = createService();
    const callId = await activeCall(service);
    const begin = service.beginIceRestart('caller', callId);
    service.submitIceRestartOffer('caller', callId, {
      restartId: begin.restartId,
      generation: begin.generation,
      sdpOffer: 'offer-sdp',
    });
    service.submitIceRestartAnswer('callee', callId, {
      restartId: begin.restartId,
      generation: begin.generation,
      sdpAnswer: 'answer-sdp',
    });
    expect(() =>
      service.submitIceRestartOffer('caller', callId, {
        restartId: begin.restartId,
        generation: begin.generation,
        sdpOffer: 'offer-2',
      }),
    ).toThrow();
  });
});
