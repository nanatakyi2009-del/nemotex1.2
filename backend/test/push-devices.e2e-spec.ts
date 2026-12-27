import { INestApplication, ValidationPipe } from '@nestjs/common';
import { Test } from '@nestjs/testing';
import { AddressInfo } from 'node:net';
import request from 'supertest';
import WebSocket from 'ws';
import { AppModule } from '../src/app.module';
import { PrismaService } from '../src/prisma/prisma.service';
import { PUSH_TRANSPORT, PushMessage, PushResult, PushTransport } from '../src/push/push.service';
import { RunningTestDb, startTestDb } from './embedded-db';

interface AuthBody {
  user: { id: string; username: string; profile: { displayName: string } };
  tokens: { accessToken: string; refreshToken: string };
}

class RecordingPushTransport implements PushTransport {
  readonly sent: PushMessage[] = [];
  unregisteredTokens = new Set<string>();

  async send(message: PushMessage): Promise<PushResult> {
    this.sent.push(message);
    if (this.unregisteredTokens.has(message.token)) {
      return { token: message.token, ok: false, unregistered: true };
    }
    return { token: message.token, ok: true, unregistered: false };
  }
}

const PASSWORD = 'correct-horse-9';

async function waitFor(check: () => boolean, timeoutMs = 3000): Promise<void> {
  const start = Date.now();
  while (!check()) {
    if (Date.now() - start > timeoutMs) throw new Error('Timed out waiting for condition');
    await new Promise((resolve) => setTimeout(resolve, 20));
  }
}

function connectSocket(url: string, token: string): Promise<WebSocket> {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(url, { headers: { Authorization: `Bearer ${token}` } });
    ws.once('open', () => resolve(ws));
    ws.once('error', (error) => reject(error));
  });
}

