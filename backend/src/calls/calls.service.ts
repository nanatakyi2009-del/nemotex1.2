import {
  BadRequestException,
  ConflictException,
  ForbiddenException,
  Inject,
  Injectable,
  NotFoundException,
  Optional,
} from '@nestjs/common';
import { randomUUID } from 'node:crypto';
import { PrismaService } from '../prisma/prisma.service';
import { RealtimeService } from '../messaging/realtime.service';
import { PushService, ringingPushTtlSeconds } from '../push/push.service';
import {
  assertCallsEnabled,
  buildCallConfigView,
  CallConfig,
  CallConfigView,
  CALL_CONFIG,
} from './calls.config';
import {
  AnswerCallDto,
  CallKind,
  IceCandidateDto,
  IceRestartAnswerDto,
  IceRestartOfferDto,
  StartCallDto,
} from './calls.dto';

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

export interface CallCaller {
  id: string;
  username: string;
  displayName: string;
  avatarUrl: string | null;
}

/**
 * Detail view for one participant. The SDP offer is only present while the
 * call is ringing, so a callee can accept after a missed socket event or a
 * process restart without trusting any push payload.
 */
export interface CallDetailView extends CallView {
  caller: CallCaller;
  sdpOffer: string | null;
  ringingTimeoutMs: number;
}

interface CallRecord extends CallView {
  caller: CallCaller;
  offer: string;
  answer: string | null;
  restartGeneration: number;
  restartId: string | null;
  restartInitiatorId: string | null;
  restartState: 'NONE' | 'PENDING_OFFER' | 'PENDING_ANSWER' | 'COMPLETED';
  restartExpiresAt: Date | null;
  restartOffer: string | null;
  restartAnswer: string | null;
}

