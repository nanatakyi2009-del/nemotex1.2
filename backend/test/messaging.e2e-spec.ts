import { INestApplication, ValidationPipe } from '@nestjs/common';
import { Test } from '@nestjs/testing';
import { AddressInfo } from 'node:net';
import request from 'supertest';
import WebSocket from 'ws';
import { AppModule } from '../src/app.module';
import { PrismaService } from '../src/prisma/prisma.service';
import { RunningTestDb, startTestDb } from './embedded-db';

interface AuthBody {
  user: { id: string; username: string; profile: { displayName: string } };
  tokens: { accessToken: string; refreshToken: string };
}

interface ConversationBody {
  id: string;
  type: string;
  peer: { id: string; username: string; displayName: string } | null;
  lastMessage: { seq: number; body: string; senderId: string } | null;
  unreadCount: number;
  myLastReadSeq: number;
  peerLastReadSeq: number | null;
}

interface MessageBody {
  id: string;
  seq: number;
  conversationId: string;
  senderId: string;
  clientMessageId: string;
  body: string;
  createdAt: string;
}

const PASSWORD = 'correct-horse-9';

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

function expectUpgradeRejected(url: string, token: string): Promise<number> {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(url, { headers: { Authorization: `Bearer ${token}` } });
    const timer = setTimeout(() => reject(new Error('No upgrade response')), 5000);
    ws.once('unexpected-response', (_req, res) => {
      clearTimeout(timer);
      res.resume();
      resolve(res.statusCode ?? 0);
    });
    ws.once('open', () => {
      clearTimeout(timer);
      ws.close();
      reject(new Error('WebSocket upgrade should have been rejected'));
    });
    ws.once('error', () => {
      // Emitted after unexpected-response in some versions; the response wins.
    });
  });
}

