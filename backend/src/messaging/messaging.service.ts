import {
  BadRequestException,
  ConflictException,
  ForbiddenException,
  Injectable,
  NotFoundException,
} from '@nestjs/common';
import { ConversationType, MessageKind, ParticipantRole, Prisma } from '@prisma/client';
import { MediaService, toAttachmentView, type AttachmentView } from '../media/media.service';
import { PrismaService } from '../prisma/prisma.service';
import { PushService } from '../push/push.service';
import { AvatarConfig, toAvatarConfig } from '../users/customization';
import {
  AddMemberDto,
  CreateConversationDto,
  CreateGroupDto,
  EditMessageDto,
  ListMessagesQueryDto,
  SendMessageDto,
  UpdateConversationDto,
  UpdateMemberRoleDto,
} from './dto';
import { RealtimeService } from './realtime.service';

export interface PeerView {
  id: string;
  username: string;
  displayName: string;
  avatarUrl: string | null;
  /** Pixel-art avatar choices for the peer, or null for the default avatar. */
  avatarConfig: AvatarConfig | null;
}

export interface MessageView {
  id: string;
  seq: number;
  conversationId: string;
  senderId: string;
  clientMessageId: string;
  body: string;
  kind: MessageKind;
  expiresAt: Date | null;
  createdAt: Date;
  editedAt: Date | null;
  deletedAt: Date | null;
  attachment: AttachmentView | null;
}

export interface ConversationView {
  id: string;
  type: ConversationType;
  title: string | null;
  description: string | null;
  disappearingSeconds: number | null;
  createdAt: Date;
  updatedAt: Date;
  peer: PeerView | null;
  lastMessage: MessageView | null;
  unreadCount: number;
  myLastReadSeq: number;
  peerLastReadSeq: number | null;
  myRole: ParticipantRole;
  memberCount: number;
}

export interface MemberView {
  userId: string;
  username: string;
  displayName: string;
  avatarUrl: string | null;
  role: ParticipantRole;
  joinedAt: Date;
}

export interface MessagePage {
  messages: MessageView[];
  hasMore: boolean;
}

export interface ReadResult {
  conversationId: string;
  userId: string;
  upToSeq: number;
}

const DEFAULT_PAGE_SIZE = 50;

const userInclude = {
  profile: true,
} satisfies Prisma.UserInclude;

const messageInclude = {
  attachment: true,
} satisfies Prisma.MessageInclude;

type UserWithProfile = Prisma.UserGetPayload<{ include: typeof userInclude }>;
type MessageWithAttachment = Prisma.MessageGetPayload<{ include: typeof messageInclude }>;

function toPeer(user: UserWithProfile): PeerView {
  return {
    id: user.id,
    username: user.username,
    displayName: user.profile?.displayName ?? user.username,
    avatarUrl: user.profile?.avatarUrl ?? null,
    avatarConfig: toAvatarConfig(user.profile?.avatarConfig),
  };
}

function toMemberView(user: UserWithProfile, role: ParticipantRole, joinedAt: Date): MemberView {
  return {
    userId: user.id,
    username: user.username,
    displayName: user.profile?.displayName ?? user.username,
    avatarUrl: user.profile?.avatarUrl ?? null,
    role,
    joinedAt,
  };
}

function toMessageView(message: MessageWithAttachment): MessageView {
  return {
    id: message.id,
    seq: message.seq,
    conversationId: message.conversationId,
    senderId: message.senderId,
    clientMessageId: message.clientMessageId,
    body: message.body,
    kind: message.kind,
    expiresAt: message.expiresAt,
    createdAt: message.createdAt,
    editedAt: message.editedAt,
    deletedAt: message.deletedAt,
    attachment: message.attachment ? toAttachmentView(message.attachment) : null,
  };
}

function normalizeDisappearing(value: number | undefined): number | null {
  if (value === undefined || value === 0) return null;
  return value;
}

@Injectable()
export class MessagingService {
  constructor(
    private readonly prisma: PrismaService,
    private readonly realtime: RealtimeService,
    private readonly media: MediaService,
    private readonly push: PushService,
  ) {}

