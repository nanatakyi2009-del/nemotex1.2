import {
  BadRequestException,
  ConflictException,
  ForbiddenException,
  Inject,
  Injectable,
  NotFoundException,
} from '@nestjs/common';
import { randomUUID } from 'node:crypto';
import { PrismaService } from '../prisma/prisma.service';
import { RealtimeService } from '../messaging/realtime.service';
import { assertCallsEnabled, CallConfig, CALL_CONFIG } from './calls.config';
import { AnswerCallDto, CallKind, IceCandidateDto, StartCallDto } from './calls.dto';

export type CallStatus = 'RINGING' | 'ACTIVE' | 'ENDED' | 'DECLINED';

export interface CallView {
  id: string;
  conversationId: string;
  kind: CallKind;
  status: CallStatus;
  callerId: string;
  calleeId: string;
  createdAt: Date;
  answeredAt: Date | null;
  endedAt: Date | null;
}

interface CallRecord extends CallView {
  offer: string;
  answer: string | null;
}

const STALE_CALL_MS = 2 * 60 * 60 * 1000;

/**
 * Voice and video call signaling. Media travels directly between the two
 * phones over WebRTC; this service only holds the offer/answer/ICE state and
 * forwards signaling events over the existing WebSocket. Call state is kept in
 * memory because calls are short-lived, so a server restart drops ringing and
 * active calls.
 */
@Injectable()
export class CallsService {
  private readonly calls = new Map<string, CallRecord>();

  constructor(
    private readonly prisma: PrismaService,
    private readonly realtime: RealtimeService,
    @Inject(CALL_CONFIG) private readonly config: CallConfig,
  ) {}

  getConfig(): CallConfig {
    return this.config;
  }

  async startCall(userId: string, dto: StartCallDto): Promise<CallView> {
    assertCallsEnabled(this.config);
    this.pruneStale();

    const conversation = await this.prisma.conversation.findUnique({
      where: { id: dto.conversationId },
      include: {
        participants: {
          include: { user: { include: { profile: true } } },
        },
      },
    });
    const mine = conversation?.participants.find((p) => p.userId === userId);
    if (!conversation || !mine) throw new NotFoundException('Conversation not found');
    if (conversation.type !== 'DIRECT' || conversation.participants.length !== 2) {
      throw new BadRequestException('Calls are available in direct chats only');
    }
    const callee = conversation.participants.find((p) => p.userId !== userId);
    if (!callee) throw new BadRequestException('Calls are available in direct chats only');

    if (this.activeCallFor(userId) || this.activeCallFor(callee.userId)) {
      throw new ConflictException('One of the users is already in a call');
    }

    const now = new Date();
    const call: CallRecord = {
      id: randomUUID(),
      conversationId: conversation.id,
      kind: dto.kind,
      status: 'RINGING',
      callerId: userId,
      calleeId: callee.userId,
      createdAt: now,
      answeredAt: null,
      endedAt: null,
      offer: dto.sdpOffer,
      answer: null,
    };
    this.calls.set(call.id, call);

    const p = mine.user.profile;
    this.realtime.emitToUsers([callee.userId], {
      type: 'call.incoming',
      callId: call.id,
      conversationId: call.conversationId,
      kind: call.kind,
      sdpOffer: call.offer,
      from: {
        id: mine.user.id,
        username: mine.user.username,
        displayName: p?.displayName ?? mine.user.username,
        avatarUrl: p?.avatarUrl ?? null,
      },
    });
    return toView(call);
  }

  answer(userId: string, callId: string, dto: AnswerCallDto): CallView {
    const call = this.findForParticipant(userId, callId);
    if (call.calleeId !== userId) throw new ForbiddenException('Only the callee can answer');
    if (call.status !== 'RINGING') throw new ConflictException('Call is not ringing');
    call.status = 'ACTIVE';
    call.answer = dto.sdpAnswer;
    call.answeredAt = new Date();
    this.realtime.emitToUsers([call.callerId], {
      type: 'call.answered',
      callId: call.id,
      sdpAnswer: dto.sdpAnswer,
    });
    return toView(call);
  }

  relayIce(userId: string, callId: string, dto: IceCandidateDto): void {
    const call = this.findForParticipant(userId, callId);
    if (call.status !== 'RINGING' && call.status !== 'ACTIVE') {
      throw new ConflictException('Call has ended');
    }
    const peerId = call.callerId === userId ? call.calleeId : call.callerId;
    this.realtime.emitToUsers([peerId], {
      type: 'call.ice',
      callId: call.id,
      candidate: dto.candidate,
      sdpMid: dto.sdpMid ?? null,
      sdpMLineIndex: dto.sdpMLineIndex ?? null,
    });
  }

  decline(userId: string, callId: string): void {
    const call = this.findForParticipant(userId, callId);
    if (call.calleeId !== userId) throw new ForbiddenException('Only the callee can decline');
    if (call.status !== 'RINGING') throw new ConflictException('Call is not ringing');
    call.status = 'DECLINED';
    call.endedAt = new Date();
    this.realtime.emitToUsers([call.callerId], { type: 'call.declined', callId: call.id });
  }

  end(userId: string, callId: string): void {
    const call = this.findForParticipant(userId, callId);
    if (call.status === 'ENDED' || call.status === 'DECLINED') return;
    const wasRinging = call.status === 'RINGING';
    call.status = 'ENDED';
    call.endedAt = new Date();
    const peerId = call.callerId === userId ? call.calleeId : call.callerId;
    this.realtime.emitToUsers([peerId], {
      type: 'call.ended',
      callId: call.id,
      reason: wasRinging && call.callerId === userId ? 'canceled' : 'ended',
    });
  }

  get(userId: string, callId: string): CallView {
    return toView(this.findForParticipant(userId, callId));
  }

  private findForParticipant(userId: string, callId: string): CallRecord {
    const call = this.calls.get(callId);
    if (!call || (call.callerId !== userId && call.calleeId !== userId)) {
      throw new NotFoundException('Call not found');
    }
    return call;
  }

  private activeCallFor(userId: string): CallRecord | undefined {
    for (const call of this.calls.values()) {
      if (call.status !== 'RINGING' && call.status !== 'ACTIVE') continue;
      if (call.callerId === userId || call.calleeId === userId) return call;
    }
    return undefined;
  }

  private pruneStale(): void {
    const cutoff = Date.now() - STALE_CALL_MS;
    for (const [id, call] of this.calls) {
      if (call.endedAt !== null && call.endedAt.getTime() < cutoff) this.calls.delete(id);
    }
  }
}

function toView(call: CallRecord): CallView {
  return {
    id: call.id,
    conversationId: call.conversationId,
    kind: call.kind,
    status: call.status,
    callerId: call.callerId,
    calleeId: call.calleeId,
    createdAt: call.createdAt,
    answeredAt: call.answeredAt,
    endedAt: call.endedAt,
  };
}
