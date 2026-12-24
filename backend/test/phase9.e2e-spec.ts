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
  failFor: string | null = null;

  async send(message: SmsMessage): Promise<void> {
    this.sent.push(message);
    if (this.failFor && message.to === this.failFor) {
      throw new Error('SMS rejected');
    }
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

describe('Phase 9: stealth, reports, appeals and SOS (e2e)', () => {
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
    sms.failFor = null;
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

  const openDirect = async (a: AuthBody, b: AuthBody): Promise<string> => {
    const res = await request(server())
      .post('/v1/conversations')
      .set('Authorization', auth(a))
      .send({ username: b.user.username })
      .expect(201);
    return res.body.id as string;
  };

  const sendMessage = async (from: AuthBody, conversationId: string, body: string) => {
    const res = await request(server())
      .post(`/v1/conversations/${conversationId}/messages`)
      .set('Authorization', auth(from))
      .send({ clientMessageId: `c-${Math.random().toString(36).slice(2)}`, body })
      .expect(201);
    return res.body as { id: string };
  };

  it('stealth mode hides sender names and text from push notifications', async () => {
    const ada = await register('ada_lovelace', 'Ada');
    const bob = await register('bob_builder', 'Bob');
    const conversationId = await openDirect(ada, bob);
    await request(server())
      .post('/v1/push/tokens')
      .set('Authorization', auth(bob))
      .send({ token: 'bob-device', platform: 'ANDROID' })
      .expect(204);

    const on = await request(server())
      .patch('/v1/users/me/notifications')
      .set('Authorization', auth(bob))
      .send({ stealthEnabled: true })
      .expect(200);
    expect(on.body).toEqual({ pushEnabled: true, previewEnabled: true, stealthEnabled: true });

    await sendMessage(ada, conversationId, 'Secret dinner plan');
    await waitFor(() => push.sent.length === 1);
    expect(push.sent[0]).toMatchObject({
      token: 'bob-device',
      title: 'NEMOTEX',
      body: 'New message',
    });
    expect(push.sent[0].title).not.toContain('Ada');
    expect(push.sent[0].body).not.toContain('Secret');

    // Turning stealth off shows the sender and text again.
    await request(server())
      .patch('/v1/users/me/notifications')
      .set('Authorization', auth(bob))
      .send({ stealthEnabled: false })
      .expect(200)
      .expect({ pushEnabled: true, previewEnabled: true, stealthEnabled: false });
    await sendMessage(ada, conversationId, 'Visible dinner plan');
    await waitFor(() => push.sent.length === 2);
    expect(push.sent[1].title).toBe('Ada');
    expect(push.sent[1].body).toBe('Visible dinner plan');
  });

  it('reports messages and users, lets people appeal, and gates moderation', async () => {
    const ada = await register('ada_lovelace', 'Ada');
    const bob = await register('bob_builder', 'Bob');
    const carol = await register('carol_singer', 'Carol');
    const mod = await register('moderator', 'Mod', 'mod@example.com');
    const conversationId = await openDirect(ada, bob);
    const bobMessage = await sendMessage(bob, conversationId, 'Mean words');
    const adaMessage = await sendMessage(ada, conversationId, 'My own message');

    // Input checks.
    await request(server()).post('/v1/reports').send({ reason: 'SPAM' }).expect(401);
    await request(server())
      .post('/v1/reports')
      .set('Authorization', auth(ada))
      .send({ reason: 'SPAM' })
      .expect(400);
    await request(server())
      .post('/v1/reports')
      .set('Authorization', auth(ada))
      .send({ reason: 'SPAM', reportedUserId: ada.user.id })
      .expect(400);
    await request(server())
      .post('/v1/reports')
      .set('Authorization', auth(ada))
      .send({ reason: 'NOT_A_REASON', reportedUserId: bob.user.id })
      .expect(400);
    await request(server())
      .post('/v1/reports')
      .set('Authorization', auth(ada))
      .send({ reason: 'SPAM', reportedUserId: bob.user.id, details: 'x'.repeat(501) })
      .expect(400);
    await request(server())
      .post('/v1/reports')
      .set('Authorization', auth(ada))
      .send({ reason: 'SPAM', reportedUserId: '00000000-0000-4000-8000-000000000000' })
      .expect(404);
    // Own messages are not reportable.
    await request(server())
      .post('/v1/reports')
      .set('Authorization', auth(ada))
      .send({ reason: 'OTHER', messageId: adaMessage.id })
      .expect(400);
    // People outside the chat get 404 for its messages.
    await request(server())
      .post('/v1/reports')
      .set('Authorization', auth(carol))
      .send({ reason: 'ABUSE', messageId: bobMessage.id })
      .expect(404);
    // A message must belong to the named chat.
    const otherChat = await openDirect(ada, carol);
    await request(server())
      .post('/v1/reports')
      .set('Authorization', auth(ada))
      .send({ reason: 'ABUSE', messageId: bobMessage.id, conversationId: otherChat })
      .expect(400);

    const filed = await request(server())
      .post('/v1/reports')
      .set('Authorization', auth(ada))
      .send({
        reason: 'HARASSMENT',
        messageId: bobMessage.id,
        details: '  mean message  ',
      })
      .expect(201);
    const report = filed.body as Record<string, unknown>;
    expect(report).toMatchObject({
      reporterId: ada.user.id,
      reportedUserId: bob.user.id,
      reportedUsername: 'bob_builder',
      reportedDisplayName: 'Bob',
      messageId: bobMessage.id,
      conversationId,
      reason: 'HARASSMENT',
      details: 'mean message',
      status: 'OPEN',
      role: 'REPORTER',
    });
    expect(report).not.toHaveProperty('email');

    // User reports also work.
    const userReport = await request(server())
      .post('/v1/reports')
      .set('Authorization', auth(ada))
      .send({ reason: 'SPAM', reportedUserId: carol.user.id })
      .expect(201);
    expect(userReport.body).toMatchObject({ reportedUserId: carol.user.id, messageId: null });

    // The reporter sees filed reports, the reported user sees reports about them.
    const adaReports = await request(server())
      .get('/v1/reports/me')
      .set('Authorization', auth(ada))
      .expect(200);
    expect(adaReports.body).toHaveLength(2);
    const bobReports = await request(server())
      .get('/v1/reports/me')
      .set('Authorization', auth(bob))
      .expect(200);
    expect(bobReports.body).toHaveLength(1);
    expect(bobReports.body[0]).toMatchObject({
      id: report.id,
      role: 'REPORTED',
      reportedUserId: bob.user.id,
    });
    const carolReports = await request(server())
      .get('/v1/reports/me')
      .set('Authorization', auth(carol))
      .expect(200);
    expect(carolReports.body).toHaveLength(1);
    expect(carolReports.body[0]).toMatchObject({ role: 'REPORTED' });

    // Appeal rules: only after a decision, only by people in the report, one open appeal.
    await request(server())
      .post('/v1/appeals')
      .set('Authorization', auth(ada))
      .send({ reportId: report.id, text: 'The report is still open' })
      .expect(400);
    await request(server())
      .post('/v1/appeals')
      .set('Authorization', auth(carol))
      .send({ reportId: report.id, text: 'I am not part of this report' })
      .expect(404);
    await request(server())
      .post('/v1/appeals')
      .set('Authorization', auth(bob))
      .send({ reportId: report.id, text: 'too short' })
      .expect(400);

    // Moderation routes need a listed moderator email.
    await request(server())
      .get('/v1/moderation/reports')
      .set('Authorization', auth(ada))
      .expect(403);
    await request(server())
      .post(`/v1/moderation/reports/${report.id}/resolve`)
      .set('Authorization', auth(bob))
      .send({ status: 'DISMISSED' })
      .expect(403);
    await request(server()).get('/v1/moderation/reports').expect(401);

    const openReports = await request(server())
      .get('/v1/moderation/reports?status=OPEN')
      .set('Authorization', auth(mod))
      .expect(200);
    expect(openReports.body).toHaveLength(2);

    const resolved = await request(server())
      .post(`/v1/moderation/reports/${report.id}/resolve`)
      .set('Authorization', auth(mod))
      .send({ status: 'RESOLVED', note: '  Confirmed abuse  ' })
      .expect(200);
    expect(resolved.body).toMatchObject({
      id: report.id,
      status: 'RESOLVED',
      resolutionNote: 'Confirmed abuse',
    });
    expect(resolved.body.resolvedAt).not.toBeNull();
    await request(server())
      .post('/v1/moderation/reports/00000000-0000-4000-8000-000000000000/resolve')
      .set('Authorization', auth(mod))
      .send({ status: 'RESOLVED' })
      .expect(404);

    // The reported user appeals the decision.
    const appealRes = await request(server())
      .post('/v1/appeals')
      .set('Authorization', auth(bob))
      .send({ reportId: report.id, text: 'Please review this decision again.' })
      .expect(201);
    const appeal = appealRes.body as Record<string, unknown>;
    expect(appeal).toMatchObject({
      userId: bob.user.id,
      reportId: report.id,
      status: 'OPEN',
      text: 'Please review this decision again.',
    });
    await request(server())
      .post('/v1/appeals')
      .set('Authorization', auth(bob))
      .send({ reportId: report.id, text: 'A second open appeal for the same report' })
      .expect(409);

    const myAppeals = await request(server())
      .get('/v1/appeals/me')
      .set('Authorization', auth(bob))
      .expect(200);
    expect(myAppeals.body).toHaveLength(1);

    const openAppeals = await request(server())
      .get('/v1/moderation/appeals?status=OPEN')
      .set('Authorization', auth(mod))
      .expect(200);
    expect(openAppeals.body).toHaveLength(1);
    const decided = await request(server())
      .post(`/v1/moderation/appeals/${appeal.id}/resolve`)
      .set('Authorization', auth(mod))
      .send({ status: 'ACCEPTED', note: 'Reviewed by a second moderator' })
      .expect(200);
    expect(decided.body).toMatchObject({
      id: appeal.id,
      status: 'ACCEPTED',
      resolutionNote: 'Reviewed by a second moderator',
    });
    expect(decided.body.resolvedAt).not.toBeNull();
    await request(server())
      .post('/v1/moderation/appeals/00000000-0000-4000-8000-000000000000/resolve')
      .set('Authorization', auth(mod))
      .send({ status: 'REJECTED' })
      .expect(404);

    // A resolved report can be appealed again only after an earlier appeal closed.
    await request(server())
      .post('/v1/appeals')
      .set('Authorization', auth(ada))
      .send({ reportId: report.id, text: 'I also want this looked at again.' })
      .expect(201);
  });

  it('saves emergency contacts and sends SOS SMS alerts with location', async () => {
    const ada = await register('ada_lovelace', 'Ada');
    const bob = await register('bob_builder', 'Bob');

    await request(server()).get('/v1/sos/contacts').expect(401);
    await request(server())
      .get('/v1/sos/contacts')
      .set('Authorization', auth(ada))
      .expect(200)
      .expect([]);
    // SOS without a contact is refused.
    await request(server())
      .post('/v1/sos/trigger')
      .set('Authorization', auth(ada))
      .send({ message: 'Help' })
      .expect(400);

    await request(server())
      .post('/v1/sos/contacts')
      .set('Authorization', auth(ada))
      .send({ name: 'Mom', phone: '555-1234' })
      .expect(400);
    await request(server())
      .post('/v1/sos/contacts')
      .set('Authorization', auth(ada))
      .send({ name: '', phone: '+15551230001' })
      .expect(400);
    const first = await request(server())
      .post('/v1/sos/contacts')
      .set('Authorization', auth(ada))
      .send({ name: '  Mom  ', phone: ' +15551230001 ' })
      .expect(201);
    expect(first.body).toMatchObject({ name: 'Mom', phone: '+15551230001' });
    await request(server())
      .post('/v1/sos/contacts')
      .set('Authorization', auth(ada))
      .send({ name: 'Mom again', phone: '+15551230001' })
      .expect(409);
    for (let i = 2; i <= 5; i += 1) {
      await request(server())
        .post('/v1/sos/contacts')
        .set('Authorization', auth(ada))
        .send({ name: `Contact ${i}`, phone: `+1555123000${i}` })
        .expect(201);
    }
    // Six contacts is the limit.
    await request(server())
      .post('/v1/sos/contacts')
      .set('Authorization', auth(ada))
      .send({ name: 'One too many', phone: '+15551230009' })
      .expect(400);

    // Only the owner can remove a contact.
    await request(server())
      .delete(`/v1/sos/contacts/${first.body.id}`)
      .set('Authorization', auth(bob))
      .expect(404);
    await request(server())
      .delete(`/v1/sos/contacts/${first.body.id}`)
      .set('Authorization', auth(ada))
      .expect(204);
    const contacts = await request(server())
      .get('/v1/sos/contacts')
      .set('Authorization', auth(ada))
      .expect(200);
    expect(contacts.body).toHaveLength(4);

    // Coordinates must come together.
    await request(server())
      .post('/v1/sos/trigger')
      .set('Authorization', auth(ada))
      .send({ latitude: 51.5 })
      .expect(400);

    const triggered = await request(server())
      .post('/v1/sos/trigger')
      .set('Authorization', auth(ada))
      .send({ message: '  Need help now  ', latitude: 51.5, longitude: -0.12 })
      .expect(200);
    expect(triggered.body).toMatchObject({ contactsNotified: 4, totalContacts: 4 });
    expect(sms.sent).toHaveLength(4);
    expect(sms.sent[0].to).toBe('+15551230002');
    expect(sms.sent[0].text).toContain('NEMOTEX SOS alert from Ada.');
    expect(sms.sent[0].text).toContain('Need help now');
    expect(sms.sent[0].text).toContain('https://maps.google.com/?q=51.5,-0.12');

    // A failing SMS does not stop the other alerts; the count is reported.
    sms.sent.length = 0;
    sms.failFor = '+15551230003';
    const partial = await request(server())
      .post('/v1/sos/trigger')
      .set('Authorization', auth(ada))
      .send({})
      .expect(200);
    expect(partial.body).toMatchObject({ contactsNotified: 3, totalContacts: 4 });
    expect(sms.sent.every((row) => row.text.includes('Location is not available.'))).toBe(true);

    // Events are stored per user.
    expect(await prisma.sosEvent.count({ where: { userId: ada.user.id } })).toBe(2);
    expect(
      await prisma.sosEvent.count({ where: { userId: ada.user.id, contactsNotified: 3 } }),
    ).toBe(1);
  });
});
