import { Inject, Injectable, Logger, Optional } from '@nestjs/common';
import { sign } from 'node:crypto';
import { DevicePlatform } from '@prisma/client';
import { PrismaService } from '../prisma/prisma.service';

export const MESSAGE_CHANNEL_ID = 'messages';
export const INCOMING_CALL_CHANNEL_ID = 'incoming_calls';
export const DEFAULT_PUSH_TTL_SECONDS = 24 * 60 * 60;
export const DEFAULT_CALL_PUSH_TTL_SECONDS = 40;

/**
 * FCM TTL is given in whole seconds. A ringing push must expire no later than
 * the configured ringing timeout, so round down to whole seconds. A timeout
 * shorter than one second uses 0 seconds: FCM delivers the message right away
 * and does not retry it after it expires. Invalid or non-positive timeouts
 * fall back to the default ringing timeout.
 */
export function ringingPushTtlSeconds(ringingTimeoutMs: number): number {
  if (!Number.isFinite(ringingTimeoutMs) || ringingTimeoutMs <= 0) {
    return DEFAULT_CALL_PUSH_TTL_SECONDS;
  }
  return Math.max(0, Math.floor(ringingTimeoutMs / 1000));
}

export interface PushMessage {
  token: string;
  title: string;
  body: string;
  data: Record<string, string>;
  /** Android notification channel id. Defaults to the message channel. */
  channelId?: string;
  /** Notification tag and collapse key. Defaults to the conversation tag. */
  tag?: string;
  collapseKey?: string;
  ttlSeconds?: number;
  /**
   * Sends a data-only message: no top-level or Android notification block, so
   * the app always receives it in onMessageReceived and builds its own
   * notification. High priority and TTL still apply to delivery.
   */
  dataOnly?: boolean;
}

/**
 * Builds the FCM HTTP v1 message body. Message pushes carry a stable tag and
 * collapse key per conversation, a TTL and private lock-screen visibility.
 */
export function buildFcmMessage(message: PushMessage): Record<string, unknown> {
  const conversationId = message.data.conversationId;
  const defaultTag = conversationId ? `conversation-${conversationId}` : undefined;
  const tag = message.tag ?? defaultTag;
  const collapseKey = message.collapseKey ?? tag;
  const android: Record<string, unknown> = {
    priority: 'HIGH',
    ttl: `${message.ttlSeconds ?? DEFAULT_PUSH_TTL_SECONDS}s`,
  };
  if (collapseKey) android.collapse_key = collapseKey;
  if (message.dataOnly) {
    // Data-only message: FCM must not display anything itself. Android shows
    // the notification from NemotexMessagingService.onMessageReceived().
    return {
      token: message.token,
      data: message.data,
      android,
    };
  }
  const notification: Record<string, unknown> = {
    channel_id: message.channelId ?? MESSAGE_CHANNEL_ID,
    visibility: 'PRIVATE',
  };
  if (tag) notification.tag = tag;
  android.notification = notification;
  return {
    token: message.token,
    notification: { title: message.title, body: message.body },
    data: message.data,
    android,
  };
}

/**
 * True only when FCM says the registration token is no longer usable. A
 * generic INVALID_ARGUMENT (for example a bad payload) must not delete tokens.
 */
export function isUnregisteredFcmError(status: number, body: string): boolean {
  if (status === 404) return true;
  let parsed: unknown;
  try {
    parsed = JSON.parse(body);
  } catch {
    return status === 400 && /UNREGISTERED/.test(body);
  }
  const root = parsed as { error?: Record<string, unknown> } | null;
  const error = root?.error;
  if (!error) return false;
  if (error.status === 'NOT_FOUND') return true;
  const details = Array.isArray(error.details) ? error.details : [];
  for (const item of details) {
    if (!item || typeof item !== 'object') continue;
    const detail = item as {
      errorCode?: string;
      fieldViolations?: Array<{ field?: string }>;
    };
    if (detail.errorCode === 'UNREGISTERED') return true;
    if (
      detail.errorCode === 'INVALID_ARGUMENT' &&
      Array.isArray(detail.fieldViolations) &&
      detail.fieldViolations.some((violation) => violation?.field === 'message.token')
    ) {
      return true;
    }
  }
  return (
    status === 400 &&
    typeof error.message === 'string' &&
    /registration token is not a valid/i.test(error.message)
  );
}

export interface PushResult {
  token: string;
  ok: boolean;
  /** True when the provider says the token is no longer valid. */
  unregistered: boolean;
}

/** Delivers push messages to devices. Tests replace it with a recording fake. */
export interface PushTransport {
  send(message: PushMessage): Promise<PushResult>;
}

export const PUSH_TRANSPORT = Symbol('PUSH_TRANSPORT');

interface ServiceAccount {
  client_email: string;
  private_key: string;
  project_id: string;
  token_uri?: string;
}

