import { INestApplication, ValidationPipe } from '@nestjs/common';
import { Test } from '@nestjs/testing';
import request from 'supertest';
import { AppModule } from '../src/app.module';
import { PrismaService } from '../src/prisma/prisma.service';
import { PUSH_TRANSPORT, PushMessage, PushResult, PushTransport } from '../src/push/push.service';
import { SMS_TRANSPORT, SmsMessage, SmsTransport } from '../src/sms/sms.service';
import { RunningTestDb, startTestDb } from './embedded-db';

interface AuthBody {
  user: { id: string; username: string; email: string; displayName: string };
  tokens: { accessToken: string; refreshToken: string };
}

class RecordingPushTransport implements PushTransport {
  readonly sent: PushMessage[] = [];
  async send(message: PushMessage): Promise<PushResult> {
    this.sent.push(message);
    return { token: message.token, ok: true, unregistered: false };
  }
}

class RecordingSmsTransport implements SmsTransport {
  readonly sent: SmsMessage[] = [];
  async send(message: SmsMessage): Promise<void> {
    this.sent.push(message);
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

/**
 * Phase 10 integration check: one journey that crosses profile, chat,
 * reporting, moderation, appeals, stealth push and Emergency SOS.
 */
describe('Phase 10: full user journey across features (e2e)', () => {
  let db: RunningTestDb;
  let app: INestApplication;
  let prisma: PrismaService;
  const push = new RecordingPushTransport();
  const sms = new RecordingSmsTransport();
  const previousModeration = process.env.MODERATION_EMAILS;

  beforeAll(async () => {
    process.env.MODERATION_EMAILS = 'mod@example.com';
    db = await startTestDb();
    const moduleRef = await Test.createTestingModule({ imports: [AppModule] })
      .overrideProvider(PUSH_TRANSPORT)
      .useValue(push)
      .overrideProvider(SMS_TRANSPORT)
      .useValue(sms)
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
    if (previousModeration === undefined) delete process.env.MODERATION_EMAILS;
    else process.env.MODERATION_EMAILS = previousModeration;
  });

  beforeEach(async () => {
    push.sent.length = 0;
    sms.sent.length = 0;
    await prisma.sosEvent.deleteMany();
    await prisma.emergencyContact.deleteMany();
    await prisma.appeal.deleteMany();
    await prisma.report.deleteMany();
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

  const register = async (
    username: string,
    displayName = username,
    email = `${username}@example.com`,
  ): Promise<AuthBody> => {
    const res = await request(app.getHttpServer())
      .post('/v1/auth/register')
      .send({
        email,
        username,
        displayName,
        password: PASSWORD,
        device: { name: 'Test device', platform: 'ANDROID' },
      })
      .expect(201);
    return res.body as AuthBody;
  };

  const auth = (body: AuthBody) => `Bearer ${body.tokens.accessToken}`;
  const server = () => app.getHttpServer();

  it('runs profile, chat, report, appeal, stealth push and SOS in one journey', async () => {
    await request(server()).get('/v1/health').expect(200);

    const ada = await register('ada_lovelace', 'Ada');
    const bob = await register('bob_builder', 'Bob');
    const mod = await register('moderator', 'Mod', 'mod@example.com');

    // Profile studio: Ada saves an avatar and a pet.
    const avatar = { background: 'plum', body: 'gold', eyes: 'star', accessory: 'crown' };
    const pet = { species: 'dragon', color: 'turquoise', accessory: 'sparkle', name: 'Spark' };
    await request(server())
      .patch('/v1/users/me')
      .set('Authorization', auth(ada))
      .send({ displayName: 'Ada L.', avatarConfig: avatar, pet })
      .expect(200);

    // Bob opens a chat and sees Ada's avatar choices on the peer.
    const direct = await request(server())
      .post('/v1/conversations')
      .set('Authorization', auth(bob))
      .send({ username: 'ada_lovelace' })
      .expect(201);
    const conversationId = direct.body.id as string;
    expect(direct.body.peer).toMatchObject({ displayName: 'Ada L.', avatarConfig: avatar });

    // Message flow: send, read, edit, delete.
    const sent = await request(server())
      .post(`/v1/conversations/${conversationId}/messages`)
      .set('Authorization', auth(bob))
      .send({ clientMessageId: 'flow-1', body: 'First draft' })
      .expect(201);
    const messageId = sent.body.id as string;
    await request(server())
      .post(`/v1/conversations/${conversationId}/read`)
      .set('Authorization', auth(ada))
      .send({ upToSeq: sent.body.seq })
      .expect(200);
    await request(server())
      .patch(`/v1/conversations/${conversationId}/messages/${messageId}`)
      .set('Authorization', auth(bob))
      .send({ body: 'Mean message' })
      .expect(200);
    // Deleted messages are hidden from history but still exist for reports.
    await request(server())
      .delete(`/v1/conversations/${conversationId}/messages/${messageId}`)
      .set('Authorization', auth(bob))
      .expect(204);

    // Report -> moderation decision -> appeal -> appeal decision.
    const reportRes = await request(server())
      .post('/v1/reports')
      .set('Authorization', auth(ada))
      .send({ reason: 'HARASSMENT', messageId, conversationId, details: 'From integration flow' })
      .expect(201);
    const reportId = reportRes.body.id as string;
    await request(server())
      .post(`/v1/moderation/reports/${reportId}/resolve`)
      .set('Authorization', auth(mod))
      .send({ status: 'RESOLVED', note: 'Confirmed' })
      .expect(200);
    const appealRes = await request(server())
      .post('/v1/appeals')
      .set('Authorization', auth(bob))
      .send({ reportId, text: 'The message was a joke between friends.' })
      .expect(201);
    await request(server())
      .post(`/v1/moderation/appeals/${appealRes.body.id}/resolve`)
      .set('Authorization', auth(mod))
      .send({ status: 'ACCEPTED', note: 'Reduced' })
      .expect(200);
    const myReports = await request(server())
      .get('/v1/reports/me')
      .set('Authorization', auth(ada))
      .expect(200);
    expect(myReports.body[0]).toMatchObject({ id: reportId, status: 'RESOLVED' });

    // Stealth push: Bob turns it on, then Ada sends a message.
    await request(server())
      .post('/v1/push/tokens')
      .set('Authorization', auth(bob))
      .send({ token: 'bob-web-android', platform: 'ANDROID' })
      .expect(204);
    await request(server())
      .patch('/v1/users/me/notifications')
      .set('Authorization', auth(bob))
      .send({ stealthEnabled: true })
      .expect(200);
    await request(server())
      .post(`/v1/conversations/${conversationId}/messages`)
      .set('Authorization', auth(ada))
      .send({ clientMessageId: 'flow-2', body: 'After stealth' })
      .expect(201);
    await waitFor(() => push.sent.length >= 1);
    const lastPush = push.sent[push.sent.length - 1];
    expect(lastPush).toMatchObject({ token: 'bob-web-android', title: 'NEMOTEX', body: 'New message' });

    // Emergency SOS: Ada saves a contact and triggers one alert with location.
    await request(server())
      .post('/v1/sos/contacts')
      .set('Authorization', auth(ada))
      .send({ name: 'Mom', phone: '+15551230001' })
      .expect(201);
    const sos = await request(server())
      .post('/v1/sos/trigger')
      .set('Authorization', auth(ada))
      .send({ message: 'Please call me', latitude: 51.5, longitude: -0.12 })
      .expect(200);
    expect(sos.body).toMatchObject({ contactsNotified: 1, totalContacts: 1 });
    expect(sms.sent).toHaveLength(1);
    expect(sms.sent[0].to).toBe('+15551230001');
    expect(sms.sent[0].text).toContain('Please call me');
    expect(sms.sent[0].text).toContain('maps.google.com');

    // Sign-out ends the session; protected routes answer 401 again.
    await request(server())
      .post('/v1/auth/logout')
      .set('Authorization', auth(ada))
      .expect(204);
    await request(server())
      .get('/v1/users/me')
      .set('Authorization', auth(ada))
      .expect(401);
  });
});
