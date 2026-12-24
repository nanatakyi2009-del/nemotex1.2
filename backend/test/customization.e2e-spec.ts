import { INestApplication, ValidationPipe } from '@nestjs/common';
import { Test } from '@nestjs/testing';
import request from 'supertest';
import { AppModule } from '../src/app.module';
import { PrismaService } from '../src/prisma/prisma.service';
import { RunningTestDb, startTestDb } from './embedded-db';

interface AuthBody {
  user: {
    id: string;
    username: string;
    profile: {
      displayName: string;
      avatarConfig: unknown;
      pet: unknown;
    };
  };
  tokens: { accessToken: string; refreshToken: string };
}

const PASSWORD = 'correct-horse-9';

const AVATAR = { background: 'navy', body: 'coral', eyes: 'star', accessory: 'hat' };
const PET = { species: 'cat', color: 'turquoise', accessory: 'bow', name: 'Pixel' };

async function buildApp(): Promise<INestApplication> {
  const moduleRef = await Test.createTestingModule({ imports: [AppModule] }).compile();
  const app = moduleRef.createNestApplication();
  app.setGlobalPrefix('v1');
  app.useGlobalPipes(
    new ValidationPipe({ whitelist: true, forbidNonWhitelisted: true, transform: true }),
  );
  return app;
}

describe('Phase 8: avatar and pet studio (e2e)', () => {
  let db: RunningTestDb;
  let app: INestApplication;
  let prisma: PrismaService;

  beforeAll(async () => {
    db = await startTestDb();
    app = await buildApp();
    await app.listen(0, '127.0.0.1');
    prisma = app.get(PrismaService);
  });

  afterAll(async () => {
    await app?.close();
    await db?.stop();
  });

  beforeEach(async () => {
    await prisma.contact.deleteMany();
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

  it('stores avatar and pet choices and shows them on profiles and peers', async () => {
    const ada = await register('ada_lovelace');
    const bob = await register('bob_builder');

    // New accounts start with the default avatar and no pet.
    const first = await request(app.getHttpServer())
      .get('/v1/users/me')
      .set('Authorization', auth(ada))
      .expect(200);
    expect(first.body.profile.avatarConfig).toBeNull();
    expect(first.body.profile.pet).toBeNull();

    const updated = await request(app.getHttpServer())
      .patch('/v1/users/me')
      .set('Authorization', auth(ada))
      .send({ avatarConfig: AVATAR, pet: { ...PET, name: '  Pixel  ' } })
      .expect(200);
    expect(updated.body.profile.displayName).toBe('ada_lovelace');
    expect(updated.body.profile.avatarConfig).toEqual(AVATAR);
    expect(updated.body.profile.pet).toEqual(PET);

    // The choices survive a fresh read and appear on the public profile.
    const me = await request(app.getHttpServer())
      .get('/v1/users/me')
      .set('Authorization', auth(ada))
      .expect(200);
    expect(me.body.profile.avatarConfig).toEqual(AVATAR);
    expect(me.body.profile.pet).toEqual(PET);

    const publicProfile = await request(app.getHttpServer())
      .get(`/v1/users/${ada.user.id}`)
      .set('Authorization', auth(bob))
      .expect(200);
    expect(publicProfile.body.avatarConfig).toEqual(AVATAR);
    expect(publicProfile.body.pet).toEqual(PET);
    expect(publicProfile.body.email).toBeUndefined();

    // A direct chat shows the peer's avatar choices to the other user.
    const conversation = await request(app.getHttpServer())
      .post('/v1/conversations')
      .set('Authorization', auth(bob))
      .send({ username: 'ada_lovelace' })
      .expect(201);
    expect(conversation.body.peer.avatarConfig).toEqual(AVATAR);

    // A profile update without studio fields keeps them.
    const renamed = await request(app.getHttpServer())
      .patch('/v1/users/me')
      .set('Authorization', auth(ada))
      .send({ displayName: 'Ada Lovelace' })
      .expect(200);
    expect(renamed.body.profile.displayName).toBe('Ada Lovelace');
    expect(renamed.body.profile.avatarConfig).toEqual(AVATAR);
    expect(renamed.body.profile.pet).toEqual(PET);

    // Null clears each choice.
    const cleared = await request(app.getHttpServer())
      .patch('/v1/users/me')
      .set('Authorization', auth(ada))
      .send({ avatarConfig: null, pet: null })
      .expect(200);
    expect(cleared.body.profile.avatarConfig).toBeNull();
    expect(cleared.body.profile.pet).toBeNull();
    expect(cleared.body.profile.displayName).toBe('Ada Lovelace');
  });

  it('rejects unknown options and invalid pet names', async () => {
    const ada = await register('ada_lovelace');
    const server = app.getHttpServer();

    await request(server)
      .patch('/v1/users/me')
      .set('Authorization', auth(ada))
      .send({ avatarConfig: { ...AVATAR, background: 'rainbow' } })
      .expect(400);
    await request(server)
      .patch('/v1/users/me')
      .set('Authorization', auth(ada))
      .send({ avatarConfig: { ...AVATAR, glow: true } })
      .expect(400);
    await request(server)
      .patch('/v1/users/me')
      .set('Authorization', auth(ada))
      .send({ avatarConfig: { background: 'navy', body: 'coral', eyes: 'dot' } })
      .expect(400);
    await request(server)
      .patch('/v1/users/me')
      .set('Authorization', auth(ada))
      .send({ pet: { ...PET, species: 'unicorn' } })
      .expect(400);
    await request(server)
      .patch('/v1/users/me')
      .set('Authorization', auth(ada))
      .send({ pet: { ...PET, name: '   ' } })
      .expect(400);
    await request(server)
      .patch('/v1/users/me')
      .set('Authorization', auth(ada))
      .send({ pet: { ...PET, name: 'x'.repeat(21) } })
      .expect(400);
    await request(server)
      .patch('/v1/users/me')
      .send({ avatarConfig: AVATAR })
      .expect(401);

    // Nothing invalid was stored.
    const me = await request(server)
      .get('/v1/users/me')
      .set('Authorization', auth(ada))
      .expect(200);
    expect(me.body.profile.avatarConfig).toBeNull();
    expect(me.body.profile.pet).toBeNull();
  });
});