describe('Messaging (e2e)', () => {
  let db: RunningTestDb;
  let app: INestApplication;
  let prisma: PrismaService;
  let wsUrl: string;
  const sockets: WebSocket[] = [];

  beforeAll(async () => {
    db = await startTestDb();
    const moduleRef = await Test.createTestingModule({
      imports: [AppModule],
    }).compile();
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
    await prisma.message.deleteMany();
    await prisma.conversationParticipant.deleteMany();
    await prisma.conversation.deleteMany();
    await prisma.session.deleteMany();
    await prisma.device.deleteMany();
    await prisma.profile.deleteMany();
    await prisma.user.deleteMany();
  });

  afterEach(() => {
    for (const ws of sockets.splice(0)) ws.terminate();
  });

  const register = async (
    username: string,
    displayName = username,
  ): Promise<AuthBody> => {
    const res = await request(app.getHttpServer())
      .post('/v1/auth/register')
      .send({
        email: `${username}@example.com`,
        username,
        displayName,
        password: PASSWORD,
        device: { name: 'Test device', platform: 'ANDROID' },
      })
      .expect(201);
    return res.body as AuthBody;
  };

  const auth = (body: AuthBody) => `Bearer ${body.tokens.accessToken}`;

  const openConversation = async (ada: AuthBody, bob: AuthBody): Promise<ConversationBody> => {
    const res = await request(app.getHttpServer())
      .post('/v1/conversations')
      .set('Authorization', auth(ada))
      .send({ username: bob.user.username })
      .expect(201);
    return res.body as ConversationBody;
  };

  const send = async (
    sender: AuthBody,
    conversationId: string,
    clientMessageId: string,
    body: string,
  ): Promise<MessageBody> => {
    const res = await request(app.getHttpServer())
      .post(`/v1/conversations/${conversationId}/messages`)
      .set('Authorization', auth(sender))
      .send({ clientMessageId, body })
      .expect(201);
    return res.body as MessageBody;
  };

  it('creates one direct conversation per pair and lists it for both users', async () => {
    const ada = await register('ada_lovelace', 'Ada');
    const bob = await register('bob_builder', 'Bob');

    const created = await openConversation(ada, bob);
    expect(created.type).toBe('DIRECT');
    expect(created.peer).toEqual({
      id: bob.user.id,
      username: 'bob_builder',
      displayName: 'Bob',
      avatarUrl: null,
      avatarConfig: null,
    });
    expect(created.unreadCount).toBe(0);
    expect(created.lastMessage).toBeNull();

    // Bob opening the chat with Ada returns the same conversation.
    const same = await request(app.getHttpServer())
      .post('/v1/conversations')
      .set('Authorization', auth(bob))
      .send({ username: 'ADA_LOVELACE' })
      .expect(201);
    expect(same.body.id).toBe(created.id);

    const list = await request(app.getHttpServer())
      .get('/v1/conversations')
      .set('Authorization', auth(bob))
      .expect(200);
    expect(list.body).toHaveLength(1);
    expect(list.body[0].id).toBe(created.id);
    expect(list.body[0].peer.username).toBe('ada_lovelace');
  });

  it('rejects self, unknown user and unauthenticated requests', async () => {
    const ada = await register('ada_lovelace');
    await request(app.getHttpServer())
      .post('/v1/conversations')
      .set('Authorization', auth(ada))
      .send({ username: 'ada_lovelace' })
      .expect(400);
    await request(app.getHttpServer())
      .post('/v1/conversations')
      .set('Authorization', auth(ada))
      .send({ username: 'nobody_here' })
      .expect(404);
    await request(app.getHttpServer()).get('/v1/conversations').expect(401);
  });

  it('sends messages idempotently and hides conversations from non-participants', async () => {
    const ada = await register('ada_lovelace');
    const bob = await register('bob_builder');
    const carol = await register('carol_singer');
    const conversation = await openConversation(ada, bob);

    const first = await send(ada, conversation.id, 'client-1', '  Hello Bob  ');
    expect(first.body).toBe('Hello Bob');
    expect(first.seq).toBeGreaterThan(0);

    // A retry with the same clientMessageId returns the same message.
    const retry = await send(ada, conversation.id, 'client-1', 'Hello Bob');
    expect(retry.id).toBe(first.id);
    expect(await prisma.message.count()).toBe(1);

    // Carol is not a participant and cannot see or write to the chat.
    await request(app.getHttpServer())
      .get(`/v1/conversations/${conversation.id}`)
      .set('Authorization', auth(carol))
      .expect(404);
    await request(app.getHttpServer())
      .get(`/v1/conversations/${conversation.id}/messages`)
      .set('Authorization', auth(carol))
      .expect(404);
    await request(app.getHttpServer())
      .post(`/v1/conversations/${conversation.id}/messages`)
      .set('Authorization', auth(carol))
      .send({ clientMessageId: 'client-x', body: 'Intruder' })
      .expect(404);

    // Empty or oversized messages are rejected.
    await request(app.getHttpServer())
      .post(`/v1/conversations/${conversation.id}/messages`)
      .set('Authorization', auth(ada))
      .send({ clientMessageId: 'client-2', body: '   ' })
      .expect(400);
    await request(app.getHttpServer())
      .post(`/v1/conversations/${conversation.id}/messages`)
      .set('Authorization', auth(ada))
      .send({ clientMessageId: 'client-3', body: 'x'.repeat(4001) })
      .expect(400);
  });

  it('tracks unread counts and read receipts', async () => {
    const ada = await register('ada_lovelace');
    const bob = await register('bob_builder');
    const conversation = await openConversation(ada, bob);

    const m1 = await send(ada, conversation.id, 'c1', 'One');
    const m2 = await send(ada, conversation.id, 'c2', 'Two');

    const bobList = await request(app.getHttpServer())
      .get('/v1/conversations')
      .set('Authorization', auth(bob))
      .expect(200);
    expect(bobList.body[0].unreadCount).toBe(2);
    expect(bobList.body[0].lastMessage.body).toBe('Two');

    const read = await request(app.getHttpServer())
      .post(`/v1/conversations/${conversation.id}/read`)
      .set('Authorization', auth(bob))
      .send({ upToSeq: m2.seq })
      .expect(200);
    expect(read.body.upToSeq).toBe(m2.seq);

    const bobAfter = await request(app.getHttpServer())
      .get(`/v1/conversations/${conversation.id}`)
      .set('Authorization', auth(bob))
      .expect(200);
    expect(bobAfter.body.unreadCount).toBe(0);

    const adaView = await request(app.getHttpServer())
      .get(`/v1/conversations/${conversation.id}`)
      .set('Authorization', auth(ada))
      .expect(200);
    expect(adaView.body.peerLastReadSeq).toBe(m2.seq);

    // Reading an older seq never moves the pointer backwards.
    const older = await request(app.getHttpServer())
      .post(`/v1/conversations/${conversation.id}/read`)
      .set('Authorization', auth(bob))
      .send({ upToSeq: m1.seq })
      .expect(200);
    expect(older.body.upToSeq).toBe(m2.seq);
  });

  it('pages history with beforeSeq and afterSeq', async () => {
    const ada = await register('ada_lovelace');
    const bob = await register('bob_builder');
    const conversation = await openConversation(ada, bob);
    const sent: MessageBody[] = [];
    for (let i = 1; i <= 5; i += 1) {
      sent.push(await send(ada, conversation.id, `c${i}`, `Message ${i}`));
    }

    const latest = await request(app.getHttpServer())
      .get(`/v1/conversations/${conversation.id}/messages?limit=2`)
      .set('Authorization', auth(bob))
      .expect(200);
    expect(latest.body.messages.map((m: MessageBody) => m.body)).toEqual([
      'Message 4',
      'Message 5',
    ]);
    expect(latest.body.hasMore).toBe(true);

    const older = await request(app.getHttpServer())
      .get(
        `/v1/conversations/${conversation.id}/messages?limit=2&beforeSeq=${sent[3].seq}`,
      )
      .set('Authorization', auth(bob))
      .expect(200);
    expect(older.body.messages.map((m: MessageBody) => m.body)).toEqual([
      'Message 2',
      'Message 3',
    ]);
    expect(older.body.hasMore).toBe(true);

    const newest = await request(app.getHttpServer())
      .get(
        `/v1/conversations/${conversation.id}/messages?afterSeq=${sent[2].seq}`,
      )
      .set('Authorization', auth(bob))
      .expect(200);
    expect(newest.body.messages.map((m: MessageBody) => m.body)).toEqual([
      'Message 4',
      'Message 5',
    ]);
    expect(newest.body.hasMore).toBe(false);
  });

  it('delivers message.new and message.read over WebSocket to participants only', async () => {
    const ada = await register('ada_lovelace');
    const bob = await register('bob_builder');
    const carol = await register('carol_singer');
    const conversation = await openConversation(ada, bob);

    const adaWs = await connectSocket(wsUrl, ada.tokens.accessToken);
    const bobWs = await connectSocket(wsUrl, bob.tokens.accessToken);
    sockets.push(adaWs, bobWs);

    const bobMessage = nextEvent(bobWs, (e) => e.type === 'message.new');
    const adaMessage = nextEvent(adaWs, (e) => e.type === 'message.new');
    const sent = await send(ada, conversation.id, 'ws-1', 'Live hello');
    const bobEvent = await bobMessage;
    await adaMessage;
    expect((bobEvent.message as MessageBody).id).toBe(sent.id);
    expect(bobEvent.conversationId).toBe(conversation.id);

    const adaRead = nextEvent(adaWs, (e) => e.type === 'message.read');
    await request(app.getHttpServer())
      .post(`/v1/conversations/${conversation.id}/read`)
      .set('Authorization', auth(bob))
      .send({ upToSeq: sent.seq })
      .expect(200);
    const readEvent = await adaRead;
    expect(readEvent).toMatchObject({
      type: 'message.read',
      conversationId: conversation.id,
      userId: bob.user.id,
      upToSeq: sent.seq,
    });

    // Carol has no access: no events, and the upgrade without a token is rejected.
    const carolWs = await connectSocket(wsUrl, carol.tokens.accessToken);
    sockets.push(carolWs);
    let carolReceived = false;
    carolWs.on('message', (data) => {
      const event = JSON.parse(data.toString()) as { type?: string };
      if (event.type === 'message.new') carolReceived = true;
    });
    const secondBob = nextEvent(
      bobWs,
      (e) =>
        e.type === 'message.new' &&
        (e.message as MessageBody).clientMessageId === 'ws-2',
    );
    await send(ada, conversation.id, 'ws-2', 'Only for Bob');
    await secondBob;
    expect(carolReceived).toBe(false);

    expect(await expectUpgradeRejected(wsUrl, 'not-a-token')).toBe(401);
  });

  it('closes realtime access when the session is revoked', async () => {
    const ada = await register('ada_lovelace');
    const bob = await register('bob_builder');
    const conversation = await openConversation(ada, bob);

    await request(app.getHttpServer())
      .post('/v1/auth/logout')
      .set('Authorization', auth(bob))
      .expect(204);

    expect(await expectUpgradeRejected(wsUrl, bob.tokens.accessToken)).toBe(401);
  });
});
