import { INestApplication, ValidationPipe } from '@nestjs/common';
import { Test } from '@nestjs/testing';
import { rmSync } from 'node:fs';
import request from 'supertest';
import { AppModule } from '../src/app.module';
import { EMAIL_TRANSPORT, EmailMessage, EmailTransport } from '../src/email/email.service';
import { PrismaService } from '../src/prisma/prisma.service';
import { SMS_TRANSPORT, SmsMessage, SmsTransport } from '../src/sms/sms.service';
import { RunningTestDb, startTestDb } from './embedded-db';

interface AuthBody {
  user: {
    id: string;
    email: string;
    phone: string | null;
    username: string;
    emailVerified: boolean;
  };
  tokens: { accessToken: string; refreshToken: string };
}

class RecordingEmailTransport implements EmailTransport {
  readonly sent: EmailMessage[] = [];
  fail = false;

  async send(message: EmailMessage): Promise<void> {
    if (this.fail) throw new Error('Email provider is down');
    this.sent.push(message);
  }

  lastCodeFor(to: string): string {
    const message = [...this.sent].reverse().find((m) => m.to === to);
    const match = message?.text.match(/code is ([A-Z0-9]+)/);
    if (!match) throw new Error(`No email code found for ${to}`);
    return match[1];
  }
}

class RecordingSmsTransport implements SmsTransport {
  readonly sent: SmsMessage[] = [];
  fail = false;

  async send(message: SmsMessage): Promise<void> {
    if (this.fail) throw new Error('SMS provider is down');
    this.sent.push(message);
  }

  lastCodeFor(to: string): string {
    const message = [...this.sent].reverse().find((m) => m.to === to);
    const match = message?.text.match(/code is ([A-Z0-9]+)/);
    if (!match) throw new Error(`No SMS code found for ${to}`);
    return match[1];
  }
}

const PASSWORD = 'correct-horse-9';