const STALE_CALL_MS = 2 * 60 * 60 * 1000;
const RESTART_OFFER_TIMEOUT_MS = 10_000;
const RESTART_ANSWER_TIMEOUT_MS = 10_000;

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
    @Optional() private readonly push?: PushService,
  ) {}

  private readonly ringingTimers = new Map<string, NodeJS.Timeout>();

  /**
   * Returns the ICE servers for one authenticated user. TURN credentials are
   * generated per request, bound to the user and expire after the configured
   * lifetime. The shared TURN secret stays on the server.
   */
  getConfigForUser(userId: string): CallConfigView {
    return buildCallConfigView(this.config, userId);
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
    const p = mine.user.profile;
    const from: CallCaller = {
      id: mine.user.id,
      username: mine.user.username,
      displayName: p?.displayName ?? mine.user.username,
      avatarUrl: p?.avatarUrl ?? null,
    };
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
      caller: from,
      offer: dto.sdpOffer,
      answer: null,
      restartGeneration: 0,
      restartId: null,
      restartInitiatorId: null,
      restartState: 'NONE',
      restartExpiresAt: null,
      restartOffer: null,
      restartAnswer: null,
    };
    this.calls.set(call.id, call);
    this.realtime.emitToUsers([callee.userId], {
      type: 'call.incoming',
      callId: call.id,
      conversationId: call.conversationId,
      kind: call.kind,
      sdpOffer: call.offer,
      from,
    });

    // Push is a fallback for devices without an open socket. It carries only
    // the call id and caller details, with a short TTL matching the ring time.
    const skipDevices = this.realtime.connectedDeviceIds(callee.userId);
    void this.push
      ?.notifyIncomingCall({
        callerId: mine.user.id,
        callerName: from.displayName,
        callerUsername: from.username,
        callerAvatarUrl: from.avatarUrl,
        recipientUserId: callee.userId,
        callId: call.id,
        conversationId: call.conversationId,
        kind: call.kind,
        ttlSeconds: ringingPushTtlSeconds(this.config.ringingTimeoutMs ?? 40_000),
        skipDeviceIds: skipDevices,
      })
      .catch(() => undefined);

    this.scheduleRingingTimeout(call.id);
    return toView(call);
  }

  answer(userId: string, callId: string, dto: AnswerCallDto): CallView {
    const call = this.findForParticipant(userId, callId);
    if (call.calleeId !== userId) throw new ForbiddenException('Only the callee can answer');
    if (call.status !== 'RINGING') throw new ConflictException('Call is not ringing');
    this.clearRingingTimeout(call.id);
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
    const restartActive =
      call.restartState === 'PENDING_OFFER' || call.restartState === 'PENDING_ANSWER';
    if (restartActive) {
      if (!dto.restartId || dto.generation === undefined || dto.generation === null) {
        throw new ConflictException('Restart negotiation identity is required');
      }
      if (dto.restartId !== call.restartId) {
        throw new ConflictException('Incorrect restart id');
      }
      if (dto.generation !== call.restartGeneration) {
        throw new ConflictException('Stale candidate generation');
      }
    } else if (dto.restartId || dto.generation !== undefined) {
      // Allow untagged candidates; validate if metadata is supplied.
      if (dto.restartId && dto.restartId !== call.restartId) {
        throw new ConflictException('Incorrect restart id');
      }
      if (dto.generation !== undefined && dto.generation !== null && dto.generation !== call.restartGeneration) {
        // Only reject when a restart has ever been granted.
        if (call.restartGeneration > 0) {
          throw new ConflictException('Stale candidate generation');
        }
      }
    }
    const peerId = call.callerId === userId ? call.calleeId : call.callerId;
    this.realtime.emitToUsers([peerId], {
      type: 'call.ice',
      callId: call.id,
      candidate: dto.candidate,
      sdpMid: dto.sdpMid ?? null,
      sdpMLineIndex: dto.sdpMLineIndex ?? null,
      restartId: dto.restartId ?? null,
      generation: dto.generation ?? null,
    });
  }

  decline(userId: string, callId: string): void {
    const call = this.findForParticipant(userId, callId);
    if (call.calleeId !== userId) throw new ForbiddenException('Only the callee can decline');
    if (call.status !== 'RINGING') throw new ConflictException('Call is not ringing');
    this.clearRingingTimeout(call.id);
    call.status = 'DECLINED';
    call.endedAt = new Date();
    this.realtime.emitToUsers([call.callerId], { type: 'call.declined', callId: call.id });
  }

  end(userId: string, callId: string): void {
    const call = this.findForParticipant(userId, callId);
    if (call.status === 'ENDED' || call.status === 'DECLINED') return;
    this.clearRingingTimeout(call.id);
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

  /**
   * Server-authoritative restart ownership. The original caller is preferred.
   *
   * Ownership rules, all applied synchronously so two requests cannot both
   * receive a new grant:
   * - A live restart is owned by exactly one participant. The owner may re-read
   *   its grant idempotently, but nobody may take it over before it expires.
   * - A fresh restart (state NONE) is granted only to the original caller.
   * - An expired restart, or a completed one, may be replaced by a new grant.
   *   The replacement gets a new restart id and a higher generation, so the
   *   previous owner can no longer submit an offer or answer for the old id.
   * - The first request that replaces an expired restart wins; a later request
   *   sees a live restart and is rejected, so takeover ownership cannot split.
   */
  beginIceRestart(
    userId: string,
    callId: string,
  ): { restartId: string; generation: number } {
    const call = this.findForParticipant(userId, callId);
    if (call.status !== 'ACTIVE') throw new ConflictException('Call is not active');
    const now = Date.now();
    const live =
      call.restartState === 'PENDING_OFFER' ||
      call.restartState === 'PENDING_ANSWER';
    const expired = live && this.isRestartExpired(call, now);

    // A fresh restart has never been initiated for this call. The original
    // caller is the preferred initiator; the callee may only fall back after
    // an actual server-side expiry of a prior restart.
    const fresh = call.restartState === 'NONE' && call.restartGeneration === 0;
    if (fresh && userId !== call.callerId) {
      throw new ConflictException('Only the original caller can start a fresh restart');
    }

    // A live, unexpired restart keeps its current owner. Re-reading the grant
    // is idempotent for that owner; everyone else must wait for expiry.
    if (live && !expired) {
      if (call.restartInitiatorId === userId && call.restartId) {
        return { restartId: call.restartId, generation: call.restartGeneration };
      }
      throw new ConflictException('Another participant owns the restart');
    }

    // Grant a new generation. This also replaces an expired restart, which
    // revokes the previous owner's id and generation atomically.
    call.restartGeneration += 1;
    call.restartId = randomUUID();
    call.restartInitiatorId = userId;
    call.restartState = 'PENDING_OFFER';
    call.restartExpiresAt = new Date(now + RESTART_OFFER_TIMEOUT_MS);
    call.restartOffer = null;
    call.restartAnswer = null;
    return { restartId: call.restartId, generation: call.restartGeneration };
  }

  private isRestartExpired(call: CallRecord, now: number): boolean {
    return call.restartExpiresAt !== null && call.restartExpiresAt.getTime() <= now;
  }

  /**
   * Relays a restart offer from the granted owner. Duplicate offers with the
   * same restart ID and SDP are accepted idempotently.
   */
  submitIceRestartOffer(
    userId: string,
    callId: string,
    dto: IceRestartOfferDto,
  ): { restartId: string; generation: number } {
    const call = this.findForParticipant(userId, callId);
    if (call.status !== 'ACTIVE') throw new ConflictException('Call is not active');
    if (call.restartInitiatorId !== userId) {
      throw new ForbiddenException('Only the restart owner can send an offer');
    }
    if (
      call.restartId !== dto.restartId ||
      call.restartGeneration !== dto.generation
    ) {
      throw new ConflictException('Stale or unknown restart');
    }
    const now = Date.now();
    if (this.isRestartExpired(call, now)) {
      throw new ConflictException('Restart offer timed out');
    }
    if (call.restartState === 'PENDING_ANSWER') {
      if (call.restartOffer === dto.sdpOffer) {
        return { restartId: call.restartId, generation: call.restartGeneration };
      }
      throw new ConflictException('Restart offer already submitted');
    }
    if (call.restartState !== 'PENDING_OFFER') {
      throw new ConflictException('Restart is not waiting for an offer');
    }
    call.restartOffer = dto.sdpOffer;
    call.restartState = 'PENDING_ANSWER';
    call.restartExpiresAt = new Date(now + RESTART_ANSWER_TIMEOUT_MS);
    const peerId = call.callerId === userId ? call.calleeId : call.callerId;
    this.realtime.emitToUsers([peerId], {
      type: 'call.ice_restart',
      callId: call.id,
      restartId: dto.restartId,
      generation: dto.generation,
      sdpOffer: dto.sdpOffer,
    });
    return { restartId: dto.restartId, generation: dto.generation };
  }

  /**
   * Relays a restart answer. The owner receives it and applies it locally.
   */
  submitIceRestartAnswer(
    userId: string,
    callId: string,
    dto: IceRestartAnswerDto,
  ): { restartId: string; generation: number } {
    const call = this.findForParticipant(userId, callId);
    if (call.status !== 'ACTIVE') throw new ConflictException('Call is not active');
    if (call.restartInitiatorId === userId) {
      throw new ForbiddenException('The restart owner cannot answer its own offer');
    }
    if (
      call.restartId !== dto.restartId ||
      call.restartGeneration !== dto.generation
    ) {
      throw new ConflictException('Stale or unknown restart');
    }
    const now = Date.now();
    if (this.isRestartExpired(call, now)) {
      throw new ConflictException('Restart answer timed out');
    }
    if (call.restartState === 'COMPLETED') {
      if (call.restartAnswer === dto.sdpAnswer) {
        return { restartId: call.restartId, generation: call.restartGeneration };
      }
      throw new ConflictException('Restart already answered');
    }
    if (call.restartState !== 'PENDING_ANSWER') {
      throw new ConflictException('Restart is not waiting for an answer');
    }
    call.restartAnswer = dto.sdpAnswer;
    call.restartState = 'COMPLETED';
    call.restartExpiresAt = null;
    this.realtime.emitToUsers([call.restartInitiatorId as string], {
      type: 'call.ice_restart_answered',
      callId: call.id,
      restartId: dto.restartId,
      generation: dto.generation,
      sdpAnswer: dto.sdpAnswer,
    });
    return { restartId: dto.restartId, generation: dto.generation };
  }

  get(userId: string, callId: string): CallDetailView {
    const call = this.findForParticipant(userId, callId);
    return {
      ...toView(call),
      caller: { ...call.caller },
      // Only participants reach this method, and the offer is only useful for a
      // ringing call. Hide it once the call is answered, ended or declined.
      sdpOffer: call.status === 'RINGING' ? call.offer : null,
      ringingTimeoutMs: this.config.ringingTimeoutMs ?? 40_000,
    };
  }

  private scheduleRingingTimeout(callId: string): void {
    this.clearRingingTimeout(callId);
    const timer = setTimeout(() => {
      this.handleRingingTimeout(callId);
    }, this.config.ringingTimeoutMs ?? 40_000);
    timer.unref?.();
    this.ringingTimers.set(callId, timer);
  }

  private clearRingingTimeout(callId: string): void {
    const timer = this.ringingTimers.get(callId);
    if (timer) clearTimeout(timer);
    this.ringingTimers.delete(callId);
  }

  private handleRingingTimeout(callId: string): void {
    const call = this.calls.get(callId);
    if (!call || call.status !== 'RINGING') return;
    call.status = 'ENDED';
    call.endedAt = new Date();
    this.clearRingingTimeout(callId);
    this.realtime.emitToUsers([call.callerId, call.calleeId], {
      type: 'call.ended',
      callId: call.id,
      reason: 'missed',
    });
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
