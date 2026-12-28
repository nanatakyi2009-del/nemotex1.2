import { INestApplication, ValidationPipe } from '@nestjs/common';
import { createHmac } from 'node:crypto';
import { Test } from '@nestjs/testing';
import { AddressInfo } from 'node:net';
import request from 'supertest';
import WebSocket from 'ws';
import { AppModule } from '../src/app.module';
import { CALL_CONFIG } from '../src/calls/calls.config';
import { PrismaService } from '../src/prisma/prisma.service';
import { RunningTestDb, startTestDb } from './embedded-db';

interface AuthBody {
  user: { id: string; username: string; profile: { displayName: string } };
  tokens: { accessToken: string; refreshToken: string };
}

interface CallBody {
  id: string;
  conversationId: string;
  kind: string;
  status: string;
  callerId: string;
  calleeId: string;
  answeredAt: string | null;
  endedAt: string | null;
}

const PASSWORD = 'correct-horse-9';
const STUN_URL = 'stun:stun.example.org:3478';
const TURN_URLS = ['turn:turn.example.org:3478', 'turns:turn.example.org:5349'];
const TURN_SECRET = 'e2e-turn-shared-secret-0123456789abcdef';
const CALL_TRANSPORT = {
  enabled: true,
  stunIceServers: [{ urls: [STUN_URL] }],
  turn: { urls: TURN_URLS, sharedSecret: TURN_SECRET, credentialTtlSeconds: 3600 },
  ringingTimeoutMs: 40000,
};
const CALLS_OFF = { enabled: false, stunIceServers: [], turn: null, ringingTimeoutMs: 40000 };

interface TurnIceServer {
  urls: string[];
  username?: string;
  credential?: string;
}

function connectSocket(url: string, token: string): Promise<WebSocket> {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(url, { headers: { Authorization: `Bearer ${token}` } });
    ws.once('open', () => resolve(ws));
    ws.once('error', (error) => reject(error));
  });
}

function nextEvent(
  ws: WebSocket,
  predicate: (event: Record<string, unknown>) => boolean,
  timeoutMs = 5000,
): Promise<Record<string, unknown>> {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => {
      ws.off('message', onMessage);
      reject(new Error('Timed out waiting for WebSocket event'));
    }, timeoutMs);
    const onMessage = (data: WebSocket.RawData) => {
      let event: Record<string, unknown>;
      try {
        event = JSON.parse(data.toString()) as Record<string, unknown>;
      } catch {
        return;
      }
      if (predicate(event)) {
        clearTimeout(timer);
        ws.off('message', onMessage);
        resolve(event);
      }
    };
    ws.on('message', onMessage);
  });
}

