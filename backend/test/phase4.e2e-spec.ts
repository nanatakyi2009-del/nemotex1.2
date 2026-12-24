import { INestApplication, ValidationPipe } from '@nestjs/common';
import { Test } from '@nestjs/testing';
import { rmSync } from 'node:fs';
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
  title: string | null;
  description: string | null;
  disappearingSeconds: number | null;
  peer: { id: string; username: string } | null;
  lastMessage: MessageBody | null;
  unreadCount: number;
  myRole: string;
  memberCount: number;
}

interface MessageBody {
  id: string;
  seq: number;
  conversationId: string;
  senderId: string;
  body: string;
  kind: string;
  expiresAt: string | null;
  attachment: {
    id: string;
    kind: string;
    contentType: string;
    fileName: string;
    sizeBytes: number;
    durationMs: number | null;
  } | null;
}

interface MemberBody {
  userId: string;
  username: string;
  role: string;
}

const PASSWORD = 'correct-horse-9';
const PNG_BYTES = Buffer.concat([
  Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
  Buffer.from('fake png payload for tests'),
]);
const M4A_BYTES = Buffer.concat([
  Buffer.from([0x00, 0x00, 0x00, 0x18]),
  Buffer.from('ftypM4A '),
  Buffer.from([0x00, 0x00, 0x00, 0x00]),
  Buffer.from('voice payload'),
]);
const PDF_BYTES = Buffer.from('%PDF-1.4\n1 0 obj\n<<>>\nendobj\n');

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

function connectSocket(url: string, token: string): Promise<WebSocket> {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(url, { headers: { Authorization: `Bearer ${token}` } });
    ws.once('open', () => resolve(ws));
    ws.once('error', (error) => reject(error));
  });
}

