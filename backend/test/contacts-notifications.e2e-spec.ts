import { INestApplication, ValidationPipe } from '@nestjs/common';
import { Test } from '@nestjs/testing';
import { rmSync } from 'node:fs';
import request from 'supertest';
import { AppModule } from '../src/app.module';
import { PrismaService } from '../src/prisma/prisma.service';
import { PUSH_TRANSPORT, PushMessage, PushResult, PushTransport } from '../src/push/push.service';
import { RunningTestDb, startTestDb } from './embedded-db';

interface AuthBody {
  user: { id: string; username: string; email: string; displayName: string };
  tokens: { accessToken: string; refreshToken: string };
}

interface ContactBody {
  userId: string;
  username: string;
  displayName: string;
  avatarUrl: string | null;
  addedAt: string;
}

class RecordingPushTransport implements PushTransport {
  readonly sent: PushMessage[] = [];

  async send(message: PushMessage): Promise<PushResult> {
    this.sent.push(message);
    return { token: message.token, ok: true, unregistered: false };
  }
}

const PASSWORD = 'correct-horse-9';

async function waitFor(check: () => boolean, timeoutMs = 2000): Promise<void> {
  const start = Date.now();
  while (!check()) {
    if (Date.now() - start > timeoutMs) throw new Error('Timed out waiting for condition');
    await new Promise((resolve) => setTimeout(resolve, 20));
  }
}