describe('Phase 5b: SMS fallback for verification codes (e2e)', () => {
  let db: RunningTestDb;
  let app: INestApplication;
  let prisma: PrismaService;
  const email = new RecordingEmailTransport();
  const sms = new RecordingSmsTransport();

  beforeAll(async () => {
    rmSync(process.env.MEDIA_DIR ?? '/tmp/nemotex-media-test', { recursive: true, force: true });
    db = await startTestDb();
    const moduleRef = await Test.createTestingModule({ imports: [AppModule] })
      .overrideProvider(EMAIL_TRANSPORT)
      .useValue(email)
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
  });

  beforeEach(async () => {
    email.sent.length = 0;
    email.fail = false;
    sms.sent.length = 0;
    sms.fail = false;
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
    options: { phone?: string; displayName?: string } = {},
  ): Promise<AuthBody> => {
    const res = await request(app.getHttpServer())
      .post('/v1/auth/register')
      .send({
        email: `${username}@example.com`,
        username,
        displayName: options.displayName ?? username,
        password: PASSWORD,
        ...(options.phone ? { phone: options.phone } : {}),
        device: { name: 'Test device', platform: 'ANDROID' },
      })
      .expect(201);
    return res.body as AuthBody;
  };

  const auth = (body: AuthBody) => `Bearer ${body.tokens.accessToken}`;

  it('falls back to SMS when email delivery fails, and verifies with the SMS code', async () => {
    email.fail = true;
    const ada = await register('ada_lovelace', { phone: '+15551230001' });
    expect(ada.user.phone).toBe('+15551230001');
    expect(ada.user.emailVerified).toBe(false);
    expect(email.sent).toHaveLength(0);

    // The code was issued for the email token, then sent by SMS instead.
    expect(sms.sent).toHaveLength(1);
    expect(sms.sent[0].to).toBe('+15551230001');
    const code = sms.lastCodeFor('+15551230001');
    expect(code).toMatch(/^[0-9A-F]{10}$/);
    expect(sms.sent[0].text).toContain('NEMOTEX verification code');

    const stored = await prisma.emailToken.findFirstOrThrow({ where: { userId: ada.user.id } });
    expect(stored.codeHash).not.toBe(code);

    const verified = await request(app.getHttpServer())
      .post('/v1/auth/email/verify')
      .set('Authorization', auth(ada))
      .send({ code })
      .expect(200);
    expect(verified.body.emailVerified).toBe(true);

    // Without a phone number there is no fallback: registration still works.
    email.sent.length = 0;
    sms.sent.length = 0;
    const bob = await register('bob_builder');
    expect(bob.user.phone).toBeNull();
    expect(email.sent).toHaveLength(0);
    expect(sms.sent).toHaveLength(0);
  });

  it('sends no SMS on registration when email delivery succeeds', async () => {
    const ada = await register('ada_lovelace', { phone: '+15551230002' });
    expect(email.sent).toHaveLength(1);
    expect(sms.sent).toHaveLength(0);
    const code = email.lastCodeFor('ada_lovelace@example.com');
    await request(app.getHttpServer())
      .post('/v1/auth/email/verify')
      .set('Authorization', auth(ada))
      .send({ code })
      .expect(200);
  });

  it('requests a verification code by SMS on demand', async () => {
    const ada = await register('ada_lovelace', { phone: '+15551230003' });
    const emailCode = email.lastCodeFor('ada_lovelace@example.com');
    expect(sms.sent).toHaveLength(0);

    await request(app.getHttpServer())
      .post('/v1/auth/email/verify/request')
      .send({ channel: 'SMS' })
      .expect(401);
    await request(app.getHttpServer())
      .post('/v1/auth/email/verify/request')
      .set('Authorization', auth(ada))
      .send({ channel: 'PIGEON' })
      .expect(400);
    await request(app.getHttpServer())
      .post('/v1/auth/email/verify/request')
      .set('Authorization', auth(ada))
      .send({ channel: 'SMS', extra: true })
      .expect(400);

    await request(app.getHttpServer())
      .post('/v1/auth/email/verify/request')
      .set('Authorization', auth(ada))
      .send({ channel: 'sms' })
      .expect(204);
    expect(sms.sent).toHaveLength(1);
    const smsCode = sms.lastCodeFor('+15551230003');
    expect(smsCode).toMatch(/^[0-9A-F]{10}$/);

    // The new SMS code replaces the earlier email code.
    if (emailCode !== smsCode) {
      await request(app.getHttpServer())
        .post('/v1/auth/email/verify')
        .set('Authorization', auth(ada))
        .send({ code: emailCode })
        .expect(400);
    }
    const verified = await request(app.getHttpServer())
      .post('/v1/auth/email/verify')
      .set('Authorization', auth(ada))
      .send({ code: smsCode })
      .expect(200);
    expect(verified.body.emailVerified).toBe(true);

    // An empty or missing body still means email.
    const bob = await register('bob_builder', { phone: '+15551230004' });
    const bobEmailsBefore = email.sent.length;
    await request(app.getHttpServer())
      .post('/v1/auth/email/verify/request')
      .set('Authorization', auth(bob))
      .send({})
      .expect(204);
    expect(email.sent.length).toBe(bobEmailsBefore + 1);
    expect(sms.sent).toHaveLength(1);

    // Asking for SMS without a phone number is refused.
    const carol = await register('carol_singer');
    await request(app.getHttpServer())
      .post('/v1/auth/email/verify/request')
      .set('Authorization', auth(carol))
      .send({ channel: 'SMS' })
      .expect(400);

    // A verified account cannot request more codes on either channel.
    await request(app.getHttpServer())
      .post('/v1/auth/email/verify/request')
      .set('Authorization', auth(ada))
      .send({ channel: 'SMS' })
      .expect(400);
  });

  it('validates phone numbers, keeps them unique and allows updates', async () => {
    // Invalid phone numbers are rejected on registration.
    for (const phone of ['5551234567', '+0123456789', '+123', 'not-a-phone']) {
      await request(app.getHttpServer())
        .post('/v1/auth/register')
        .send({
          email: `bad_${Math.random().toString(36).slice(2, 8)}@example.com`,
          username: `bad_${Math.random().toString(36).slice(2, 8)}`,
          displayName: 'Bad',
          password: PASSWORD,
          phone,
        })
        .expect(400);
    }

    const ada = await register('ada_lovelace', { phone: '+15551230010' });
    await request(app.getHttpServer())
      .post('/v1/auth/register')
      .send({
        email: 'bob_builder@example.com',
        username: 'bob_builder',
        displayName: 'Bob',
        password: PASSWORD,
        phone: '+15551230010',
      })
      .expect(409);

    const bob = await register('bob_builder', { phone: '+15551230011' });

    await request(app.getHttpServer())
      .patch('/v1/users/me')
      .set('Authorization', auth(ada))
      .send({ phone: '+15551230012' })
      .expect(200)
      .expect((res) => expect(res.body.phone).toBe('+15551230012'));
    const me = await request(app.getHttpServer())
      .get('/v1/users/me')
      .set('Authorization', auth(ada))
      .expect(200);
    expect((me.body as { phone: string | null }).phone).toBe('+15551230012');

    // A phone number belongs to one account only.
    await request(app.getHttpServer())
      .patch('/v1/users/me')
      .set('Authorization', auth(ada))
      .send({ phone: '+15551230011' })
      .expect(409);
    await request(app.getHttpServer())
      .patch('/v1/users/me')
      .set('Authorization', auth(ada))
      .send({ phone: '555' })
      .expect(400);

    // Null clears the phone number, so SMS fallback is no longer possible.
    await request(app.getHttpServer())
      .patch('/v1/users/me')
      .set('Authorization', auth(bob))
      .send({ phone: null })
      .expect(200)
      .expect((res) => expect(res.body.phone).toBeNull());
    await request(app.getHttpServer())
      .post('/v1/auth/email/verify/request')
      .set('Authorization', auth(bob))
      .send({ channel: 'SMS' })
      .expect(400);

    // Phone numbers never appear in other users' public profiles.
    const profile = await request(app.getHttpServer())
      .get(`/v1/users/${ada.user.id}`)
      .set('Authorization', auth(bob))
      .expect(200);
    expect(profile.body).not.toHaveProperty('phone');
  });
});