  async listConversations(userId: string): Promise<ConversationView[]> {
    const memberships = await this.prisma.conversationParticipant.findMany({
      where: { userId },
      select: { conversationId: true },
    });
    await this.purgeExpired(memberships.map((m) => m.conversationId));

    const rows = await this.prisma.conversationParticipant.findMany({
      where: { userId },
      orderBy: { conversation: { updatedAt: 'desc' } },
      include: {
        conversation: {
          include: {
            participants: { include: { user: { include: userInclude } } },
            messages: {
              orderBy: { seq: 'desc' },
              take: 1,
              include: messageInclude,
            },
          },
        },
      },
    });

    return Promise.all(rows.map((row) => this.toConversationView(row, userId)));
  }

  async getConversation(userId: string, conversationId: string): Promise<ConversationView> {
    await this.requireParticipant(userId, conversationId);
    await this.purgeExpired([conversationId]);
    return this.buildConversationView(userId, conversationId);
  }

  async createDirect(userId: string, dto: CreateConversationDto): Promise<ConversationView> {
    const username = dto.username.trim().toLowerCase();
    const target = await this.prisma.user.findUnique({
      where: { username },
      include: userInclude,
    });
    if (!target) throw new NotFoundException('User not found');
    if (target.id === userId) {
      throw new BadRequestException('Cannot start a conversation with yourself');
    }

    const existing = await this.prisma.conversation.findFirst({
      where: {
        type: 'DIRECT',
        AND: [
          { participants: { some: { userId } } },
          { participants: { some: { userId: target.id } } },
        ],
      },
      select: { id: true },
    });
    const conversationId =
      existing?.id ??
      (
        await this.prisma.conversation.create({
          data: {
            type: 'DIRECT',
            participants: {
              create: [{ userId }, { userId: target.id }],
            },
          },
          select: { id: true },
        })
      ).id;
    return this.getConversation(userId, conversationId);
  }

  async createGroup(userId: string, dto: CreateGroupDto): Promise<ConversationView> {
    const creator = await this.prisma.user.findUnique({
      where: { id: userId },
      select: { username: true },
    });
    // Lowercase, remove duplicates, and ignore the creator's own username.
    const memberUsernames = [
      ...new Set(dto.memberUsernames.map((name) => name.trim().toLowerCase())),
    ].filter((name) => name !== creator?.username);
    if (memberUsernames.length === 0) {
      throw new BadRequestException('Add at least one other member');
    }
    const members = await this.prisma.user.findMany({
      where: { username: { in: memberUsernames } },
      select: { id: true, username: true },
    });
    if (members.length !== memberUsernames.length) {
      const found = new Set(members.map((m) => m.username));
      const missing = memberUsernames.find((name) => !found.has(name));
      throw new NotFoundException(`User not found: ${missing}`);
    }

    const title = dto.title.trim();
    if (title.length === 0) throw new BadRequestException('Group title must not be empty');
    const description = dto.description?.trim();
    const created = await this.prisma.conversation.create({
      data: {
        type: 'GROUP',
        title,
        description: description && description.length > 0 ? description : null,
        disappearingSeconds: normalizeDisappearing(dto.disappearingSeconds),
        participants: {
          create: [
            { userId, role: 'OWNER' },
            ...members.map((m) => ({ userId: m.id, role: 'MEMBER' as const })),
          ],
        },
      },
      select: { id: true },
    });
    this.emitConversationUpdated(created.id, [userId, ...members.map((m) => m.id)]);
    return this.getConversation(userId, created.id);
  }

  async updateConversation(
    userId: string,
    conversationId: string,
    dto: UpdateConversationDto,
  ): Promise<ConversationView> {
    const participant = await this.requireParticipant(userId, conversationId);
    const conversation = await this.prisma.conversation.findUniqueOrThrow({
      where: { id: conversationId },
    });
    const isGroup = conversation.type === 'GROUP';
    if (isGroup) {
      this.requireRole(participant.role, ['OWNER', 'ADMIN']);
    } else if (dto.title !== undefined || dto.description !== undefined) {
      throw new BadRequestException('Direct conversations do not have a title or description');
    }

    const data: Prisma.ConversationUpdateInput = {};
    if (dto.title !== undefined) {
      const title = dto.title.trim();
      if (title.length === 0) throw new BadRequestException('Group title must not be empty');
      data.title = title;
    }
    if (dto.description !== undefined) {
      const description = dto.description.trim();
      data.description = description.length > 0 ? description : null;
    }
    if (dto.disappearingSeconds !== undefined) {
      data.disappearingSeconds = normalizeDisappearing(dto.disappearingSeconds);
    }
    if (Object.keys(data).length === 0) {
      throw new BadRequestException('Nothing to update');
    }
    await this.prisma.conversation.update({ where: { id: conversationId }, data });
    this.emitConversationUpdated(conversationId);
    return this.getConversation(userId, conversationId);
  }