describe('Phase 5a: contacts, user search and notification settings (e2e)', () => {
  let db: RunningTestDb;
  let app: INestApplication;
  let prisma: PrismaService;
  const push = new RecordingPushTransport();

  beforeAll(async () => {
    rmSync(process.env.MEDIA_DIR ?? '/tmp/nemotex-media-test', { recursive: true, force: true });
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
    prisma = app.get(PrismaService);
  });

  afterAll(async () => {
    await app?.close();
    await db?.stop();
  });

  beforeEach(async () => {
    push.sent.length = 0;
    await prisma.notificationSetting.deleteMany();
    await prisma.contact.deleteMany();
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

  it('searches users by username without email and without the caller', async () => {
    const ada = await register('ada_lovelace', 'Ada');
    const bob = await register('bob_builder', 'Bob');
    await register('bobby_tables', 'Bobby');

    await request(app.getHttpServer())
      .get('/v1/users/search?q=bob')
      .expect(401);
    // Too short or invalid characters are rejected.
    await request(app.getHttpServer())
      .get('/v1/users/search?q=b')
      .set('Authorization', auth(ada))
      .expect(400);
    await request(app.getHttpServer())
      .get('/v1/users/search?q=BOB!')
      .set('Authorization', auth(ada))
      .expect(400);

    const result = await request(app.getHttpServer())
      .get('/v1/users/search?q=%20BOB%20')
      .set('Authorization', auth(ada))
      .expect(200);
    const rows = result.body as Array<Record<string, unknown>>;
    expect(rows.map((row) => row.username)).toEqual(['bob_builder', 'bobby_tables']);
    expect(rows[0]).toMatchObject({
      id: bob.user.id,
      username: 'bob_builder',
      displayName: 'Bob',
    });
    for (const row of rows) {
      expect(row).not.toHaveProperty('email');
      expect(row).not.toHaveProperty('passwordHash');
    }

    // The caller never appears in their own search results.
    const own = await request(app.getHttpServer())
      .get('/v1/users/search?q=ada')
      .set('Authorization', auth(ada))
      .expect(200);
    expect((own.body as unknown[]).length).toBe(0);
  });

  it('adds, lists and removes personal contacts', async () => {
    const ada = await register('ada_lovelace', 'Ada');
    const bob = await register('bob_builder', 'Bob');
    const carol = await register('carol_singer', 'Carol');

    await request(app.getHttpServer())
      .get('/v1/contacts')
      .set('Authorization', auth(ada))
      .expect(200)
      .expect([]);
    expect(
      (await request(app.getHttpServer()).post('/v1/contacts').send({ username: 'bob_builder' }))
        .status,
    ).toBe(401);

    // Invalid, own and unknown usernames are refused.
    await request(app.getHttpServer())
      .post('/v1/contacts')
      .set('Authorization', auth(ada))
      .send({ username: 'X' })
      .expect(400);
    await request(app.getHttpServer())
      .post('/v1/contacts')
      .set('Authorization', auth(ada))
      .send({ username: 'ada_lovelace' })
      .expect(400);
    await request(app.getHttpServer())
      .post('/v1/contacts')
      .set('Authorization', auth(ada))
      .send({ username: 'nobody_here' })
      .expect(404);

    const added = await request(app.getHttpServer())
      .post('/v1/contacts')
      .set('Authorization', auth(ada))
      .send({ username: ' BOB_BUILDER ' })
      .expect(201);
    expect(added.body as ContactBody).toMatchObject({
      userId: bob.user.id,
      username: 'bob_builder',
      displayName: 'Bob',
      avatarUrl: null,
    });
    expect(added.body).not.toHaveProperty('email');
    await request(app.getHttpServer())
      .post('/v1/contacts')
      .set('Authorization', auth(ada))
      .send({ username: 'bob_builder' })
      .expect(409);

    await request(app.getHttpServer())
      .post('/v1/contacts')
      .set('Authorization', auth(ada))
      .send({ username: 'carol_singer' })
      .expect(201);

    const list = await request(app.getHttpServer())
      .get('/v1/contacts')
      .set('Authorization', auth(ada))
      .expect(200);
    expect((list.body as ContactBody[]).map((c) => c.username)).toEqual([
      'bob_builder',
      'carol_singer',
    ]);

    // A contact is personal: Bob does not get Ada in his list.
    const bobList = await request(app.getHttpServer())
      .get('/v1/contacts')
      .set('Authorization', auth(bob))
      .expect(200);
    expect((bobList.body as unknown[]).length).toBe(0);

    // Only the owner can remove their own entry; unknown IDs give 404.
    await request(app.getHttpServer())
      .delete(`/v1/contacts/${carol.user.id}`)
      .set('Authorization', auth(bob))
      .expect(404);
    await request(app.getHttpServer())
      .delete(`/v1/contacts/${carol.user.id}`)
      .set('Authorization', auth(ada))
      .expect(204);
    await request(app.getHttpServer())
      .delete(`/v1/contacts/${carol.user.id}`)
      .set('Authorization', auth(ada))
      .expect(404);
    await request(app.getHttpServer())
      .delete('/v1/contacts/not-a-uuid')
      .set('Authorization', auth(ada))
      .expect(400);
    const after = await request(app.getHttpServer())
      .get('/v1/contacts')
      .set('Authorization', auth(ada))
      .expect(200);
    expect((after.body as ContactBody[]).map((c) => c.username)).toEqual(['bob_builder']);
  });

  it('stores notification settings with defaults when no row exists', async () => {
    const ada = await register('ada_lovelace', 'Ada');

    await request(app.getHttpServer())
      .get('/v1/users/me/notifications')
      .set('Authorization', auth(ada))
      .expect(200)
      .expect({ pushEnabled: true, previewEnabled: true, stealthEnabled: false });

    // Omitted fields keep their value; an empty change is rejected.
    await request(app.getHttpServer())
      .patch('/v1/users/me/notifications')
      .set('Authorization', auth(ada))
      .send({})
      .expect(400);
    await request(app.getHttpServer())
      .patch('/v1/users/me/notifications')
      .set('Authorization', auth(ada))
      .send({ pushEnabled: 'yes' })
      .expect(400);
    await request(app.getHttpServer())
      .patch('/v1/users/me/notifications')
      .set('Authorization', auth(ada))
      .send({ pushEnabled: false, unknown: true })
      .expect(400);

    await request(app.getHttpServer())
      .patch('/v1/users/me/notifications')
      .set('Authorization', auth(ada))
      .send({ pushEnabled: false })
      .expect(200)
      .expect({ pushEnabled: false, previewEnabled: true, stealthEnabled: false });
    await request(app.getHttpServer())
      .get('/v1/users/me/notifications')
      .set('Authorization', auth(ada))
      .expect(200)
      .expect({ pushEnabled: false, previewEnabled: true, stealthEnabled: false });
    await request(app.getHttpServer())
      .patch('/v1/users/me/notifications')
      .set('Authorization', auth(ada))
      .send({ previewEnabled: false })
      .expect(200)
      .expect({ pushEnabled: false, previewEnabled: false, stealthEnabled: false });
    await request(app.getHttpServer())
      .patch('/v1/users/me/notifications')
      .set('Authorization', auth(ada))
      .send({ pushEnabled: true, previewEnabled: true })
      .expect(200)
      .expect({ pushEnabled: true, previewEnabled: true, stealthEnabled: false });
  });

  it('respects push and preview settings when notifying offline users', async () => {
    const ada = await register('ada_lovelace', 'Ada');
    const bob = await register('bob_builder', 'Bob');
    const direct = await request(app.getHttpServer())
      .post('/v1/conversations')
      .set('Authorization', auth(ada))
      .send({ username: bob.user.username })
      .expect(201);
    const conversationId = direct.body.id as string;

    await request(app.getHttpServer())
      .post('/v1/push/tokens')
      .set('Authorization', auth(bob))
      .send({ token: 'device-token-bob', platform: 'ANDROID' })
      .expect(204);

    const send = async (clientMessageId: string, body: string) => {
      await request(app.getHttpServer())
        .post(`/v1/conversations/${conversationId}/messages`)
        .set('Authorization', auth(ada))
        .send({ clientMessageId, body })
        .expect(201);
    };

    // Push off: no notification is sent.
    await request(app.getHttpServer())
      .patch('/v1/users/me/notifications')
      .set('Authorization', auth(bob))
      .send({ pushEnabled: false })
      .expect(200);
    await send('n-1', 'Hidden from push');
    await new Promise((resolve) => setTimeout(resolve, 100));
    expect(push.sent).toHaveLength(0);

    // Push on, preview off: the push hides the message text.
    await request(app.getHttpServer())
      .patch('/v1/users/me/notifications')
      .set('Authorization', auth(bob))
      .send({ pushEnabled: true, previewEnabled: false })
      .expect(200);
    await send('n-2', 'Secret text');
    await waitFor(() => push.sent.length === 1);
    expect(push.sent[0]).toMatchObject({
      token: 'device-token-bob',
      title: 'Ada',
      body: 'New message',
      data: { type: 'message.new', conversationId },
    });
    expect(push.sent[0].body).not.toContain('Secret text');

    // Preview on again: the push shows the text.
    await request(app.getHttpServer())
      .patch('/v1/users/me/notifications')
      .set('Authorization', auth(bob))
      .send({ previewEnabled: true })
      .expect(200);
    await send('n-3', 'Visible text');
    await waitFor(() => push.sent.length === 2);
    expect(push.sent[1].body).toBe('Visible text');
  });
});
