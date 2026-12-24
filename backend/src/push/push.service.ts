import { Inject, Injectable, Logger, Optional } from '@nestjs/common';
import { sign } from 'node:crypto';
import { DevicePlatform } from '@prisma/client';
import { PrismaService } from '../prisma/prisma.service';

export interface PushMessage {
  token: string;
  title: string;
  body: string;
  data: Record<string, string>;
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
        body: JSON.stringify({
          message: {
            token: message.token,
            notification: { title: message.title, body: message.body },
            data: message.data,
            android: { priority: 'HIGH' },
          },
        }),
      });
      if (response.ok) return { token: message.token, ok: true, unregistered: false };
      const text = await response.text().catch(() => '');
      this.logger.warn(`FCM rejected a message: ${response.status} ${text}`);
      const unregistered =
        response.status === 404 || text.includes('UNREGISTERED') || text.includes('INVALID_ARGUMENT');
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

export interface NotifyMessageInput {
  senderId: string;
  senderName: string;
  conversationId: string;
  conversationType: 'DIRECT' | 'GROUP';
  conversationTitle: string | null;
  preview: string;
  /** Participants who should be notified, sender excluded by the caller. */
  recipientUserIds: string[];
}

@Injectable()
export class PushService {
  private readonly logger = new Logger(PushService.name);

  constructor(
    private readonly prisma: PrismaService,
    @Optional() @Inject(PUSH_TRANSPORT) private readonly transport: PushTransport | null,
  ) {}

  async register(userId: string, token: string, platform: DevicePlatform): Promise<void> {
    await this.prisma.pushToken.upsert({
      where: { token },
      create: { token, userId, platform },
      update: { userId, platform },
    });
  }

  async unregister(userId: string, token: string): Promise<void> {
    await this.prisma.pushToken.deleteMany({ where: { token, userId } });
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
      select: { token: true, userId: true },
    });
    if (tokens.length === 0) return 0;

    // Each recipient can turn push off, or keep push but hide message text.
    const settings = await this.prisma.notificationSetting.findMany({
      where: { userId: { in: input.recipientUserIds } },
    });
    const byUser = new Map(settings.map((row) => [row.userId, row]));
    const enabledTokens = tokens.filter((row) => byUser.get(row.userId)?.pushEnabled ?? true);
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
      const result = await this.transport.send({
        token: row.token,
        title: stealth ? 'NEMOTEX' : title,
        body: stealth ? 'New message' : previewAllowed ? bodyWithText : genericBody,
        data: {
          type: 'message.new',
          conversationId: input.conversationId,
        },
      });
      if (result.ok) sent += 1;
      if (result.unregistered) {
        await this.prisma.pushToken.deleteMany({ where: { token: row.token } }).catch(() => undefined);
      }
    }
    return sent;
  }
}
