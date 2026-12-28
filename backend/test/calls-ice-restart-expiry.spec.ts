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
    const first = service.beginIceRestart('callee', callId);
    // Callee begins a restart offer window.
    jest.advanceTimersByTime(10_001);
    // Preferred caller takes ownership.
    const taken = service.beginIceRestart('caller', callId);
    expect(taken.restartId).not.toBe(first.restartId);
    expect(taken.generation).toBeGreaterThan(first.generation);
  });

  it('a non-expired offer cannot be taken over prematurely', async () => {
    const { service } = createService();
    const callId = await activeCall(service);
    service.beginIceRestart('callee', callId);
    expect(() => service.beginIceRestart('caller', callId)).toThrow();
  });

  it('the former owner cannot submit signaling after takeover', async () => {
    const { service } = createService();
    const callId = await activeCall(service);
    const first = service.beginIceRestart('callee', callId);
    jest.advanceTimersByTime(10_001);
    const taken = service.beginIceRestart('caller', callId);
    expect(() =>
      service.submitIceRestartOffer('callee', callId, {
        restartId: first.restartId,
        generation: first.generation,
        sdpOffer: 'offer-old',
      }),
    ).toThrow();
    expect(() =>
      service.submitIceRestartAnswer('callee', callId, {
        restartId: taken.restartId,
        generation: taken.generation,
        sdpAnswer: 'answer',
      }),
    ).toThrow();
  });

  it('simultaneous takeover attempts cannot both succeed', async () => {
    const { service } = createService();
    const callId = await activeCall(service);
    service.beginIceRestart('callee', callId);
    jest.advanceTimersByTime(10_001);
    const first = service.beginIceRestart('caller', callId);
    expect(() => service.beginIceRestart('callee', callId)).toThrow();
    // Second grant attempt by another user after a live owner exists is rejected.
    const reread = service.beginIceRestart('caller', callId);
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