  async listMembers(userId: string, conversationId: string): Promise<MemberView[]> {
    await this.requireGroupMember(userId, conversationId);
    const rows = await this.prisma.conversationParticipant.findMany({
      where: { conversationId },
      orderBy: { joinedAt: 'asc' },
      include: { user: { include: userInclude } },
    });
    return rows.map((row) => toMemberView(row.user, row.role, row.joinedAt));
  }

  async addMember(userId: string, conversationId: string, dto: AddMemberDto): Promise<MemberView> {
    const participant = await this.requireGroupMember(userId, conversationId);
    this.requireRole(participant.role, ['OWNER', 'ADMIN']);
    const target = await this.prisma.user.findUnique({
      where: { username: dto.username.trim().toLowerCase() },
      include: userInclude,
    });
    if (!target) throw new NotFoundException('User not found');
    const existing = await this.prisma.conversationParticipant.findUnique({
      where: { conversationId_userId: { conversationId, userId: target.id } },
      select: { userId: true },
    });
    if (existing) throw new ConflictException('User is already a member');
    const count = await this.prisma.conversationParticipant.count({ where: { conversationId } });
    if (count >= 50) throw new BadRequestException('Group is full');
    const row = await this.prisma.conversationParticipant.create({
      data: { conversationId, userId: target.id, role: 'MEMBER' },
    });
    await this.touchConversation(conversationId);
    this.emitConversationUpdated(conversationId);
    return toMemberView(target, row.role, row.joinedAt);
  }

  async setMemberRole(
    userId: string,
    conversationId: string,
    targetUserId: string,
    dto: UpdateMemberRoleDto,
  ): Promise<MemberView> {
    const participant = await this.requireGroupMember(userId, conversationId);
    this.requireRole(participant.role, ['OWNER']);
    const target = await this.prisma.conversationParticipant.findUnique({
      where: { conversationId_userId: { conversationId, userId: targetUserId } },
      include: { user: { include: userInclude } },
    });
    if (!target) throw new NotFoundException('Member not found');
    if (target.role === 'OWNER') {
      throw new BadRequestException('The group owner role cannot be changed');
    }
    const updated = await this.prisma.conversationParticipant.update({
      where: { conversationId_userId: { conversationId, userId: targetUserId } },
      data: { role: dto.role },
    });
    this.emitConversationUpdated(conversationId);
    return toMemberView(target.user, updated.role, updated.joinedAt);
  }

  async removeMember(userId: string, conversationId: string, targetUserId: string): Promise<void> {
    const actor = await this.requireGroupMember(userId, conversationId);
    const leaving = userId === targetUserId;
    if (!leaving) this.requireRole(actor.role, ['OWNER', 'ADMIN']);
    const target = await this.prisma.conversationParticipant.findUnique({
      where: { conversationId_userId: { conversationId, userId: targetUserId } },
      select: { userId: true, role: true },
    });
    if (!target) throw new NotFoundException('Member not found');
    if (target.role === 'OWNER') {
      throw new BadRequestException('The group owner cannot leave or be removed');
    }
    if (!leaving && target.role === 'ADMIN' && actor.role !== 'OWNER') {
      throw new ForbiddenException('Only the owner can remove an admin');
    }
    const participantsBefore = await this.participantIds(conversationId);
    await this.prisma.conversationParticipant.delete({
      where: { conversationId_userId: { conversationId, userId: targetUserId } },
    });
    this.emitConversationUpdated(conversationId, participantsBefore);
  }

  async listMessages(
    userId: string,
    conversationId: string,
    query: ListMessagesQueryDto,
  ): Promise<MessagePage> {
    await this.requireParticipant(userId, conversationId);
    await this.purgeExpired([conversationId]);
    const limit = query.limit ?? DEFAULT_PAGE_SIZE;
    const now = new Date();
    const where: Prisma.MessageWhereInput = {
      conversationId,
      OR: [{ expiresAt: null }, { expiresAt: { gt: now } }],
    };
    if (query.beforeSeq !== undefined) {
      where.seq = { ...(where.seq as object), lt: query.beforeSeq };
    }
    if (query.afterSeq !== undefined) {
      where.seq = { ...(where.seq as object), gt: query.afterSeq };
    }

    if (query.afterSeq !== undefined) {
      const rows = await this.prisma.message.findMany({
        where,
        orderBy: { seq: 'asc' },
        take: limit + 1,
        include: messageInclude,
      });
      return {
        messages: rows.slice(0, limit).map(toMessageView),
        hasMore: rows.length > limit,
      };
    }

    const rows = await this.prisma.message.findMany({
      where,
      orderBy: { seq: 'desc' },
      take: limit + 1,
      include: messageInclude,
    });
    return {
      messages: rows
        .slice(0, limit)
        .reverse()
        .map(toMessageView),
      hasMore: rows.length > limit,
    };
  }

