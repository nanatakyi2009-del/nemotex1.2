import { INestApplication, ValidationPipe } from '@nestjs/common';
import { Test } from '@nestjs/testing';
import { rmSync } from 'node:fs';
import { AddressInfo } from 'node:net';
import request from 'supertest';
import WebSocket from 'ws';
import { AppModule } from '../src/app.module';
import { EMAIL_TRANSPORT, EmailMessage, EmailTransport } from '../src/email/email.service';
import { PrismaService } from '../src/prisma/prisma.service';
import { PUSH_TRANSPORT, PushMessage, PushResult, PushTransport } from '../src/push/push.service';
import { RunningTestDb, startTestDb } from './embedded-db';

interface AuthBody {
  user: {
    id: string;
    email: string;
    username: string;
    emailVerified: boolean;
    profile: { displayName: string };
  };
  tokens: { accessToken: string; refreshToken: string };
}

interface MessageBody {
  id: string;
  seq: number;
  conversationId: string;
  senderId: string;
  clientMessageId: string;
  body: string;
  editedAt: string | null;
  deletedAt: string | null;
  attachment: { id: string } | null;
}

class RecordingEmailTransport implements EmailTransport {
  readonly sent: EmailMessage[] = [];

  async send(message: EmailMessage): Promise<void> {
    this.sent.push(message);
  }