describe('Phase 5c: call signaling (e2e)', () => {
  let db: RunningTestDb;
  let app: INestApplication;
  let prisma: PrismaService;
  let wsUrl: string;
  const sockets: WebSocket[] = [];

  beforeAll(async () => {
    db = await startTestDb();
    const moduleRef = await Test.createTestingModule({ imports: [AppModule] })
      .overrideProvider(CALL_CONFIG)
      .useValue(CALL_TRANSPORT)
      .compile();
    app = moduleRef.createNestApplication();
    app.setGlobalPrefix('v1');
    app.useGlobalPipes(
      new ValidationPipe({ whitelist: true, forbidNonWhitelisted: true, transform: true }),
    );
    await app.listen(0, '127.0.0.1');
    const port = (app.getHttpServer().address() as AddressInfo).port;
    wsUrl = `ws://127.0.0.1:${port}/v1/ws`;
    prisma = app.get(PrismaService);
  });

  afterAll(async () => {
    for (const ws of sockets) ws.close();
    await app?.close();
    await db?.stop();
  });

  beforeEach(async () => {
    await prisma.mediaAttachment.deleteMany();
    await prisma.message.deleteMany();
    await prisma.conversationParticipant.deleteMany();
    await prisma.conversation.deleteMany();
    await prisma.emailToken.deleteMany();
    await prisma.pushToken.deleteMany();
    await prisma.session.deleteMany();
    await prisma.device.deleteMany();
    await prisma.profile.deleteMany();
    await prisma.user.deleteMany();
  });

  afterEach(() => {
    for (const ws of sockets.splice(0)) ws.terminate();
  });

  const register = async (username: string): Promise<AuthBody> => {
    const res = await request(app.getHttpServer())
      .post('/v1/auth/register')
      .send({
        email: `${username}@example.com`,
        username,
        displayName: username,
        password: PASSWORD,
        device: { name: 'Test device', platform: 'ANDROID' },
      })
      .expect(201);
    return res.body as AuthBody;
  };

  const auth = (body: AuthBody) => `Bearer ${body.tokens.accessToken}`;

  const openDirect = async (a: AuthBody, b: AuthBody): Promise<string> => {
    const res = await request(app.getHttpServer())
      .post('/v1/conversations')
      .set('Authorization', auth(a))
      .send({ username: b.user.username })
      .expect(201);
    return res.body.id as string;
  };

  it('returns ICE servers and runs a full call: invite, answer, ICE, end', async () => {
    const ada = await register('ada_lovelace');
    const bob = await register('bob_builder');
    const carol = await register('carol_singer');
    const conversationId = await openDirect(ada, bob);

    await request(app.getHttpServer()).get('/v1/calls/config').expect(401);
    const config = await request(app.getHttpServer())
      .get('/v1/calls/config')
      .set('Authorization', auth(ada))
      .expect(200);
    const configBody = config.body as {
      enabled: boolean;
      ringingTimeoutMs: number;
      turnCredentialExpiresAt: string | null;
      iceServers: TurnIceServer[];
    };
    expect(configBody.enabled).toBe(true);
    expect(configBody.ringingTimeoutMs).toBe(40000);
    expect(configBody.iceServers).toMatchObject([
      { urls: [STUN_URL] },
      { urls: TURN_URLS },
    ]);
    const turn = configBody.iceServers[1];
    const expirySeconds = Number(turn.username?.split(':')[0]);
    expect(Number.isInteger(expirySeconds)).toBe(true);
    expect(turn.username).toBe(`${expirySeconds}:${ada.user.id}`);
    expect(turn.credential).toBe(
      createHmac('sha1', TURN_SECRET).update(turn.username!).digest('base64'),
    );
    expect(expirySeconds).toBeGreaterThan(Math.floor(Date.now() / 1000));
    expect(configBody.turnCredentialExpiresAt).toBe(
      new Date(expirySeconds * 1000).toISOString(),
    );
    expect(JSON.stringify(config.body)).not.toContain(TURN_SECRET);

    // The same TURN server gives Bob a credential bound to Bob only.
    const bobConfig = await request(app.getHttpServer())
      .get('/v1/calls/config')
      .set('Authorization', auth(bob))
      .expect(200);
    const bobTurn = (bobConfig.body as { iceServers: TurnIceServer[] }).iceServers[1];
    const bobExpirySeconds = Number(bobTurn.username?.split(':')[0]);
    expect(Number.isInteger(bobExpirySeconds)).toBe(true);
    expect(bobTurn.username).toBe(`${bobExpirySeconds}:${bob.user.id}`);
    expect(bobTurn.credential).toBe(
      createHmac('sha1', TURN_SECRET).update(bobTurn.username!).digest('base64'),
    );
    expect(bobTurn.credential).not.toBe(turn.credential);
    expect(JSON.stringify(bobConfig.body)).not.toContain(TURN_SECRET);

    const bobWs = await connectSocket(wsUrl, bob.tokens.accessToken);
    const adaWs = await connectSocket(wsUrl, ada.tokens.accessToken);
    sockets.push(bobWs, adaWs);

    // Bob receives call.incoming when Ada calls.
    const incoming = nextEvent(bobWs, (e) => e.type === 'call.incoming');
    const started = await request(app.getHttpServer())
      .post('/v1/calls')
      .set('Authorization', auth(ada))
      .send({ conversationId, kind: 'VIDEO', sdpOffer: 'offer-sdp' })
      .expect(201);
    const call = started.body as CallBody;
    expect(call).toMatchObject({
      conversationId,
      kind: 'VIDEO',
      status: 'RINGING',
      callerId: ada.user.id,
      calleeId: bob.user.id,
      answeredAt: null,
      endedAt: null,
    });
    const incomingEvent = await incoming;
    expect(incomingEvent).toMatchObject({
      type: 'call.incoming',
      callId: call.id,
      conversationId,
      kind: 'VIDEO',
      sdpOffer: 'offer-sdp',
      from: {
        id: ada.user.id,
        username: 'ada_lovelace',
        displayName: 'ada_lovelace',
      },
    });

    // Only participants can read the call; Carol gets 404.
    await request(app.getHttpServer())
      .get(`/v1/calls/${call.id}`)
      .set('Authorization', auth(carol))
      .expect(404);
    await request(app.getHttpServer())
      .post(`/v1/calls/${call.id}/answer`)
      .set('Authorization', auth(carol))
      .send({ sdpAnswer: 'hijack' })
      .expect(404);
    const ringing = await request(app.getHttpServer())
      .get(`/v1/calls/${call.id}`)
      .set('Authorization', auth(bob))
      .expect(200);
    expect(ringing.body).toMatchObject({
      id: call.id,
      status: 'RINGING',
      sdpOffer: 'offer-sdp',
      ringingTimeoutMs: 40000,
      caller: {
        id: ada.user.id,
        username: 'ada_lovelace',
        displayName: 'ada_lovelace',
        avatarUrl: null,
      },
    });

    // The caller cannot answer or decline their own call.
    await request(app.getHttpServer())
      .post(`/v1/calls/${call.id}/answer`)
      .set('Authorization', auth(ada))
      .send({ sdpAnswer: 'wrong-side' })
      .expect(403);
    await request(app.getHttpServer())
      .post(`/v1/calls/${call.id}/decline`)
      .set('Authorization', auth(ada))
      .expect(403);

    // Bob answers; Ada gets call.answered with the SDP answer.
    const answeredEvent = nextEvent(adaWs, (e) => e.type === 'call.answered');
    const answered = await request(app.getHttpServer())
      .post(`/v1/calls/${call.id}/answer`)
      .set('Authorization', auth(bob))
      .send({ sdpAnswer: 'answer-sdp' })
      .expect(200);
    expect(answered.body as CallBody).toMatchObject({ status: 'ACTIVE' });
    expect((answered.body as CallBody).answeredAt).not.toBeNull();
    expect(await answeredEvent).toMatchObject({
      type: 'call.answered',
      callId: call.id,
      sdpAnswer: 'answer-sdp',
    });

    // Answering twice fails; a second call while active is refused.
    await request(app.getHttpServer())
      .post(`/v1/calls/${call.id}/answer`)
      .set('Authorization', auth(bob))
      .send({ sdpAnswer: 'again' })
      .expect(409);
    await request(app.getHttpServer())
      .post('/v1/calls')
      .set('Authorization', auth(ada))
      .send({ conversationId, kind: 'AUDIO', sdpOffer: 'offer-2' })
      .expect(409);

    // ICE candidates go both ways.
    const bobIce = nextEvent(bobWs, (e) => e.type === 'call.ice');
    await request(app.getHttpServer())
      .post(`/v1/calls/${call.id}/ice`)
      .set('Authorization', auth(ada))
      .send({ candidate: 'candidate-from-ada', sdpMid: '0', sdpMLineIndex: 0 })
      .expect(204);
    expect(await bobIce).toMatchObject({
      type: 'call.ice',
      callId: call.id,
      candidate: 'candidate-from-ada',
      sdpMid: '0',
      sdpMLineIndex: 0,
    });
    const adaIce = nextEvent(adaWs, (e) => e.type === 'call.ice');
    await request(app.getHttpServer())
      .post(`/v1/calls/${call.id}/ice`)
      .set('Authorization', auth(bob))
      .send({ candidate: 'candidate-from-bob' })
      .expect(204);
    expect(await adaIce).toMatchObject({
      type: 'call.ice',
      candidate: 'candidate-from-bob',
      sdpMid: null,
      sdpMLineIndex: null,
    });

    // Ada hangs up; Bob gets call.ended and the call is finished.
    const endedEvent = nextEvent(bobWs, (e) => e.type === 'call.ended');
    await request(app.getHttpServer())
      .post(`/v1/calls/${call.id}/end`)
      .set('Authorization', auth(ada))
      .expect(204);
    expect(await endedEvent).toMatchObject({
      type: 'call.ended',
      callId: call.id,
      reason: 'ended',
    });
    const finished = await request(app.getHttpServer())
      .get(`/v1/calls/${call.id}`)
      .set('Authorization', auth(ada))
      .expect(200);
    expect((finished.body as CallBody).status).toBe('ENDED');
    expect((finished.body as CallBody).endedAt).not.toBeNull();
    // The SDP offer is gone once the call is no longer ringing.
    expect(finished.body).toMatchObject({ status: 'ENDED', sdpOffer: null });

    // Ending again is harmless; ICE and answer after the end are refused.
    await request(app.getHttpServer())
      .post(`/v1/calls/${call.id}/end`)
      .set('Authorization', auth(bob))
      .expect(204);
    await request(app.getHttpServer())
      .post(`/v1/calls/${call.id}/ice`)
      .set('Authorization', auth(ada))
      .send({ candidate: 'late' })
      .expect(409);

    // Now that the call is over, a new call is allowed.
    await request(app.getHttpServer())
      .post('/v1/calls')
      .set('Authorization', auth(ada))
      .send({ conversationId, kind: 'AUDIO', sdpOffer: 'offer-3' })
      .expect(201);
    const second = await request(app.getHttpServer())
      .get('/v1/calls/config')
      .set('Authorization', auth(bob))
      .expect(200);
    expect(second.body).toMatchObject({
      enabled: true,
      ringingTimeoutMs: 40000,
      iceServers: [{ urls: [STUN_URL] }, { urls: TURN_URLS }],
    });
    expect(JSON.stringify(second.body)).not.toContain(TURN_SECRET);
  });

  it('declines a ringing call and validates call input', async () => {
    const ada = await register('ada_lovelace');
    const bob = await register('bob_builder');
    const carol = await register('carol_singer');
    const conversationId = await openDirect(ada, bob);

    // Input checks.
    await request(app.getHttpServer())
      .post('/v1/calls')
      .set('Authorization', auth(ada))
      .send({ conversationId, kind: 'HOLOGRAM', sdpOffer: 'offer' })
      .expect(400);
    await request(app.getHttpServer())
      .post('/v1/calls')
      .set('Authorization', auth(ada))
      .send({ conversationId, kind: 'AUDIO' })
      .expect(400);
    await request(app.getHttpServer())
      .post('/v1/calls')
      .set('Authorization', auth(ada))
      .send({ conversationId: 'not-a-uuid', kind: 'AUDIO', sdpOffer: 'offer' })
      .expect(400);

    // Calls in group chats are refused.
    const group = await request(app.getHttpServer())
      .post('/v1/conversations/groups')
      .set('Authorization', auth(ada))
      .send({ title: 'Team', memberUsernames: ['bob_builder', 'carol_singer'] })
      .expect(201);
    await request(app.getHttpServer())
      .post('/v1/calls')
      .set('Authorization', auth(ada))
      .send({ conversationId: group.body.id, kind: 'AUDIO', sdpOffer: 'offer' })
      .expect(400);

    // Carol cannot call in Ada and Bob's direct chat.
    await request(app.getHttpServer())
      .post('/v1/calls')
      .set('Authorization', auth(carol))
      .send({ conversationId, kind: 'AUDIO', sdpOffer: 'offer' })
      .expect(404);

    const adaWs = await connectSocket(wsUrl, ada.tokens.accessToken);
    sockets.push(adaWs);
    const started = await request(app.getHttpServer())
      .post('/v1/calls')
      .set('Authorization', auth(ada))
      .send({ conversationId, kind: 'AUDIO', sdpOffer: 'offer-sdp' })
      .expect(201);
    const callId = (started.body as CallBody).id;

    // Bob declines; Ada sees call.declined.
    const declinedEvent = nextEvent(adaWs, (e) => e.type === 'call.declined');
    await request(app.getHttpServer())
      .post(`/v1/calls/${callId}/decline`)
      .set('Authorization', auth(bob))
      .expect(204);
    expect(await declinedEvent).toMatchObject({ type: 'call.declined', callId });
    const declined = await request(app.getHttpServer())
      .get(`/v1/calls/${callId}`)
      .set('Authorization', auth(ada))
      .expect(200);
    expect((declined.body as CallBody).status).toBe('DECLINED');
    expect(declined.body).toMatchObject({ status: 'DECLINED', sdpOffer: null });

    // A declined call cannot be answered or declined again.
    await request(app.getHttpServer())
      .post(`/v1/calls/${callId}/answer`)
      .set('Authorization', auth(bob))
      .send({ sdpAnswer: 'too-late' })
      .expect(409);
    await request(app.getHttpServer())
      .post(`/v1/calls/${callId}/decline`)
      .set('Authorization', auth(bob))
      .expect(409);
  });

  it('leaves calls off when no ICE server is configured', async () => {
    const disabledRef = await Test.createTestingModule({ imports: [AppModule] })
      .overrideProvider(CALL_CONFIG)
      .useValue(CALLS_OFF)
      .compile();
    const disabled = disabledRef.createNestApplication();
    disabled.setGlobalPrefix('v1');
    disabled.useGlobalPipes(
      new ValidationPipe({ whitelist: true, forbidNonWhitelisted: true, transform: true }),
    );
    await disabled.listen(0, '127.0.0.1');
    try {
      const ada = await register('ada_lovelace');
      const bob = await register('bob_builder');
      const conversationId = await openDirect(ada, bob);

      const config = await request(disabled.getHttpServer())
        .get('/v1/calls/config')
        .set('Authorization', auth(ada))
        .expect(200);
      expect(config.body).toEqual({
        enabled: false,
        iceServers: [],
        ringingTimeoutMs: 40000,
        turnCredentialExpiresAt: null,
      });
      await request(disabled.getHttpServer())
        .post('/v1/calls')
        .set('Authorization', auth(ada))
        .send({ conversationId, kind: 'AUDIO', sdpOffer: 'offer' })
        .expect(503);
    } finally {
      await disabled.close();
    }
  });
});