  async sendMessage(
    userId: string,
    conversationId: string,
    dto: SendMessageDto,
  ): Promise<MessageView> {
    await this.requireParticipant(userId, conversationId);
    const body = (dto.body ?? '').trim();
    if (body.length === 0 && !dto.attachmentId) {
      throw new BadRequestException('Message body must not be empty');
    }

    const existing = await this.prisma.message.findUnique({
      where: {
        conversationId_clientMessageId: {
          conversationId,
          clientMessageId: dto.clientMessageId,
        },
      },
      include: messageInclude,
    });
    if (existing) {
      if (existing.senderId !== userId) {
        throw new ConflictException('clientMessageId is already in use');
      }
      return toMessageView(existing);
    }

    const attachment = dto.attachmentId
      ? await this.prisma.mediaAttachment.findUnique({ where: { id: dto.attachmentId } })
      : null;
    if (dto.attachmentId && (!attachment || attachment.uploaderId !== userId)) {
      throw new NotFoundException('Attachment not found');
    }
    if (attachment?.messageId) {
      throw new ConflictException('Attachment is already used');
    }

    const conversation = await this.prisma.conversation.findUniqueOrThrow({
      where: { id: conversationId },
      select: { disappearingSeconds: true, type: true, title: true },
    });

    let created: MessageWithAttachment;
    try {
      created = await this.prisma.$transaction(async (tx) => {
        const now = new Date();
        const expiresAt =
          conversation.disappearingSeconds && conversation.disappearingSeconds > 0
            ? new Date(now.getTime() + conversation.disappearingSeconds * 1000)
            : null;
        const message = await tx.message.create({
          data: {
            conversationId,
            senderId: userId,
            clientMessageId: dto.clientMessageId,
            body,
            kind: attachment ? attachment.kind : 'TEXT',
            createdAt: now,
            expiresAt,
          },
        });
        let linked = null;
        if (attachment) {
          const updated = await tx.mediaAttachment.updateMany({
            where: { id: attachment.id, uploaderId: userId, messageId: null },
            data: { messageId: message.id, conversationId },
          });
          if (updated.count !== 1) {
            throw new ConflictException('Attachment is already used');
          }
          linked = { ...attachment, messageId: message.id, conversationId };
        }
        await tx.conversation.update({
          where: { id: conversationId },
          data: { updatedAt: now },
        });
        return { ...message, attachment: linked };
      });
    } catch (error) {
      // A concurrent retry with the same clientMessageId won the race.
      if (
        error instanceof Prisma.PrismaClientKnownRequestError &&
        error.code === 'P2002'
      ) {
        const raced = await this.prisma.message.findUnique({
          where: {
            conversationId_clientMessageId: {
              conversationId,
              clientMessageId: dto.clientMessageId,
            },
          },
          include: messageInclude,
        });
        if (raced && raced.senderId === userId) return toMessageView(raced);
        throw new ConflictException('clientMessageId is already in use');
      }
      throw error;
    }

    const view = toMessageView(created);
    const participants = await this.participantIds(conversationId);
    this.realtime.emitToUsers(participants, {
      type: 'message.new',
      conversationId,
      message: view,
    });
    void this.notifyPush(userId, conversationId, conversation.type, conversation.title, view, participants)
      .catch(() => undefined);
    return view;
  }

  /** Edits the body of an own, non-deleted message and notifies participants. */
  async editMessage(
    userId: string,
    conversationId: string,
    messageId: string,
    dto: EditMessageDto,
  ): Promise<MessageView> {
    await this.requireParticipant(userId, conversationId);
    const message = await this.prisma.message.findFirst({
      where: { id: messageId, conversationId },
      include: messageInclude,
    });
    if (!message) throw new NotFoundException('Message not found');
    if (message.senderId !== userId) {
      throw new ForbiddenException('You can only edit your own messages');
    }
    if (message.deletedAt) throw new BadRequestException('Deleted messages cannot be edited');
    const body = dto.body.trim();
    if (body.length === 0) throw new BadRequestException('Message body must not be empty');
    const updated = await this.prisma.message.update({
      where: { id: message.id },
      data: { body, editedAt: new Date() },
      include: messageInclude,
    });
    const view = toMessageView(updated);
    this.emitMessageUpdated(conversationId, view);
    return view;
  }