/**
 * Firebase Cloud Messaging HTTP v1 transport. It signs a service-account JWT
 * with the built-in crypto module, swaps it for an access token, and posts
 * each message to the FCM API. No extra SDK is needed.
 */
export class FcmPushTransport implements PushTransport {
  private readonly logger = new Logger('Push');
  private readonly account: ServiceAccount;
  private accessToken: string | null = null;
  private accessTokenExpiresAt = 0;

  constructor(serviceAccountJson: string) {
    this.account = JSON.parse(serviceAccountJson) as ServiceAccount;
    if (!this.account.client_email || !this.account.private_key || !this.account.project_id) {
      throw new Error('FCM service account JSON is missing required fields');
    }
  }

  private async getAccessToken(): Promise<string> {
    const nowSeconds = Math.floor(Date.now() / 1000);
    if (this.accessToken && this.accessTokenExpiresAt > nowSeconds + 60) {
      return this.accessToken;
    }
    const tokenUri = this.account.token_uri ?? 'https://oauth2.googleapis.com/token';
    const header = base64url(JSON.stringify({ alg: 'RS256', typ: 'JWT' }));
    const claims = base64url(
      JSON.stringify({
        iss: this.account.client_email,
        scope: 'https://www.googleapis.com/auth/firebase.messaging',
        aud: tokenUri,
        iat: nowSeconds,
        exp: nowSeconds + 3600,
      }),
    );
    const unsigned = `${header}.${claims}`;
    const signature = sign('RSA-SHA256', Buffer.from(unsigned), this.account.private_key).toString(
      'base64url',
    );
    const assertion = `${unsigned}.${signature}`;
    const response = await fetch(tokenUri, {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams({
        grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer',
        assertion,
      }).toString(),
    });
    if (!response.ok) {
      const body = await response.text().catch(() => '');
      this.logger.warn(`Google token request failed: ${response.status} ${body}`);
      throw new Error(`Push authorization failed (${response.status})`);
    }
    const json = (await response.json()) as { access_token: string; expires_in: number };
    this.accessToken = json.access_token;
    this.accessTokenExpiresAt = nowSeconds + (json.expires_in ?? 3600);
    return this.accessToken;
  }