describe('Stage 1: push token device lifecycle (e2e)', () => {
  let db: RunningTestDb;
  let app: INestApplication;
  let prisma: PrismaService;
  let wsUrl: string;
  const push = new RecordingPushTransport();
  const sockets: WebSocket[] = [];

  beforeAll(async () => {
    db = await startTestDb();
    const moduleRef = await Test.createTestingModule({ imports: [AppModule] })
      .overrideProvider(PUSH_TRANSPORT)
      .useValue(push)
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
    push.sent.length = 0;
    push.unregisteredTokens.clear();
    await prisma.notificationSetting.deleteMany();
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

  const register = async (username: string, deviceName = 'Phone'): Promise<AuthBody> => {
    const res = await request(app.getHttpServer())
      .post('/v1/auth/register')
      .send({
        email: `${username}@example.com`,
        username,
        displayName: username,
        password: PASSWORD,
        device: { name: deviceName, platform: 'ANDROID' },
      })
      .expect(201);
    return res.body as AuthBody;
  };

  const login = async (username: string, deviceName: string): Promise<AuthBody> => {
    const res = await request(app.getHttpServer())
      .post('/v1/auth/login')
      .send({
        identifier: username,
        password: PASSWORD,
        device: { name: deviceName, platform: 'ANDROID' },
      })
      .expect(200);
    return res.body as AuthBody;
  };

  const auth = (body: AuthBody) => `Bearer ${body.tokens.accessToken}`;

  const registerToken = async (who: AuthBody, token: string) => {
    await request(app.getHttpServer())
      .post('/v1/push/tokens')
      .set('Authorization', auth(who))
      .send({ token, platform: 'ANDROID' })
      .expect(204);
  };

  const openDirect = async (a: AuthBody, b: AuthBody): Promise<string> => {
    const res = await request(app.getHttpServer())
      .post('/v1/conversations')
      .set('Authorization', auth(a))
      .send({ username: b.user.username })
      .expect(201);
    return res.body.id as string;
  };

  const sendText = async (from: AuthBody, conversationId: string, id: string, body: string) => {
    await request(app.getHttpServer())
      .post(`/v1/conversations/${conversationId}/messages`)
      .set('Authorization', auth(from))
      .send({ clientMessageId: id, body })
      .expect(201);
  };

  it('stores the token against the current user and device from the session', async () => {
    const bob = await register('bob_builder');
    const bobDevice = await prisma.device.findFirstOrThrow({
      where: { userId: bob.user.id },
    });

    await request(app.getHttpServer())
      .post('/v1/push/tokens')
      .set('Authorization', auth(bob))
      .send({ token: 'token-one-123', platform: 'ANDROID' })
      .expect(204);

    const rows = await prisma.pushToken.findMany();
    expect(rows).toHaveLength(1);
    expect(rows[0]).toMatchObject({
      token: 'token-one-123',
      userId: bob.user.id,
      deviceId: bobDevice.id,
      platform: 'ANDROID',
    });

    // A new token for the same device replaces the old token on that device.
    await registerToken(bob, 'token-two-123');
    const afterRotation = await prisma.pushToken.findMany();
    expect(afterRotation.map((row) => row.token)).toEqual(['token-two-123']);
    expect(afterRotation[0].deviceId).toBe(bobDevice.id);

    // A different user cannot delete Bob's token.
    const ada = await register('ada_lovelace');
    await request(app.getHttpServer())
      .delete('/v1/push/tokens')
      .set('Authorization', auth(ada))
      .send({ token: 'token-two-123' })
      .expect(204);
    expect(await prisma.pushToken.count()).toBe(1);

    // Bob can remove it.
    await request(app.getHttpServer())
      .delete('/v1/push/tokens')
      .set('Authorization', auth(bob))
      .send({ token: 'token-two-123' })
      .expect(204);
    expect(await prisma.pushToken.count()).toBe(0);
  });

  it('removes push tokens on logout and device revocation', async () => {
    const ada = await register('ada_lovelace', 'Phone A');
    const bob = await register('bob_builder', 'Phone B');
    const bobTablet = await login('bob_builder', 'Tablet');
    const bobLaptop = await login('bob_builder', 'Laptop');

    await registerToken(ada, 'token-ada-phone');
    await registerToken(bob, 'token-bob-phone');
    await registerToken(bobTablet, 'token-bob-tablet');
    await registerToken(bobLaptop, 'token-bob-laptop');
    expect(await prisma.pushToken.count()).toBe(4);

    const devices = await request(app.getHttpServer())
      .get('/v1/devices')
      .set('Authorization', auth(bob))
      .expect(200);
    const phoneDevice = (devices.body as Array<{ id: string; name: string }>).find(
      (device) => device.name === 'Phone B',
    );
    const laptopDevice = (devices.body as Array<{ id: string; name: string }>).find(
      (device) => device.name === 'Laptop',
    );
    expect(phoneDevice).toBeDefined();
    expect(laptopDevice).toBeDefined();

    // Logout removes the token of that device only.
    await request(app.getHttpServer())
      .post('/v1/auth/logout')
      .set('Authorization', auth(bob))
      .expect(204);
    const afterLogout = await prisma.pushToken.findMany({ orderBy: { token: 'asc' } });
    expect(afterLogout.map((row) => row.token)).toEqual([
      'token-ada-phone',
      'token-bob-laptop',
      'token-bob-tablet',
    ]);

    // Revoking a device removes its push token and ends its sessions.
    await request(app.getHttpServer())
      .delete(`/v1/devices/${laptopDevice!.id}`)
      .set('Authorization', auth(bobTablet))
      .expect(204);
    const afterRevoke = await prisma.pushToken.findMany({ orderBy: { token: 'asc' } });
    expect(afterRevoke.map((row) => row.token)).toEqual([
      'token-ada-phone',
      'token-bob-tablet',
    ]);
    await request(app.getHttpServer())
      .get('/v1/users/me')
      .set('Authorization', auth(bobLaptop))
      .expect(401);

    // Ada's own device token is untouched by Bob's logout and revocation.
    expect(await prisma.pushToken.count({ where: { userId: ada.user.id } })).toBe(1);
  });

  it('notifies another device of the same user while one device is connected', async () => {
    const ada = await register('ada_lovelace');
    const bob = await register('bob_builder', 'Bob phone');
    const bobTablet = await login('bob_builder', 'Bob tablet');
    const conversationId = await openDirect(ada, bob);

    await registerToken(bob, 'token-bob-phone');
    await registerToken(bobTablet, 'token-bob-tablet');

    // Bob's phone holds a WebSocket, but an open socket is not proof that this
    // conversation is visible, so it still receives push alongside the tablet.
    const phoneWs = await connectSocket(wsUrl, bob.tokens.accessToken);
    sockets.push(phoneWs);
    await waitFor(() => phoneWs.readyState === WebSocket.OPEN);

    await sendText(ada, conversationId, 'm-1', 'Hello Bob');
    await waitFor(() => push.sent.length === 2);
    expect(push.sent.map((message) => message.token).sort()).toEqual([
      'token-bob-phone',
      'token-bob-tablet',
    ]);
    expect(push.sent[0]).toMatchObject({
      data: { type: 'message.new', conversationId },
      channelId: 'messages',
      tag: `conversation-${conversationId}`,
      collapseKey: `conversation-${conversationId}`,
      ttlSeconds: 86400,
    });

    // With the phone closed, both devices still get the push.
    phoneWs.close();
    await new Promise((resolve) => setTimeout(resolve, 100));
    push.sent.length = 0;
    await sendText(ada, conversationId, 'm-2', 'Second message');
    await waitFor(() => push.sent.length === 2);
    expect(push.sent.map((message) => message.token).sort()).toEqual([
      'token-bob-phone',
      'token-bob-tablet',
    ]);
  });

  it('keeps stealth, preview and push settings per user across devices', async () => {
    const ada = await register('ada_lovelace');
    const bob = await register('bob_builder', 'Bob phone');
    const bobTablet = await login('bob_builder', 'Bob tablet');
    const conversationId = await openDirect(ada, bob);

    await registerToken(bob, 'token-bob-phone');
    await registerToken(bobTablet, 'token-bob-tablet');

    // Preview off hides the message text on both devices.
    await request(app.getHttpServer())
      .patch('/v1/users/me/notifications')
      .set('Authorization', auth(bob))
      .send({ previewEnabled: false })
      .expect(200);
    await sendText(ada, conversationId, 'm-1', 'Secret text');
    await waitFor(() => push.sent.length === 2);
    for (const message of push.sent) {
      expect(message.body).toBe('New message');
      expect(message.body).not.toContain('Secret text');
      expect(message.title).toBe('ada_lovelace');
    }

    // Stealth hides sender name and text.
    await request(app.getHttpServer())
      .patch('/v1/users/me/notifications')
      .set('Authorization', auth(bob))
      .send({ stealthEnabled: true, previewEnabled: true })
      .expect(200);
    push.sent.length = 0;
    await sendText(ada, conversationId, 'm-2', 'Hidden plan');
    await waitFor(() => push.sent.length === 2);
    for (const message of push.sent) {
      expect(message.title).toBe('NEMOTEX');
      expect(message.body).toBe('New message');
    }

    // Push off sends nothing.
    await request(app.getHttpServer())
      .patch('/v1/users/me/notifications')
      .set('Authorization', auth(bob))
      .send({ pushEnabled: false })
      .expect(200);
    push.sent.length = 0;
    await sendText(ada, conversationId, 'm-3', 'Silent');
    await new Promise((resolve) => setTimeout(resolve, 100));
    expect(push.sent).toHaveLength(0);
  });

  it('deletes an invalid token reported by FCM and keeps other tokens', async () => {
    const ada = await register('ada_lovelace');
    const bob = await register('bob_builder', 'Bob phone');
    const bobTablet = await login('bob_builder', 'Bob tablet');
    const conversationId = await openDirect(ada, bob);
    await registerToken(bob, 'token-bob-phone');
    await registerToken(bobTablet, 'token-bob-tablet');

    push.unregisteredTokens.add('token-bob-phone');
    await sendText(ada, conversationId, 'm-1', 'Hello');
    await waitFor(() => push.sent.length === 2);
    const deadline = Date.now() + 3000;
    while ((await prisma.pushToken.count()) !== 1 && Date.now() < deadline) {
      await new Promise((resolve) => setTimeout(resolve, 20));
    }
    const rows = await prisma.pushToken.findMany({ orderBy: { token: 'asc' } });
    expect(rows.map((row) => row.token)).toEqual(['token-bob-tablet']);
  });
});