  /** Soft-deletes an own message and removes its attachment file, if any. */
  async deleteMessage(userId: string, conversationId: string, messageId: string): Promise<void> {
    await this.requireParticipant(userId, conversationId);
    const message = await this.prisma.message.findFirst({
      where: { id: messageId, conversationId },
      include: { attachment: true },
    });
    if (!message) throw new NotFoundException('Message not found');
    if (message.senderId !== userId) {
      throw new ForbiddenException('You can only delete your own messages');
    }
    if (message.deletedAt) return;
    await this.prisma.$transaction(async (tx) => {
      if (message.attachment) {
        await tx.mediaAttachment.delete({ where: { id: message.attachment.id } });
      }
      await tx.message.update({
        where: { id: message.id },
        data: { body: '', deletedAt: new Date() },
      });
    });
    if (message.attachment) {
      await this.media.removeFile(message.attachment.storageKey).catch(() => undefined);
    }
    const updated = await this.prisma.message.findUniqueOrThrow({
      where: { id: message.id },
      include: messageInclude,
    });
    this.emitMessageUpdated(conversationId, toMessageView(updated));
  }

  private emitMessageUpdated(conversationId: string, message: MessageView): void {
    void this.participantIds(conversationId)
      .then((participants) => {
        this.realtime.emitToUsers(participants, {
          type: 'message.updated',
          conversationId,
          message,
        });
      })
      .catch(() => undefined);
  }

  /** Sends push notifications to participants whose devices are not connected. */
  private async notifyPush(
    senderId: string,
    conversationId: string,
    type: ConversationType,
    title: string | null,
    message: MessageView,
    participants: string[],
  ): Promise<void> {
    if (!this.push.isEnabled()) return;
    const recipients = participants.filter((id) => id !== senderId);
    if (recipients.length === 0) return;
    // A connected device gets the real-time event. Other devices of the same
    // user still get push; one open socket must not silence the account.
    const skipDeviceIds = [
      ...new Set(recipients.flatMap((id) => this.realtime.connectedDeviceIds(id))),
    ];
    const sender = await this.prisma.user.findUnique({
      where: { id: senderId },
      include: { profile: true },
    });
    if (!sender) return;
    let preview = message.body;
    if (preview.length === 0) {
      preview =
        message.kind === 'IMAGE'
          ? 'Photo'
          : message.kind === 'AUDIO'
            ? 'Voice message'
            : message.kind === 'VIDEO'
              ? 'Video'
              : message.attachment?.fileName ?? 'File';
    }
    if (preview.length > 140) preview = `${preview.slice(0, 137)}...`;
    await this.push.notifyNewMessage({
      senderId,
      senderName: sender.profile?.displayName ?? sender.username,
      conversationId,
      conversationType: type,
      conversationTitle: title,
      preview,
      recipientUserIds: recipients,
      skipDeviceIds,
    });
  }

  async markRead(
    userId: string,
    conversationId: string,
    upToSeq: number,
  ): Promise<ReadResult> {
    await this.requireParticipant(userId, conversationId);
    await this.prisma.conversationParticipant.updateMany({
      where: { conversationId, userId, lastReadSeq: { lt: upToSeq } },
      data: { lastReadSeq: upToSeq },
    });
    const participant = await this.prisma.conversationParticipant.findUniqueOrThrow({
      where: { conversationId_userId: { conversationId, userId } },
    });
    const result: ReadResult = {
      conversationId,
      userId,
      upToSeq: participant.lastReadSeq,
    };
    if (participant.lastReadSeq > 0) {
      const participants = await this.participantIds(conversationId);
      this.realtime.emitToUsers(participants, {
        type: 'message.read',
        ...result,
      });
    }
    return result;
  }