  async send(message: PushMessage): Promise<PushResult> {
    try {
      const accessToken = await this.getAccessToken();
      const url = `https://fcm.googleapis.com/v1/projects/${this.account.project_id}/messages:send`;
      const response = await fetch(url, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${accessToken}`,
          'Content-Type': 'application/json',
        },
        body: JSON.stringify({ message: buildFcmMessage(message) }),
      });
      if (response.ok) return { token: message.token, ok: true, unregistered: false };
      const text = await response.text().catch(() => '');
      this.logger.warn(`FCM rejected a message: ${response.status} ${text}`);
      const unregistered = isUnregisteredFcmError(response.status, text);
      return { token: message.token, ok: false, unregistered };
    } catch (error) {
      this.logger.warn(
        `Push delivery failed: ${error instanceof Error ? error.message : String(error)}`,
      );
      return { token: message.token, ok: false, unregistered: false };
    }
  }
}

function base64url(value: string): string {
  return Buffer.from(value, 'utf8').toString('base64url');
}

export interface NotifyIncomingCallInput {
  callerId: string;
  callerName: string;
  callerUsername?: string;
  callerAvatarUrl?: string | null;
  recipientUserId: string;
  callId: string;
  conversationId: string;
  kind: 'AUDIO' | 'VIDEO';
  /** Push expiry in seconds. Defaults to the default ringing timeout. */
  ttlSeconds?: number;
  skipDeviceIds?: string[];
}

export interface NotifyMessageInput {
  senderId: string;
  senderName: string;
  conversationId: string;
  conversationType: 'DIRECT' | 'GROUP';
  conversationTitle: string | null;
  preview: string;
  /** Participants who should be notified, sender excluded by the caller. */
  recipientUserIds: string[];
  /** Devices with an open real-time socket; only these tokens skip push. */
  skipDeviceIds?: string[];
}

@Injectable()
export class PushService {
  private readonly logger = new Logger(PushService.name);

  constructor(
    private readonly prisma: PrismaService,
    @Optional() @Inject(PUSH_TRANSPORT) private readonly transport: PushTransport | null,
  ) {}

  async register(
    userId: string,
    deviceId: string,
    token: string,
    platform: DevicePlatform,
  ): Promise<void> {
    await this.prisma.$transaction(async (tx) => {
      // A device has one current push token. Drop rotated tokens on this device.
      await tx.pushToken.deleteMany({
        where: { userId, deviceId, NOT: { token } },
      });
      await tx.pushToken.upsert({
        where: { token },
        create: { token, userId, deviceId, platform },
        update: { userId, deviceId, platform },
      });
    });
  }

  async unregister(userId: string, deviceId: string, token: string): Promise<void> {
    // Scope deletion to the requesting device so a token that was rotated or
    // re-registered on another device is never removed by this caller.
    await this.prisma.pushToken.deleteMany({ where: { token, userId, deviceId } });
  }

  /** True when a real push provider is configured. */
  isEnabled(): boolean {
    return this.transport !== null;
  }

  /**
   * Sends a new-message notification to every stored device token of the
   * recipients. Removes tokens that FCM reports as unregistered.
   */
  async notifyNewMessage(input: NotifyMessageInput): Promise<number> {
    if (!this.transport || input.recipientUserIds.length === 0) return 0;
    const tokens = await this.prisma.pushToken.findMany({
      where: { userId: { in: input.recipientUserIds }, NOT: { userId: input.senderId } },
      select: { token: true, userId: true, deviceId: true },
    });
    if (tokens.length === 0) return 0;

    // Each recipient can turn push off, or keep push but hide message text.
    const settings = await this.prisma.notificationSetting.findMany({
      where: { userId: { in: input.recipientUserIds } },
    });
    const byUser = new Map(settings.map((row) => [row.userId, row]));
    const skipDevices = new Set(input.skipDeviceIds ?? []);
    const enabledTokens = tokens.filter(
      (row) =>
        (byUser.get(row.userId)?.pushEnabled ?? true) && !skipDevices.has(row.deviceId),
    );
    if (enabledTokens.length === 0) return 0;

    const title =
      input.conversationType === 'GROUP'
        ? `${input.senderName} in ${input.conversationTitle ?? 'Group'}`
        : input.senderName;
    const bodyWithText =
      input.conversationType === 'GROUP'
        ? `${input.senderName}: ${input.preview}`
        : input.preview;
    const genericBody =
      input.conversationType === 'GROUP'
        ? `${input.senderName} sent a message`
        : 'New message';
    let sent = 0;
    for (const row of enabledTokens) {
      const settingsRow = byUser.get(row.userId);
      const previewAllowed = settingsRow?.previewEnabled ?? true;
      // Stealth Mode hides both the sender name and the message text.
      const stealth = settingsRow?.stealthEnabled ?? false;
      const tag = `conversation-${input.conversationId}`;
      const result = await this.transport.send({
        token: row.token,
        title: stealth ? 'NEMOTEX' : title,
        body: stealth ? 'New message' : previewAllowed ? bodyWithText : genericBody,
        data: {
          type: 'message.new',
          conversationId: input.conversationId,
        },
        channelId: MESSAGE_CHANNEL_ID,
        tag,
        collapseKey: tag,
        ttlSeconds: DEFAULT_PUSH_TTL_SECONDS,
      });
      if (result.ok) sent += 1;
      if (result.unregistered) {
        await this.prisma.pushToken.deleteMany({ where: { token: row.token } }).catch(() => undefined);
      }
    }
    return sent;
  }

  /**
   * Sends an incoming-call push to the recipient's devices. The payload carries
   * only the call id and caller details, uses the incoming-call channel, and
   * expires with the ringing timeout so stale calls do not notify.
   */
  async notifyIncomingCall(input: NotifyIncomingCallInput): Promise<number> {
    if (!this.transport) return 0;
    const tokens = await this.prisma.pushToken.findMany({
      where: { userId: input.recipientUserId },
      select: { token: true, deviceId: true },
    });
    if (tokens.length === 0) return 0;

    const settings = await this.prisma.notificationSetting.findMany({
      where: { userId: input.recipientUserId },
    });
    const settingsRow = settings[0];
    if (!(settingsRow?.pushEnabled ?? true)) return 0;

    const skipDevices = new Set(input.skipDeviceIds ?? []);
    const enabledTokens = tokens.filter((row) => !skipDevices.has(row.deviceId));
    if (enabledTokens.length === 0) return 0;

    const title = input.callerName || 'NEMOTEX';
    const body = input.kind === 'VIDEO' ? 'Incoming video call' : 'Incoming voice call';
    let sent = 0;
    for (const row of enabledTokens) {
      const result = await this.transport.send({
        token: row.token,
        title,
        body,
        data: {
          type: 'call.incoming',
          callId: input.callId,
          conversationId: input.conversationId,
          kind: input.kind,
          callerId: input.callerId,
          callerUsername: input.callerUsername ?? '',
          callerDisplayName: input.callerName,
          callerAvatarUrl: input.callerAvatarUrl ?? '',
          channelId: INCOMING_CALL_CHANNEL_ID,
        },
        channelId: INCOMING_CALL_CHANNEL_ID,
        dataOnly: true,
        tag: `call-${input.callId}`,
        collapseKey: `call-${input.callId}`,
        ttlSeconds: input.ttlSeconds ?? DEFAULT_CALL_PUSH_TTL_SECONDS,
      });
      if (result.ok) sent += 1;
      if (result.unregistered) {
        await this.prisma.pushToken.deleteMany({ where: { token: row.token } }).catch(() => undefined);
      }
    }
    return sent;
  }
}
