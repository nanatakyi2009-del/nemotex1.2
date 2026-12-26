import { INestApplication, ValidationPipe } from '@nestjs/common';
import { Test } from '@nestjs/testing';
import request from 'supertest';
import { AppModule } from '../src/app.module';
import { PrismaService } from '../src/prisma/prisma.service';
import { startTestDb, RunningTestDb } from './embedded-db';

interface AuthBody {
  user: { id: string; email: string; username: string; profile: { displayName: string } };
  tokens: {
    accessToken: string;
    refreshToken: string;
    accessTokenExpiresAt: string;
    refreshTokenExpiresAt: string;
  };
}

const PASSWORD = 'correct-horse-9';

describe('Auth and users (e2e)', () => {
  let db: RunningTestDb;
  let app: INestApplication;
  let prisma: PrismaService;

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
    await app.init();
    prisma = app.get(PrismaService);
  });

  afterAll(async () => {
    await app?.close();
    await db?.stop();
  });

  beforeEach(async () => {
    await prisma.session.deleteMany();
    await prisma.device.deleteMany();
    await prisma.profile.deleteMany();
    await prisma.user.deleteMany();
  });

  const register = async (
    overrides: Partial<{
      email: string;
      username: string;
      displayName: string;
      password: string;
      phone: string;
    }> = {},
  ): Promise<AuthBody> => {
    const payload: Record<string, unknown> = {
      email: overrides.email ?? 'ada@example.com',
      username: overrides.username ?? 'ada_lovelace',
      displayName: overrides.displayName ?? 'Ada',
      password: overrides.password ?? PASSWORD,
      device: { name: 'Pixel test', platform: 'ANDROID' },
    };
    if (overrides.phone) payload.phone = overrides.phone;
    const res = await request(app.getHttpServer())
      .post('/v1/auth/register')
      .send(payload)
      .expect(201);
    return res.body as AuthBody;
  };

  it('reports health', async () => {
    const res = await request(app.getHttpServer()).get('/v1/health').expect(200);
    expect(res.body).toEqual({ status: 'ok', service: 'nemotex-api' });
  });

  it('registers a user, stores a hashed password, and returns tokens', async () => {
    const body = await register();
    expect(body.user.email).toBe('ada@example.com');
    expect(body.user.username).toBe('ada_lovelace');
    expect(body.user.profile.displayName).toBe('Ada');
    expect(body.tokens.accessToken).toBeTruthy();
    expect(body.tokens.refreshToken.length).toBeGreaterThan(32);

    const stored = await prisma.user.findUniqueOrThrow({
      where: { email: 'ada@example.com' },
    });
    expect(stored.passwordHash).not.toContain(PASSWORD);
    expect(stored.passwordHash.startsWith('$argon2id$')).toBe(true);
  });

  it('rejects duplicate email with 409 and a specific message', async () => {
    await register();
    const res = await request(app.getHttpServer())
      .post('/v1/auth/register')
      .send({
        email: 'ada@example.com',
        username: 'someone_else',
        displayName: 'Other',
        password: PASSWORD,
      })
      .expect(409);
    expect(res.body.message).toBe('That email is already in use');
  });

  it('rejects duplicate username with 409 and a specific message', async () => {
    await register();
    const res = await request(app.getHttpServer())
      .post('/v1/auth/register')
      .send({
        email: 'other@example.com',
        username: 'ada_lovelace',
        displayName: 'Other',
        password: PASSWORD,
      })
      .expect(409);
    expect(res.body.message).toBe('That username is already taken');
  });

  it('rejects duplicate phone with 409 and a specific message', async () => {
    await register({ phone: '+15551234567' });
    const res = await request(app.getHttpServer())
      .post('/v1/auth/register')
      .send({
        email: 'other@example.com',
        username: 'other_user',
        displayName: 'Other',
        password: PASSWORD,
        phone: '+15551234567',
      })
      .expect(409);
    expect(res.body.message).toBe('That phone number is already in use');
  });

  it('rejects invalid usernames and passwords with 400', async () => {
    const base = {
      email: 'x@example.com',
      username: 'valid_name',
      displayName: 'X',
      password: PASSWORD,
    };
    for (const username of ['ab', 'bad-name', 'bad name', 'a'.repeat(31)]) {
      const res = await request(app.getHttpServer())
        .post('/v1/auth/register')
        .send({ ...base, username })
        .expect(400);
      expect(JSON.stringify(res.body.message)).toContain('username must be 3-30 characters');
    }
    for (const password of ['short77', 'a'.repeat(129)]) {
      const res = await request(app.getHttpServer())
        .post('/v1/auth/register')
        .send({ ...base, password })
        .expect(400);
      expect(JSON.stringify(res.body.message)).toContain('password must be');
    }
  });

  it('rejects a registration without device.platform with 400', async () => {
    const res = await request(app.getHttpServer())
      .post('/v1/auth/register')
      .send({
        email: 'platform@example.com',
        username: 'platform_test',
        displayName: 'Platform',
        password: PASSWORD,
        device: { name: 'Phone without platform' },
      })
      .expect(400);
    expect(JSON.stringify(res.body.message)).toContain('device.platform');
  });

  it('validates input and rejects unknown fields', async () => {
    await request(app.getHttpServer())
      .post('/v1/auth/register')
      .send({ email: 'not-an-email', username: 'A', password: 'short', displayName: '' })
      .expect(400);
    await request(app.getHttpServer())
      .post('/v1/auth/register')
      .send({
        email: 'x@example.com',
        username: 'valid_name',
        displayName: 'X',
        password: PASSWORD,
        isAdmin: true,
      })
      .expect(400);
  });

  it('logs in by username and refuses bad credentials', async () => {
    await register();
    await request(app.getHttpServer())
      .post('/v1/auth/login')
      .send({ identifier: 'ada_lovelace', password: 'wrong-password' })
      .expect(401);
    await request(app.getHttpServer())
      .post('/v1/auth/login')
      .send({ identifier: 'nobody_here', password: PASSWORD })
      .expect(401);
    const res = await request(app.getHttpServer())
      .post('/v1/auth/login')
      .send({ identifier: 'ADA_LOVELACE', password: PASSWORD })
      .expect(200);
    expect(res.body.tokens.accessToken).toBeTruthy();
    expect(res.body.user.email).toBe('ada@example.com');
  });

  it('requires a valid access token for private endpoints', async () => {
    await request(app.getHttpServer()).get('/v1/users/me').expect(401);
    await request(app.getHttpServer())
      .get('/v1/users/me')
      .set('Authorization', 'Bearer not-a-jwt')
      .expect(401);
  });

  it('returns and updates the current profile', async () => {
    const { tokens } = await register();
    const me = await request(app.getHttpServer())
      .get('/v1/users/me')
      .set('Authorization', `Bearer ${tokens.accessToken}`)
      .expect(200);
    expect(me.body.email).toBe('ada@example.com');

    const updated = await request(app.getHttpServer())
      .patch('/v1/users/me')
      .set('Authorization', `Bearer ${tokens.accessToken}`)
      .send({ displayName: 'Ada L.', bio: 'Analyst' })
      .expect(200);
    expect(updated.body.profile).toEqual({
      displayName: 'Ada L.',
      bio: 'Analyst',
      avatarUrl: null,
      avatarConfig: null,
      pet: null,
    });
  });

  it('exposes only public fields on another user profile', async () => {
    const ada = await register();
    const bob = await register({ email: 'bob@example.com', username: 'bob_builder', displayName: 'Bob' });
    const res = await request(app.getHttpServer())
      .get(`/v1/users/${ada.user.id}`)
      .set('Authorization', `Bearer ${bob.tokens.accessToken}`)
      .expect(200);
    expect(res.body).toMatchObject({ id: ada.user.id, username: 'ada_lovelace', displayName: 'Ada' });
    expect(res.body.email).toBeUndefined();
    expect(res.body.passwordHash).toBeUndefined();
  });

  it('rotates refresh tokens, rejects old ones, and revokes sessions on reuse', async () => {
    const first = await register();
    const rotated = await request(app.getHttpServer())
      .post('/v1/auth/refresh')
      .send({ refreshToken: first.tokens.refreshToken })
      .expect(200);
    expect(rotated.body.refreshToken).not.toBe(first.tokens.refreshToken);

    // The new access token works.
    await request(app.getHttpServer())
      .get('/v1/users/me')
      .set('Authorization', `Bearer ${rotated.body.accessToken}`)
      .expect(200);

    // Presenting the old refresh token again fails and revokes every session.
    await request(app.getHttpServer())
      .post('/v1/auth/refresh')
      .send({ refreshToken: first.tokens.refreshToken })
      .expect(401);

    await request(app.getHttpServer())
      .get('/v1/users/me')
      .set('Authorization', `Bearer ${rotated.body.accessToken}`)
      .expect(401);
    await request(app.getHttpServer())
      .post('/v1/auth/refresh')
      .send({ refreshToken: rotated.body.refreshToken })
      .expect(401);
  });

  it('logout revokes only the current session', async () => {
    const first = await register();
    const second = await request(app.getHttpServer())
      .post('/v1/auth/login')
      .send({ identifier: 'ada@example.com', password: PASSWORD })
      .expect(200);

    await request(app.getHttpServer())
      .post('/v1/auth/logout')
      .set('Authorization', `Bearer ${first.tokens.accessToken}`)
      .expect(204);

    await request(app.getHttpServer())
      .get('/v1/users/me')
      .set('Authorization', `Bearer ${first.tokens.accessToken}`)
      .expect(401);
    await request(app.getHttpServer())
      .get('/v1/users/me')
      .set('Authorization', `Bearer ${second.body.tokens.accessToken}`)
      .expect(200);
  });

  it('lists devices and lets a user revoke only their own device', async () => {
    const ada = await register({
      device: { name: 'Pixel test', platform: 'ANDROID' },
    } as never);
    const bob = await register({ email: 'bob@example.com', username: 'bob_builder' });

    // register helper always sends one device; login adds a second device.
    const login = await request(app.getHttpServer())
      .post('/v1/auth/login')
      .send({
        identifier: 'ada@example.com',
        password: PASSWORD,
        device: { name: 'Web browser', platform: 'WEB' },
      })
      .expect(200);

    const devices = await request(app.getHttpServer())
      .get('/v1/devices')
      .set('Authorization', `Bearer ${login.body.tokens.accessToken}`)
      .expect(200);
    expect(devices.body).toHaveLength(2);
    expect(devices.body.filter((d: { current: boolean }) => d.current)).toHaveLength(1);

    // Bob cannot revoke Ada's device.
    const adaDeviceId = devices.body.find((d: { current: boolean }) => d.current).id;
    await request(app.getHttpServer())
      .delete(`/v1/devices/${adaDeviceId}`)
      .set('Authorization', `Bearer ${bob.tokens.accessToken}`)
      .expect(404);

    // Ada revoking the device ends that device's session.
    await request(app.getHttpServer())
      .delete(`/v1/devices/${adaDeviceId}`)
      .set('Authorization', `Bearer ${login.body.tokens.accessToken}`)
      .expect(204);
    await request(app.getHttpServer())
      .get('/v1/users/me')
      .set('Authorization', `Bearer ${login.body.tokens.accessToken}`)
      .expect(401);
    // The other session stays active.
    await request(app.getHttpServer())
      .get('/v1/users/me')
      .set('Authorization', `Bearer ${ada.tokens.accessToken}`)
      .expect(200);
  });

  it('deletes an account only with the correct password', async () => {
    const ada = await register();
    await request(app.getHttpServer())
      .delete('/v1/users/me')
      .set('Authorization', `Bearer ${ada.tokens.accessToken}`)
      .send({ password: 'wrong-password' })
      .expect(404);
    await request(app.getHttpServer())
      .delete('/v1/users/me')
      .set('Authorization', `Bearer ${ada.tokens.accessToken}`)
      .send({ password: PASSWORD })
      .expect(204);
    await request(app.getHttpServer())
      .post('/v1/auth/login')
      .send({ identifier: 'ada@example.com', password: PASSWORD })
      .expect(401);
    expect(await prisma.user.count()).toBe(0);
    expect(await prisma.device.count()).toBe(0);
    expect(await prisma.session.count()).toBe(0);
  });

});