  private async buildConversationView(
    userId: string,
    conversationId: string,
  ): Promise<ConversationView> {
    const row = await this.prisma.conversationParticipant.findUniqueOrThrow({
      where: { conversationId_userId: { conversationId, userId } },
      include: {
        conversation: {
          include: {
            participants: { include: { user: { include: userInclude } } },
            messages: {
              orderBy: { seq: 'desc' },
              take: 1,
              include: messageInclude,
            },
          },
        },
      },
    });
    return this.toConversationView(row, userId);
  }

  private async toConversationView(
    row: Prisma.ConversationParticipantGetPayload<{
      include: {
        conversation: {
          include: {
            participants: { include: { user: { include: typeof userInclude } } };
            messages: { include: typeof messageInclude };
          };
        };
      };
    }>,
    userId: string,
  ): Promise<ConversationView> {
    const conversation = row.conversation;
    const other = conversation.participants.find((p) => p.userId !== userId);
    const isDirect = conversation.type === 'DIRECT';
    const lastMessage = conversation.messages[0] ? toMessageView(conversation.messages[0]) : null;
    const unreadCount = await this.prisma.message.count({
      where: {
        conversationId: conversation.id,
        seq: { gt: row.lastReadSeq },
        senderId: { not: userId },
        OR: [{ expiresAt: null }, { expiresAt: { gt: new Date() } }],
      },
    });
    return {
      id: conversation.id,
      type: conversation.type,
      title: conversation.title,
      description: conversation.description,
      disappearingSeconds: conversation.disappearingSeconds,
      createdAt: conversation.createdAt,
      updatedAt: conversation.updatedAt,
      peer: isDirect && other ? toPeer(other.user) : null,
      lastMessage,
      unreadCount,
      myLastReadSeq: row.lastReadSeq,
      peerLastReadSeq: isDirect && other ? other.lastReadSeq : null,
      myRole: row.role,
      memberCount: conversation.participants.length,
    };
  }

  /** Deletes every expired message in every conversation, with their files. */
  async purgeAllExpired(): Promise<number> {
    return this.purgeExpired();
  }

  /**
   * Deletes messages whose disappearing time has passed, with their files.
   * Without conversation IDs it scans every conversation. Returns the count.
   */
  private async purgeExpired(conversationIds?: string[]): Promise<number> {
    if (conversationIds && conversationIds.length === 0) return 0;
    const expired = await this.prisma.message.findMany({
      where: {
        ...(conversationIds ? { conversationId: { in: conversationIds } } : {}),
        expiresAt: { lte: new Date() },
      },
      select: { id: true, attachment: { select: { storageKey: true } } },
    });
    if (expired.length === 0) return 0;
    await this.prisma.message.deleteMany({
      where: { id: { in: expired.map((message) => message.id) } },
    });
    for (const message of expired) {
      if (message.attachment) {
        await this.media.removeFile(message.attachment.storageKey).catch(() => undefined);
      }
    }
    return expired.length;
  }

  private emitConversationUpdated(conversationId: string, userIds?: string[]): void {
    const emit = (ids: string[]) =>
      this.realtime.emitToUsers(ids, {
        type: 'conversation.updated',
        conversationId,
      });
    if (userIds) {
      emit(userIds);
      return;
    }
    void this.participantIds(conversationId)
      .then((ids) => emit(ids))
      .catch(() => undefined);
  }

  private async touchConversation(conversationId: string): Promise<void> {
    await this.prisma.conversation.update({
      where: { id: conversationId },
      data: { updatedAt: new Date() },
    });
  }

  private requireRole(role: ParticipantRole, allowed: ParticipantRole[]): void {
    if (!allowed.includes(role)) {
      throw new ForbiddenException('You do not have permission to do this');
    }
  }

  private async requireGroupMember(userId: string, conversationId: string) {
    const participant = await this.requireParticipant(userId, conversationId);
    const conversation = await this.prisma.conversation.findUniqueOrThrow({
      where: { id: conversationId },
      select: { type: true },
    });
    if (conversation.type !== 'GROUP') {
      throw new BadRequestException('Not a group conversation');
    }
    return participant;
  }

  private async participantIds(conversationId: string): Promise<string[]> {
    const rows = await this.prisma.conversationParticipant.findMany({
      where: { conversationId },
      select: { userId: true },
    });
    return rows.map((r) => r.userId);
  }

  private async requireParticipant(userId: string, conversationId: string) {
    const participant = await this.prisma.conversationParticipant.findUnique({
      where: { conversationId_userId: { conversationId, userId } },
    });
    if (!participant) throw new NotFoundException('Conversation not found');
    return participant;
  }
}
