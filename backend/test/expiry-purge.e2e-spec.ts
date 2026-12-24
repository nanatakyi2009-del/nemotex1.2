import { INestApplication, ValidationPipe } from '@nestjs/common';
import { Test } from '@nestjs/testing';
import { existsSync, rmSync } from 'node:fs';
import path from 'node:path';
import request from 'supertest';
import { AppModule } from '../src/app.module';
import { PrismaService } from '../src/prisma/prisma.service';
import { RunningTestDb, startTestDb } from './embedded-db';

interface AuthBody {
  user: { id: string; username: string };
  tokens: { accessToken: string; refreshToken: string };
}

interface MessageBody {
  id: string;
  clientMessageId: string;
  expiresAt: string | null;
}

const PASSWORD = 'correct-horse-9';
const PNG_BYTES = Buffer.concat([
  Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
  Buffer.from('fake png payload for tests'),
]);

async function waitUntil(check: () => Promise<boolean>, timeoutMs = 3000): Promise<void> {
  const start = Date.now();
  while (!(await check())) {
    if (Date.now() - start > timeoutMs) throw new Error('Timed out waiting for condition');
    await new Promise((resolve) => setTimeout(resolve, 25));
  }
}

describe('Expired message background purge (e2e)', () => {
  let db: RunningTestDb;
  let app: INestApplication;
  let prisma: PrismaService;
  let mediaDir: string;
  const previousInterval = process.env.MESSAGE_PURGE_INTERVAL_MS;

  beforeAll(async () => {
    mediaDir = process.env.MEDIA_DIR ?? '/tmp/nemotex-media-test';
    rmSync(mediaDir, { recursive: true, force: true });
    // Use a short interval so the background job runs during the test.
    process.env.MESSAGE_PURGE_INTERVAL_MS = '100';
    db = await startTestDb();
    const moduleRef = await Test.createTestingModule({ imports: [AppModule] }).compile();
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
    if (previousInterval === undefined) delete process.env.MESSAGE_PURGE_INTERVAL_MS;
    else process.env.MESSAGE_PURGE_INTERVAL_MS = previousInterval;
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

  it('deletes expired messages and their files without a read request', async () => {
    const ada = await register('ada_lovelace');
    const bob = await register('bob_builder');
    const direct = await request(app.getHttpServer())
      .post('/v1/conversations')
      .set('Authorization', auth(ada))
      .send({ username: bob.user.username })
      .expect(201);
    const conversationId = direct.body.id as string;

    // Turn on disappearing messages so new messages get an expiry time.
    await request(app.getHttpServer())
      .patch(`/v1/conversations/${conversationId}`)
      .set('Authorization', auth(ada))
      .send({ disappearingSeconds: 3600 })
      .expect(200);

    const plain = await request(app.getHttpServer())
      .post(`/v1/conversations/${conversationId}/messages`)
      .set('Authorization', auth(ada))
      .send({ clientMessageId: 'purge-1', body: 'Will expire' })
      .expect(201);
    expect((plain.body as MessageBody).expiresAt).not.toBeNull();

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
      .send({ clientMessageId: 'purge-2', attachmentId, body: 'Photo' })
      .expect(201);
    const attachment = await prisma.mediaAttachment.findUniqueOrThrow({
      where: { id: attachmentId },
    });
    const filePath = path.join(mediaDir, attachment.storageKey);
    expect(existsSync(filePath)).toBe(true);

    // A message that never expires must survive the job.
    const permanent = await prisma.message.create({
      data: {
        conversationId,
        senderId: ada.user.id,
        clientMessageId: 'purge-keep',
        body: 'Stays forever',
        expiresAt: null,
      },
    });

    // Move both expiring messages into the past. Nobody reads the chat.
    const past = new Date(Date.now() - 1000);
    await prisma.message.updateMany({
      where: { id: { in: [(plain.body as MessageBody).id, (withImage.body as MessageBody).id] } },
      data: { expiresAt: past },
    });

    await waitUntil(async () => (await prisma.message.count()) === 1);

    const remaining = await prisma.message.findMany({ select: { id: true } });
    expect(remaining.map((m) => m.id)).toEqual([permanent.id]);
    expect(await prisma.mediaAttachment.count()).toBe(0);
    expect(existsSync(filePath)).toBe(false);
    await request(app.getHttpServer())
      .get(`/v1/media/${attachmentId}`)
      .set('Authorization', auth(bob))
      .expect(404);
  });
});
