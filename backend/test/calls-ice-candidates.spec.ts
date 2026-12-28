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
          { userId: 'caller', user: { id: 'caller', username: 'ada', profile: { displayName: 'Ada', avatarUrl: null } } },
          { userId: 'callee', user: { id: 'callee', username: 'bob', profile: { displayName: 'Bob', avatarUrl: null } } },
        ],
      }),
    },
  } as unknown as PrismaService;
  const realtime = { emitToUsers: jest.fn(), connectedDeviceIds: () => [] } as unknown as RealtimeService;
  const config: CallConfig = { enabled: true, stunIceServers: [{ urls: ['stun:stun.example.org:3478'] }], turn: null, ringingTimeoutMs: 40000 };
  return { service: new CallsService(prisma, realtime, config), realtime };
}

async function activeCall(service: CallsService) {
  const call = await service.startCall('caller', { conversationId: 'conv-1', kind: 'AUDIO', sdpOffer: 'offer-sdp' });
  service.answer('callee', call.id, { sdpAnswer: 'answer-sdp' });
  return call.id;
}

describe('ICE candidate generation handling (backend)', () => {
  it('associates candidates with correct call and restart generation', async () => {
    const { service, realtime } = createService();
    const callId = await activeCall(service);
    const begin = service.beginIceRestart('caller', callId);
    service.submitIceRestartOffer('caller', callId, { restartId: begin.restartId, generation: begin.generation, sdpOffer: 'offer' });
    service.relayIce('caller', callId, { candidate: 'cand', restartId: begin.restartId, generation: begin.generation });
    const emitted = (realtime.emitToUsers as jest.Mock).mock.calls.find((c) => (c[1] as any).type === 'call.ice');
    expect((emitted![1] as any).restartId).toBe(begin.restartId);
    expect((emitted![1] as any).generation).toBe(begin.generation);
  });

  it('rejects wrong-generation candidates during active restart', async () => {
    const { service } = createService();
    const callId = await activeCall(service);
    const begin = service.beginIceRestart('caller', callId);
    service.submitIceRestartOffer('caller', callId, { restartId: begin.restartId, generation: begin.generation, sdpOffer: 'offer' });
    expect(() => service.relayIce('caller', callId, { candidate: 'cand', restartId: begin.restartId, generation: begin.generation + 1 })).toThrow();
  });

  it('rejects stale restart id candidates', async () => {
    const { service } = createService();
    const callId = await activeCall(service);
    const begin = service.beginIceRestart('caller', callId);
    service.submitIceRestartOffer('caller', callId, { restartId: begin.restartId, generation: begin.generation, sdpOffer: 'offer' });
    expect(() => service.relayIce('caller', callId, { candidate: 'cand', restartId: '00000000-0000-0000-0000-000000000000', generation: begin.generation })).toThrow();
  });

  it('allows untagged candidates outside restart', async () => {
    const { service } = createService();
    const callId = await activeCall(service);
    expect(() => service.relayIce('caller', callId, { candidate: 'cand' })).not.toThrow();
  });

  it('discards candidates for superseded restart generation', async () => {
    const { service } = createService();
    const callId = await activeCall(service);
    const first = service.beginIceRestart('caller', callId);
    service.submitIceRestartOffer('caller', callId, { restartId: first.restartId, generation: first.generation, sdpOffer: 'offer' });
    service.submitIceRestartAnswer('callee', callId, { restartId: first.restartId, generation: first.generation, sdpAnswer: 'answer' });
    const second = service.beginIceRestart('caller', callId);
    // Candidate tagged with old generation rejected.
    expect(() => service.relayIce('caller', callId, { candidate: 'cand', restartId: first.restartId, generation: first.generation })).toThrow();
    expect(() => service.relayIce('caller', callId, { candidate: 'cand', restartId: second.restartId, generation: second.generation })).not.toThrow();
  });
});