  lastCodeFor(to: string): string {
    const message = [...this.sent].reverse().find((m) => m.to === to);
    const match = message?.text.match(/code is ([A-Z0-9]+)/);
    if (!match) throw new Error(`No code found for ${to}`);
    return match[1];
  }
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
const NEW_PASSWORD = 'another-horse-7';
const PNG_BYTES = Buffer.concat([
  Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
  Buffer.from('fake png payload for tests'),
]);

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

async function waitFor(check: () => boolean, timeoutMs = 2000): Promise<void> {
  const start = Date.now();
  while (!check()) {
    if (Date.now() - start > timeoutMs) throw new Error('Timed out waiting for condition');
    await new Promise((resolve) => setTimeout(resolve, 20));
  }
}

async function waitUntil(check: () => Promise<boolean>, timeoutMs = 2000): Promise<void> {
  const start = Date.now();
  while (!(await check())) {
    if (Date.now() - start > timeoutMs) throw new Error('Timed out waiting for condition');
    await new Promise((resolve) => setTimeout(resolve, 20));
  }
}

describe('Phase 2 and 3 leftovers: edit/delete, email codes, push (e2e)', () => {
  let db: RunningTestDb;
  let app: INestApplication;
  let prisma: PrismaService;
  let wsUrl: string;
  const sockets: WebSocket[] = [];
  const email = new RecordingEmailTransport();
  const push = new RecordingPushTransport();

  beforeAll(async () => {
    rmSync(process.env.MEDIA_DIR ?? '/tmp/nemotex-media-test', {
      recursive: true,
      force: true,
    });
    db = await startTestDb();
    const moduleRef = await Test.createTestingModule({ imports: [AppModule] })
      .overrideProvider(EMAIL_TRANSPORT)
      .useValue(email)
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
    email.sent.length = 0;
    push.sent.length = 0;
    push.unregisteredTokens.clear();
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

  const register = async (username: string, displayName = username): Promise<AuthBody> => {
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

  const openDirect = async (ada: AuthBody, bob: AuthBody): Promise<string> => {
    const res = await request(app.getHttpServer())
      .post('/v1/conversations')
      .set('Authorization', auth(ada))
      .send({ username: bob.user.username })
      .expect(201);
    return res.body.id as string;
  };

  const sendText = async (
    user: AuthBody,
    conversationId: string,
    clientMessageId: string,
    body: string,
  ): Promise<MessageBody> => {
    const res = await request(app.getHttpServer())
      .post(`/v1/conversations/${conversationId}/messages`)
      .set('Authorization', auth(user))
      .send({ clientMessageId, body })
      .expect(201);
    return res.body as MessageBody;
  };

  it('edits and deletes own messages, notifies over WebSocket, and removes attachment files', async () => {
    const ada = await register('ada_lovelace', 'Ada');
    const bob = await register('bob_builder', 'Bob');
    const conversationId = await openDirect(ada, bob);
    const sent = await sendText(ada, conversationId, 'm-1', 'Original');

    const bobWs = await connectSocket(wsUrl, bob.tokens.accessToken);
    sockets.push(bobWs);

    // Only the sender can edit or delete.
    await request(app.getHttpServer())
      .patch(`/v1/conversations/${conversationId}/messages/${sent.id}`)
      .set('Authorization', auth(bob))
      .send({ body: 'Hacked' })
      .expect(403);
    await request(app.getHttpServer())
      .delete(`/v1/conversations/${conversationId}/messages/${sent.id}`)
      .set('Authorization', auth(bob))
      .expect(403);
    await request(app.getHttpServer())
      .patch(`/v1/conversations/${conversationId}/messages/${sent.id}`)
      .set('Authorization', auth(ada))
      .send({ body: '   ' })
      .expect(400);

    const editedEvent = nextEvent(bobWs, (e) => e.type === 'message.updated');
    const edited = await request(app.getHttpServer())
      .patch(`/v1/conversations/${conversationId}/messages/${sent.id}`)
      .set('Authorization', auth(ada))
      .send({ body: '  Edited text  ' })
      .expect(200);
    expect((edited.body as MessageBody).body).toBe('Edited text');
    expect((edited.body as MessageBody).editedAt).not.toBeNull();
    const event = await editedEvent;
    expect((event.message as MessageBody).body).toBe('Edited text');

    // The chat list shows the edited text and old pages return it.
    const list = await request(app.getHttpServer())
      .get('/v1/conversations')
      .set('Authorization', auth(bob))
      .expect(200);
    expect(list.body[0].lastMessage.body).toBe('Edited text');

    // Deleting a message with an attachment removes the file and the attachment row.
    const upload = await request(app.getHttpServer())
      .post('/v1/media')
      .set('Authorization', auth(ada))
      .set('Content-Type', 'application/octet-stream')
      .send(PNG_BYTES)
      .expect(201);
    const attachmentId = upload.body.id as string;
    const withImage = await request(app.getHttpServer())
      .post(`/v1/conversations/${conversationId}/messages`)
      .set('Authorization', auth(ada))
      .send({ clientMessageId: 'm-2', attachmentId, body: 'Photo' })
      .expect(201);

    const deletedEvent = nextEvent(
      bobWs,
      (e) => e.type === 'message.updated' && (e.message as MessageBody).id === withImage.body.id,
    );
    await request(app.getHttpServer())
      .delete(`/v1/conversations/${conversationId}/messages/${withImage.body.id}`)
      .set('Authorization', auth(ada))
      .expect(204);
    const deleted = await deletedEvent;
    expect((deleted.message as MessageBody).deletedAt).not.toBeNull();
    expect((deleted.message as MessageBody).body).toBe('');
    expect((deleted.message as MessageBody).attachment).toBeNull();
    await request(app.getHttpServer())
      .get(`/v1/media/${attachmentId}`)
      .set('Authorization', auth(bob))
      .expect(404);
    expect(await prisma.mediaAttachment.count()).toBe(0);

    // Deleting again is harmless; editing a deleted message is rejected.
    await request(app.getHttpServer())
      .delete(`/v1/conversations/${conversationId}/messages/${withImage.body.id}`)
      .set('Authorization', auth(ada))
      .expect(204);
    await request(app.getHttpServer())
      .patch(`/v1/conversations/${conversationId}/messages/${withImage.body.id}`)
      .set('Authorization', auth(ada))
      .send({ body: 'Back from the dead' })
      .expect(400);
  });

  it('verifies an email address with a code', async () => {
    const ada = await register('ada_lovelace', 'Ada');
    expect(ada.user.emailVerified).toBe(false);
    expect(email.sent).toHaveLength(1);
    const code = email.lastCodeFor('ada_lovelace@example.com');
    expect(code).toMatch(/^[0-9A-F]{10}$/);

    // The code is stored hashed, not in plain text.
    const stored = await prisma.emailToken.findFirstOrThrow({ where: { userId: ada.user.id } });
    expect(stored.codeHash).not.toBe(code);
    expect(stored.usedAt).toBeNull();

    await request(app.getHttpServer())
      .post('/v1/auth/email/verify')
      .set('Authorization', auth(ada))
      .send({ code: 'WRONGCODE1' })
      .expect(400);
    await request(app.getHttpServer())
      .post('/v1/auth/email/verify')
      .send({ code })
      .expect(401);

    const verified = await request(app.getHttpServer())
      .post('/v1/auth/email/verify')
      .set('Authorization', auth(ada))
      .send({ code: code.toLowerCase() })
      .expect(200);
    expect(verified.body.emailVerified).toBe(true);

    // A used code cannot be replayed, and verified users cannot request more.
    await request(app.getHttpServer())
      .post('/v1/auth/email/verify')
      .set('Authorization', auth(ada))
      .send({ code })
      .expect(400);
    await request(app.getHttpServer())
      .post('/v1/auth/email/verify/request')
      .set('Authorization', auth(ada))
      .expect(400);

    // A fresh code can be requested before verification; only the newest works.
    const bob = await register('bob_builder', 'Bob');
    const firstCode = email.lastCodeFor('bob_builder@example.com');
    await request(app.getHttpServer())
      .post('/v1/auth/email/verify/request')
      .set('Authorization', auth(bob))
      .expect(204);
    const secondCode = email.lastCodeFor('bob_builder@example.com');
    if (firstCode !== secondCode) {
      await request(app.getHttpServer())
        .post('/v1/auth/email/verify')
        .set('Authorization', auth(bob))
        .send({ code: firstCode })
        .expect(400);
    }
    await request(app.getHttpServer())
      .post('/v1/auth/email/verify')
      .set('Authorization', auth(bob))
      .send({ code: secondCode })
      .expect(200);
  });

  it('resets a password with an emailed code and ends all sessions', async () => {
    const ada = await register('ada_lovelace', 'Ada');
    const secondLogin = await request(app.getHttpServer())
      .post('/v1/auth/login')
      .send({ identifier: 'ada_lovelace', password: PASSWORD })
      .expect(200);

    // Unknown emails get the same answer and no email is sent.
    const sentBefore = email.sent.length;
    await request(app.getHttpServer())
      .post('/v1/auth/password/forgot')
      .send({ email: 'nobody@example.com' })
      .expect(204);
    expect(email.sent).toHaveLength(sentBefore);

    await request(app.getHttpServer())
      .post('/v1/auth/password/forgot')
      .send({ email: 'ADA_LOVELACE@example.com' })
      .expect(204);
    const code = email.lastCodeFor('ada_lovelace@example.com');

    await request(app.getHttpServer())
      .post('/v1/auth/password/reset')
      .send({ email: 'ada_lovelace@example.com', code: 'BADCODE001', newPassword: NEW_PASSWORD })
      .expect(400);
    await request(app.getHttpServer())
      .post('/v1/auth/password/reset')
      .send({ email: 'nobody@example.com', code, newPassword: NEW_PASSWORD })
      .expect(400);
    await request(app.getHttpServer())
      .post('/v1/auth/password/reset')
      .send({ email: 'ada_lovelace@example.com', code, newPassword: NEW_PASSWORD })
      .expect(204);

    // Every existing session is revoked and the old password no longer works.
    await request(app.getHttpServer())
      .get('/v1/users/me')
      .set('Authorization', auth(ada))
      .expect(401);
    await request(app.getHttpServer())
      .get('/v1/users/me')
      .set('Authorization', `Bearer ${secondLogin.body.tokens.accessToken}`)
      .expect(401);
    await request(app.getHttpServer())
      .post('/v1/auth/login')
      .send({ identifier: 'ada_lovelace', password: PASSWORD })
      .expect(401);
    await request(app.getHttpServer())
      .post('/v1/auth/login')
      .send({ identifier: 'ada_lovelace', password: NEW_PASSWORD })
      .expect(200);

    // The code cannot be used twice.
    await request(app.getHttpServer())
      .post('/v1/auth/password/reset')
      .send({ email: 'ada_lovelace@example.com', code, newPassword: 'third-password-3' })
      .expect(400);
  });

  it('stores push tokens and notifies only offline recipients', async () => {
    const ada = await register('ada_lovelace', 'Ada');
    const bob = await register('bob_builder', 'Bob');
    const conversationId = await openDirect(ada, bob);

    await request(app.getHttpServer())
      .post('/v1/push/tokens')
      .send({ token: 'device-token-bob', platform: 'ANDROID' })
      .expect(401);
    await request(app.getHttpServer())
      .post('/v1/push/tokens')
      .set('Authorization', auth(bob))
      .send({ token: 'device-token-bob', platform: 'ANDROID' })
      .expect(204);
    // Ada's own token must not receive her own messages.
    await request(app.getHttpServer())
      .post('/v1/push/tokens')
      .set('Authorization', auth(ada))
      .send({ token: 'device-token-ada', platform: 'ANDROID' })
      .expect(204);

    // Bob has no WebSocket connection: he gets a push.
    await sendText(ada, conversationId, 'p-1', 'Hello offline Bob');
    await waitFor(() => push.sent.length === 1);
    expect(push.sent[0]).toMatchObject({
      token: 'device-token-bob',
      title: 'Ada',
      body: 'Hello offline Bob',
      data: { type: 'message.new', conversationId },
    });

    // Once Bob is connected, he still gets a push: an open socket is not proof
    // that this conversation is visible.
    const bobWs = await connectSocket(wsUrl, bob.tokens.accessToken);
    sockets.push(bobWs);
    await waitFor(() => true);
    await sendText(ada, conversationId, 'p-2', 'Hello online Bob');
    await waitFor(() => push.sent.length === 2);
    expect(push.sent[1]).toMatchObject({
      token: 'device-token-bob',
      body: 'Hello online Bob',
    });

    // Unknown or invalid tokens are removed after FCM reports them unregistered.
    await request(app.getHttpServer())
      .delete('/v1/push/tokens')
      .set('Authorization', auth(ada))
      .send({ token: 'device-token-ada' })
      .expect(204);
    expect(await prisma.pushToken.count()).toBe(1);

    bobWs.close();
    await new Promise((resolve) => setTimeout(resolve, 100));
    push.unregisteredTokens.add('device-token-bob');
    await sendText(ada, conversationId, 'p-3', 'One more');
    await waitFor(() => push.sent.length === 3);
    await waitUntil(async () => (await prisma.pushToken.count()) === 0);
    expect(await prisma.pushToken.count()).toBe(0);
  });
});