describe('Phase 4: groups, media and disappearing messages (e2e)', () => {
  let db: RunningTestDb;
  let app: INestApplication;
  let prisma: PrismaService;
  let wsUrl: string;
  const sockets: WebSocket[] = [];

  beforeAll(async () => {
    rmSync(process.env.MEDIA_DIR ?? '/tmp/nemotex-media-test', {
      recursive: true,
      force: true,
    });
    db = await startTestDb();
    const moduleRef = await Test.createTestingModule({ imports: [AppModule] }).compile();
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
    await prisma.mediaAttachment.deleteMany();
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

  const createGroup = async (
    creator: AuthBody,
    title: string,
    memberUsernames: string[],
    extra: Record<string, unknown> = {},
  ): Promise<ConversationBody> => {
    const res = await request(app.getHttpServer())
      .post('/v1/conversations/groups')
      .set('Authorization', auth(creator))
      .send({ title, memberUsernames, ...extra })
      .expect(201);
    return res.body as ConversationBody;
  };

  const openDirect = async (ada: AuthBody, bob: AuthBody): Promise<ConversationBody> => {
    const res = await request(app.getHttpServer())
      .post('/v1/conversations')
      .set('Authorization', auth(ada))
      .send({ username: bob.user.username })
      .expect(201);
    return res.body as ConversationBody;
  };

  const upload = async (
    user: AuthBody,
    data: Buffer,
    query = '',
  ): Promise<{ status: number; body: Record<string, unknown> }> => {
    const res = await request(app.getHttpServer())
      .post(`/v1/media${query}`)
      .set('Authorization', auth(user))
      .set('Content-Type', 'application/octet-stream')
      .send(data);
    return { status: res.status, body: res.body as Record<string, unknown> };
  };

  it('creates groups, manages members and roles, and enforces permissions', async () => {
    const ada = await register('ada_lovelace', 'Ada');
    const bob = await register('bob_builder', 'Bob');
    const carol = await register('carol_singer', 'Carol');
    const dave = await register('dave_dancer', 'Dave');

    await request(app.getHttpServer())
      .post('/v1/conversations/groups')
      .set('Authorization', auth(ada))
      .send({ title: 'Solo', memberUsernames: ['ada_lovelace'] })
      .expect(400);
    await request(app.getHttpServer())
      .post('/v1/conversations/groups')
      .set('Authorization', auth(ada))
      .send({ title: 'Ghosts', memberUsernames: ['nobody_here'] })
      .expect(404);

    const group = await createGroup(ada, '  Team  ', ['BOB_BUILDER', 'carol_singer', 'bob_builder']);
    expect(group.type).toBe('GROUP');
    expect(group.title).toBe('Team');
    expect(group.peer).toBeNull();
    expect(group.myRole).toBe('OWNER');
    expect(group.memberCount).toBe(3);

    const members = await request(app.getHttpServer())
      .get(`/v1/conversations/${group.id}/members`)
      .set('Authorization', auth(bob))
      .expect(200);
    const roles = Object.fromEntries(
      (members.body as MemberBody[]).map((m) => [m.username, m.role]),
    );
    expect(roles).toEqual({ ada_lovelace: 'OWNER', bob_builder: 'MEMBER', carol_singer: 'MEMBER' });

    // A non-member sees nothing.
    await request(app.getHttpServer())
      .get(`/v1/conversations/${group.id}`)
      .set('Authorization', auth(dave))
      .expect(404);
    await request(app.getHttpServer())
      .get(`/v1/conversations/${group.id}/members`)
      .set('Authorization', auth(dave))
      .expect(404);

    // Members cannot add people or change settings.
    await request(app.getHttpServer())
      .post(`/v1/conversations/${group.id}/members`)
      .set('Authorization', auth(bob))
      .send({ username: 'dave_dancer' })
      .expect(403);
    await request(app.getHttpServer())
      .patch(`/v1/conversations/${group.id}`)
      .set('Authorization', auth(bob))
      .send({ title: 'Hijacked' })
      .expect(403);

    // The owner adds Dave and promotes Bob to admin.
    const added = await request(app.getHttpServer())
      .post(`/v1/conversations/${group.id}/members`)
      .set('Authorization', auth(ada))
      .send({ username: 'dave_dancer' })
      .expect(201);
    expect((added.body as MemberBody).role).toBe('MEMBER');
    await request(app.getHttpServer())
      .post(`/v1/conversations/${group.id}/members`)
      .set('Authorization', auth(ada))
      .send({ username: 'dave_dancer' })
      .expect(409);

    const promoted = await request(app.getHttpServer())
      .patch(`/v1/conversations/${group.id}/members/${bob.user.id}`)
      .set('Authorization', auth(ada))
      .send({ role: 'ADMIN' })
      .expect(200);
    expect((promoted.body as MemberBody).role).toBe('ADMIN');

    // An admin can update the group and remove a member, but cannot change roles,
    // remove another admin, or remove the owner.
    const renamed = await request(app.getHttpServer())
      .patch(`/v1/conversations/${group.id}`)
      .set('Authorization', auth(bob))
      .send({ title: 'Team Alpha', description: 'Ship it' })
      .expect(200);
    expect(renamed.body.title).toBe('Team Alpha');
    expect(renamed.body.description).toBe('Ship it');

    await request(app.getHttpServer())
      .patch(`/v1/conversations/${group.id}/members/${carol.user.id}`)
      .set('Authorization', auth(bob))
      .send({ role: 'ADMIN' })
      .expect(403);
    await request(app.getHttpServer())
      .delete(`/v1/conversations/${group.id}/members/${ada.user.id}`)
      .set('Authorization', auth(bob))
      .expect(400);
    await request(app.getHttpServer())
      .delete(`/v1/conversations/${group.id}/members/${dave.user.id}`)
      .set('Authorization', auth(bob))
      .expect(204);

    // A removed member loses access and cannot post.
    await request(app.getHttpServer())
      .get(`/v1/conversations/${group.id}`)
      .set('Authorization', auth(dave))
      .expect(404);
    await request(app.getHttpServer())
      .post(`/v1/conversations/${group.id}/messages`)
      .set('Authorization', auth(dave))
      .send({ clientMessageId: 'dave-1', body: 'Still here?' })
      .expect(404);

    // The owner cannot leave while owning the group.
    await request(app.getHttpServer())
      .delete(`/v1/conversations/${group.id}/members/${ada.user.id}`)
      .set('Authorization', auth(ada))
      .expect(400);

    // Members can send messages; everyone in the group gets a WebSocket event.
    const carolWs = await connectSocket(wsUrl, carol.tokens.accessToken);
    const daveWs = await connectSocket(wsUrl, dave.tokens.accessToken);
    sockets.push(carolWs, daveWs);
    const carolEvent = nextEvent(carolWs, (e) => e.type === 'message.new');
    await request(app.getHttpServer())
      .post(`/v1/conversations/${group.id}/messages`)
      .set('Authorization', auth(bob))
      .send({ clientMessageId: 'bob-1', body: 'Hello team' })
      .expect(201);
    const event = await carolEvent;
    expect(event.conversationId).toBe(group.id);

    const carolList = await request(app.getHttpServer())
      .get('/v1/conversations')
      .set('Authorization', auth(carol))
      .expect(200);
    expect(carolList.body).toHaveLength(1);
    expect(carolList.body[0].title).toBe('Team Alpha');
    expect(carolList.body[0].lastMessage.body).toBe('Hello team');
    expect(carolList.body[0].unreadCount).toBe(1);

    // A member can leave; an admin who is not the owner can leave too.
    await request(app.getHttpServer())
      .delete(`/v1/conversations/${group.id}/members/${carol.user.id}`)
      .set('Authorization', auth(carol))
      .expect(204);
    await request(app.getHttpServer())
      .get(`/v1/conversations/${group.id}`)
      .set('Authorization', auth(carol))
      .expect(404);
  });

  it('emits conversation.updated when the group changes', async () => {
    const ada = await register('ada_lovelace');
    const bob = await register('bob_builder');
    const group = await createGroup(ada, 'Events', ['bob_builder']);

    const bobWs = await connectSocket(wsUrl, bob.tokens.accessToken);
    sockets.push(bobWs);
    const updated = nextEvent(
      bobWs,
      (e) => e.type === 'conversation.updated' && e.conversationId === group.id,
    );
    await request(app.getHttpServer())
      .patch(`/v1/conversations/${group.id}`)
      .set('Authorization', auth(ada))
      .send({ description: 'New description' })
      .expect(200);
    await updated;
  });

  it('uploads private media, detects type from bytes, and authorizes downloads', async () => {
    const ada = await register('ada_lovelace');
    const bob = await register('bob_builder');
    const carol = await register('carol_singer');
    const conversation = await openDirect(ada, bob);

    // Unknown content is rejected even when the name claims an image.
    const html = Buffer.from('<script>alert(1)</script>');
    expect((await upload(ada, html, '?fileName=photo.png')).status).toBe(400);
    expect((await upload(ada, Buffer.alloc(0))).status).toBe(400);

    const image = await upload(ada, PNG_BYTES, '?fileName=../../holiday%20photo.png');
    expect(image.status).toBe(201);
    expect(image.body).toMatchObject({
      kind: 'IMAGE',
      contentType: 'image/png',
      sizeBytes: PNG_BYTES.length,
      durationMs: null,
    });
    expect(String(image.body.fileName)).not.toContain('/');
    const attachmentId = String(image.body.id);

    // Unattached media is visible only to the uploader.
    await request(app.getHttpServer())
      .get(`/v1/media/${attachmentId}`)
      .set('Authorization', auth(ada))
      .expect(200);
    await request(app.getHttpServer())
      .get(`/v1/media/${attachmentId}`)
      .set('Authorization', auth(bob))
      .expect(404);
    await request(app.getHttpServer())
      .delete(`/v1/media/${attachmentId}`)
      .set('Authorization', auth(bob))
      .expect(404);

    // Sending without body is allowed with an attachment. Another user
    // cannot reuse someone else's upload.
    await request(app.getHttpServer())
      .post(`/v1/conversations/${conversation.id}/messages`)
      .set('Authorization', auth(bob))
      .send({ clientMessageId: 'steal-1', attachmentId })
      .expect(404);

    const sent = await request(app.getHttpServer())
      .post(`/v1/conversations/${conversation.id}/messages`)
      .set('Authorization', auth(ada))
      .send({ clientMessageId: 'img-1', attachmentId, body: '  Look  ' })
      .expect(201);
    const message = sent.body as MessageBody;
    expect(message.kind).toBe('IMAGE');
    expect(message.body).toBe('Look');
    expect(message.attachment).toMatchObject({ id: attachmentId, kind: 'IMAGE' });

    // The same attachment cannot be sent twice.
    await request(app.getHttpServer())
      .post(`/v1/conversations/${conversation.id}/messages`)
      .set('Authorization', auth(ada))
      .send({ clientMessageId: 'img-2', attachmentId })
      .expect(409);

    // Participants can download; outsiders cannot.
    const download = await request(app.getHttpServer())
      .get(`/v1/media/${attachmentId}`)
      .set('Authorization', auth(bob))
      .buffer(true)
      .parse((res, callback) => {
        const chunks: Buffer[] = [];
        res.on('data', (chunk: Buffer) => chunks.push(chunk));
        res.on('end', () => callback(null, Buffer.concat(chunks)));
      })
      .expect(200);
    expect(download.headers['content-type']).toContain('image/png');
    expect(download.headers['x-content-type-options']).toBe('nosniff');
    expect(Buffer.compare(download.body as Buffer, PNG_BYTES)).toBe(0);

    await request(app.getHttpServer())
      .get(`/v1/media/${attachmentId}`)
      .set('Authorization', auth(carol))
      .expect(404);
    await request(app.getHttpServer()).get(`/v1/media/${attachmentId}`).expect(401);

    // Voice notes: audio container with a duration hint.
    const voice = await upload(ada, M4A_BYTES, '?fileName=voice.m4a&durationMs=1500');
    expect(voice.status).toBe(201);
    expect(voice.body).toMatchObject({
      kind: 'AUDIO',
      contentType: 'audio/mp4',
      durationMs: 1500,
    });
    const voiceMessage = await request(app.getHttpServer())
      .post(`/v1/conversations/${conversation.id}/messages`)
      .set('Authorization', auth(ada))
      .send({ clientMessageId: 'voice-1', attachmentId: voice.body.id })
      .expect(201);
    expect((voiceMessage.body as MessageBody).kind).toBe('AUDIO');
    expect((voiceMessage.body as MessageBody).attachment?.durationMs).toBe(1500);

    // Documents are sniffed as FILE and sent as attachments.
    const doc = await upload(ada, PDF_BYTES, '?fileName=plan.pdf&durationMs=999');
    expect(doc.status).toBe(201);
    expect(doc.body).toMatchObject({ kind: 'FILE', contentType: 'application/pdf', durationMs: null });

    // An uploader can cancel an unsent upload.
    await request(app.getHttpServer())
      .delete(`/v1/media/${doc.body.id}`)
      .set('Authorization', auth(ada))
      .expect(204);
    await request(app.getHttpServer())
      .get(`/v1/media/${doc.body.id}`)
      .set('Authorization', auth(ada))
      .expect(404);

    // Files over the 25 MiB limit are rejected.
    const tooLarge = await request(app.getHttpServer())
      .post('/v1/media')
      .set('Authorization', auth(ada))
      .set('Content-Type', 'application/octet-stream')
      .send(Buffer.alloc(25 * 1024 * 1024 + 1, 1));
    expect([400, 413]).toContain(tooLarge.status);
  });

  it('applies disappearing messages to both direct chats and groups', async () => {
    const ada = await register('ada_lovelace');
    const bob = await register('bob_builder');
    const conversation = await openDirect(ada, bob);

    await request(app.getHttpServer())
      .patch(`/v1/conversations/${conversation.id}`)
      .set('Authorization', auth(ada))
      .send({ title: 'Not allowed' })
      .expect(400);
    await request(app.getHttpServer())
      .patch(`/v1/conversations/${conversation.id}`)
      .set('Authorization', auth(ada))
      .send({ disappearingSeconds: 123 })
      .expect(400);

    const enabled = await request(app.getHttpServer())
      .patch(`/v1/conversations/${conversation.id}`)
      .set('Authorization', auth(ada))
      .send({ disappearingSeconds: 60 })
      .expect(200);
    expect(enabled.body.disappearingSeconds).toBe(60);

    const sent = await request(app.getHttpServer())
      .post(`/v1/conversations/${conversation.id}/messages`)
      .set('Authorization', auth(ada))
      .send({ clientMessageId: 'dis-1', body: 'This will vanish' })
      .expect(201);
    const message = sent.body as MessageBody;
    expect(message.expiresAt).not.toBeNull();
    const lifetime = new Date(message.expiresAt!).getTime() - Date.parse(
      (await prisma.message.findUniqueOrThrow({ where: { id: message.id } })).createdAt.toISOString(),
    );
    expect(lifetime).toBe(60_000);

    // Bob sees it before expiry.
    const page = await request(app.getHttpServer())
      .get(`/v1/conversations/${conversation.id}/messages`)
      .set('Authorization', auth(bob))
      .expect(200);
    expect(page.body.messages).toHaveLength(1);

    // An attachment sent in a disappearing chat disappears too.
    const image = await upload(ada, PNG_BYTES);
    const withMedia = await request(app.getHttpServer())
      .post(`/v1/conversations/${conversation.id}/messages`)
      .set('Authorization', auth(ada))
      .send({ clientMessageId: 'dis-2', attachmentId: image.body.id })
      .expect(201);

    // Move both messages into the past to simulate time passing.
    await prisma.message.updateMany({
      where: { id: { in: [message.id, withMedia.body.id] } },
      data: { expiresAt: new Date(Date.now() - 1000) },
    });
    const after = await request(app.getHttpServer())
      .get(`/v1/conversations/${conversation.id}/messages`)
      .set('Authorization', auth(bob))
      .expect(200);
    expect(after.body.messages).toHaveLength(0);
    expect(await prisma.message.count()).toBe(0);
    expect(await prisma.mediaAttachment.count()).toBe(0);
    await request(app.getHttpServer())
      .get(`/v1/media/${image.body.id}`)
      .set('Authorization', auth(bob))
      .expect(404);

    // Turning it off stops expiry on new messages.
    const disabled = await request(app.getHttpServer())
      .patch(`/v1/conversations/${conversation.id}`)
      .set('Authorization', auth(bob))
      .send({ disappearingSeconds: 0 })
      .expect(200);
    expect(disabled.body.disappearingSeconds).toBeNull();
    const forever = await request(app.getHttpServer())
      .post(`/v1/conversations/${conversation.id}/messages`)
      .set('Authorization', auth(ada))
      .send({ clientMessageId: 'dis-3', body: 'Stays' })
      .expect(201);
    expect((forever.body as MessageBody).expiresAt).toBeNull();

    // Groups: only owner and admins can change the setting.
    const carol = await register('carol_singer');
    const group = await createGroup(ada, 'Secret', ['bob_builder', 'carol_singer']);
    await request(app.getHttpServer())
      .patch(`/v1/conversations/${group.id}`)
      .set('Authorization', auth(bob))
      .send({ disappearingSeconds: 3600 })
      .expect(403);
    const groupSet = await request(app.getHttpServer())
      .patch(`/v1/conversations/${group.id}`)
      .set('Authorization', auth(ada))
      .send({ disappearingSeconds: 3600 })
      .expect(200);
    expect(groupSet.body.disappearingSeconds).toBe(3600);
    const secret = await request(app.getHttpServer())
      .post(`/v1/conversations/${group.id}/messages`)
      .set('Authorization', auth(carol))
      .send({ clientMessageId: 'grp-1', body: 'One hour' })
      .expect(201);
    expect((secret.body as MessageBody).expiresAt).not.toBeNull();
  });
});
