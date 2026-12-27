import {
  BadRequestException,
  ConflictException,
  Injectable,
  UnauthorizedException,
} from '@nestjs/common';
import { JwtService } from '@nestjs/jwt';
import { Prisma, User } from '@prisma/client';
import * as argon2 from 'argon2';
import type { HashOptions } from 'argon2';
import { createHash, randomBytes } from 'node:crypto';
import { EmailService } from '../email/email.service';
import { PrismaService } from '../prisma/prisma.service';
import { SmsService } from '../sms/sms.service';
import { ProfileFields, toProfileFields } from '../users/customization';
import {
  accessSecret,
  accessTtlSeconds,
  AccessTokenPayload,
  refreshTtlDays,
} from './auth.config';
import { DeviceDto, LoginDto, RegisterDto, VerifyChannel } from './dto';

export interface PublicUser {
  id: string;
  email: string;
  phone: string | null;
  username: string;
  emailVerified: boolean;
  createdAt: Date;
  profile: ProfileFields;
}

export interface TokenPair {
  accessToken: string;
  accessTokenExpiresAt: string;
  refreshToken: string;
  refreshTokenExpiresAt: string;
}

export interface AuthResult {
  user: PublicUser;
  tokens: TokenPair;
}

const VERIFY_TTL_MS = 24 * 60 * 60 * 1000;
const RESET_TTL_MS = 60 * 60 * 1000;

const ARGON2_OPTIONS: HashOptions = {
  type: argon2.argon2id,
  memoryCost: 19_456,
  timeCost: 2,
  parallelism: 1,
};

function sha256(value: string): string {
  return createHash('sha256').update(value).digest('hex');
}

@Injectable()
export class AuthService {
  constructor(
    private readonly prisma: PrismaService,
    private readonly jwt: JwtService,
    private readonly email: EmailService,
    private readonly sms: SmsService,
  ) {}

  private toPublicUser(user: User, profile: PublicUser['profile']): PublicUser {
    return {
      id: user.id,
      email: user.email,
      phone: user.phone,
      username: user.username,
      emailVerified: user.emailVerified,
      createdAt: user.createdAt,
      profile,
    };
  }

  private async resolveDevice(
    tx: Prisma.TransactionClient,
    userId: string,
    device?: DeviceDto,
  ): Promise<string> {
    if (device) {
      const created = await tx.device.create({
        data: { userId, name: device.name, platform: device.platform },
      });
      return created.id;
    }
    const existing = await tx.device.findFirst({
      where: { userId },
      orderBy: { createdAt: 'asc' },
    });
    if (existing) return existing.id;
    const created = await tx.device.create({
      data: { userId, name: 'Unnamed device', platform: 'ANDROID' },
    });
    return created.id;
  }

  private async issueTokens(
    tx: Prisma.TransactionClient,
    user: User,
    deviceId: string,
  ): Promise<{ tokens: TokenPair; sessionId: string }> {
    const refreshToken = randomBytes(48).toString('base64url');
    const refreshExpires = new Date(
      Date.now() + refreshTtlDays() * 24 * 60 * 60 * 1000,
    );
    const session = await tx.session.create({
      data: {
        userId: user.id,
        deviceId,
        refreshTokenHash: sha256(refreshToken),
        expiresAt: refreshExpires,
      },
    });
    const accessExpires = new Date(Date.now() + accessTtlSeconds() * 1000);
    const accessToken = await this.signAccessToken({
      sub: user.id,
      sid: session.id,
      did: deviceId,
    });
    return {
      sessionId: session.id,
      tokens: {
        accessToken,
        accessTokenExpiresAt: accessExpires.toISOString(),
        refreshToken,
        refreshTokenExpiresAt: refreshExpires.toISOString(),
      },
    };
  }

  private signAccessToken(payload: {
    sub: string;
    sid: string;
    did: string;
  }): Promise<string> {
    return this.jwt.signAsync(payload, {
      secret: accessSecret(),
      expiresIn: accessTtlSeconds(),
    });
  }

  async register(dto: RegisterDto): Promise<AuthResult> {
    const passwordHash = await argon2.hash(dto.password, ARGON2_OPTIONS);
    try {
      const { user, profile, tokens } = await this.prisma.$transaction(
        async (tx) => {
          const created = await tx.user.create({
            data: {
              email: dto.email,
              phone: dto.phone ?? null,
              username: dto.username,
              passwordHash,
              profile: {
                create: { displayName: dto.displayName.trim() },
              },
            },
            include: { profile: true },
          });
          const deviceId = await this.resolveDevice(tx, created.id, dto.device);
          const { tokens: issued } = await this.issueTokens(tx, created, deviceId);
          const p = created.profile;
          return {
            user: created,
            profile: toProfileFields(p, dto.displayName.trim()),
            tokens: issued,
          };
        },
      );
      // Send the verification code without blocking or failing registration.
      // If email delivery fails and a phone is on the account, fall back to SMS.
      const code = await this.issueEmailCode(user.id, 'VERIFY_EMAIL', VERIFY_TTL_MS);
      const emailed = await this.email.trySend('verify', user.email, code);
      if (!emailed && user.phone) {
        await this.sms.trySendVerificationCode(user.phone, code);
      }
      return { user: this.toPublicUser(user, profile), tokens };
    } catch (error) {
      if (
        error instanceof Prisma.PrismaClientKnownRequestError &&
        error.code === 'P2002'
      ) {
        const target = Array.isArray(error.meta?.target) ? error.meta.target : [];
        if (target.includes('email')) {
          throw new ConflictException('That email is already in use');
        }
        if (target.includes('username')) {
          throw new ConflictException('That username is already taken');
        }
        if (target.includes('phone')) {
          throw new ConflictException('That phone number is already in use');
        }
        throw new ConflictException('Email, username or phone is already registered');
      }
      throw error;
    }
  }

  async login(dto: LoginDto): Promise<AuthResult> {
    const user = await this.prisma.user.findFirst({
      where: {
        OR: [{ email: dto.identifier }, { username: dto.identifier }],
      },
      include: { profile: true },
    });
    const invalid = new UnauthorizedException('Invalid credentials');
    if (!user) throw invalid;
    const ok = await argon2.verify(user.passwordHash, dto.password).catch(() => false);
    if (!ok) throw invalid;

    const result = await this.prisma.$transaction(async (tx) => {
      const deviceId = await this.resolveDevice(tx, user.id, dto.device);
      await tx.device.update({
        where: { id: deviceId },
        data: { lastSeenAt: new Date() },
      });
      const { tokens } = await this.issueTokens(tx, user, deviceId);
      return tokens;
    });
    const p = user.profile;
    return {
      user: this.toPublicUser(user, toProfileFields(p, user.username)),
      tokens: result,
    };
  }

  async refresh(refreshToken: string): Promise<TokenPair> {
    const presentedHash = sha256(refreshToken);
    let session = await this.prisma.session.findUnique({
      where: { refreshTokenHash: presentedHash },
      include: { user: true },
    });

    // A token that was already rotated away is being reused: treat it as
    // compromise and revoke every session of that user.
    if (!session) {
      const reused = await this.prisma.session.findUnique({
        where: { previousRefreshTokenHash: presentedHash },
        select: { userId: true },
      });
      if (reused) {
        await this.prisma.session.updateMany({
          where: { userId: reused.userId, revokedAt: null },
          data: { revokedAt: new Date() },
        });
        await this.prisma.pushToken.deleteMany({ where: { userId: reused.userId } });
      }
      throw new UnauthorizedException('Invalid refresh token');
    }
    if (session.refreshTokenHash !== presentedHash) {
      throw new UnauthorizedException('Invalid refresh token');
    }

    // Reuse of a revoked token is treated as compromise: revoke every session.
    if (session.revokedAt) {
      await this.prisma.session.updateMany({
        where: { userId: session.userId, revokedAt: null },
        data: { revokedAt: new Date() },
      });
      await this.prisma.pushToken.deleteMany({ where: { userId: session.userId } });
      throw new UnauthorizedException('Invalid refresh token');
    }
    if (session.expiresAt.getTime() <= Date.now()) {
      throw new UnauthorizedException('Refresh token expired');
    }

    const nextRefresh = randomBytes(48).toString('base64url');
    const nextExpires = new Date(
      Date.now() + refreshTtlDays() * 24 * 60 * 60 * 1000,
    );
    const rotated = await this.prisma.session.updateMany({
      where: { id: session.id, refreshTokenHash: presentedHash, revokedAt: null },
      data: {
        previousRefreshTokenHash: presentedHash,
        refreshTokenHash: sha256(nextRefresh),
        expiresAt: nextExpires,
      },
    });
    if (rotated.count !== 1) {
      throw new UnauthorizedException('Invalid refresh token');
    }
    await this.prisma.device.update({
      where: { id: session.deviceId },
      data: { lastSeenAt: new Date() },
    });
    const accessExpires = new Date(Date.now() + accessTtlSeconds() * 1000);
    return {
      accessToken: await this.signAccessToken({
        sub: session.userId,
        sid: session.id,
        did: session.deviceId,
      }),
      accessTokenExpiresAt: accessExpires.toISOString(),
      refreshToken: nextRefresh,
      refreshTokenExpiresAt: nextExpires.toISOString(),
    };
  }

  /** Creates a one-time code for a user and returns the plain code. */
  private async issueEmailCode(
    userId: string,
    type: 'VERIFY_EMAIL' | 'RESET_PASSWORD',
    ttlMs: number,
  ): Promise<string> {
    const code = randomBytes(5).toString('hex').toUpperCase();
    await this.prisma.emailToken.deleteMany({ where: { userId, type } });
    await this.prisma.emailToken.create({
      data: {
        userId,
        type,
        codeHash: sha256(code),
        expiresAt: new Date(Date.now() + ttlMs),
      },
    });
    return code;
  }

  private async consumeEmailCode(
    userId: string,
    type: 'VERIFY_EMAIL' | 'RESET_PASSWORD',
    rawCode: string,
  ): Promise<void> {
    const codeHash = sha256(rawCode.trim().toUpperCase());
    const token = await this.prisma.emailToken.findUnique({ where: { codeHash } });
    if (
      !token ||
      token.userId !== userId ||
      token.type !== type ||
      token.usedAt !== null ||
      token.expiresAt.getTime() <= Date.now()
    ) {
      throw new BadRequestException('Invalid or expired code');
    }
    const marked = await this.prisma.emailToken.updateMany({
      where: { id: token.id, usedAt: null },
      data: { usedAt: new Date() },
    });
    if (marked.count !== 1) throw new BadRequestException('Invalid or expired code');
  }

  /** Sends a fresh verification code by email, or by SMS when asked. */
  async requestEmailVerification(userId: string, channel: VerifyChannel = 'EMAIL'): Promise<void> {
    const user = await this.prisma.user.findUniqueOrThrow({ where: { id: userId } });
    if (user.emailVerified) throw new BadRequestException('Email is already verified');
    if (channel === 'SMS' && !user.phone) {
      throw new BadRequestException('No phone number on this account');
    }
    const code = await this.issueEmailCode(userId, 'VERIFY_EMAIL', VERIFY_TTL_MS);
    if (channel === 'SMS') {
      await this.sms.sendVerificationCode(user.phone as string, code);
    } else {
      await this.email.sendVerificationCode(user.email, code);
    }
  }

  /** Confirms the email address with a code and returns the updated user. */
  async verifyEmail(userId: string, code: string): Promise<PublicUser> {
    await this.consumeEmailCode(userId, 'VERIFY_EMAIL', code);
    const user = await this.prisma.user.update({
      where: { id: userId },
      data: { emailVerified: true },
      include: { profile: true },
    });
    const p = user.profile;
    return this.toPublicUser(user, toProfileFields(p, user.username));
  }

  /**
   * Sends a reset code when the email belongs to an account. It never reveals
   * whether the account exists.
   */
  async requestPasswordReset(email: string): Promise<void> {
    const normalized = email.trim().toLowerCase();
    const user = await this.prisma.user.findUnique({ where: { email: normalized } });
    if (!user) return;
    const code = await this.issueEmailCode(user.id, 'RESET_PASSWORD', RESET_TTL_MS);
    await this.email.trySend('reset', user.email, code);
  }

  /** Sets a new password after a valid code and ends every existing session. */
  async resetPassword(email: string, code: string, newPassword: string): Promise<void> {
    const normalized = email.trim().toLowerCase();
    const user = await this.prisma.user.findUnique({ where: { email: normalized } });
    if (!user) throw new BadRequestException('Invalid or expired code');
    await this.consumeEmailCode(user.id, 'RESET_PASSWORD', code);
    const passwordHash = await argon2.hash(newPassword, ARGON2_OPTIONS);
    await this.prisma.$transaction([
      this.prisma.user.update({ where: { id: user.id }, data: { passwordHash } }),
      this.prisma.session.updateMany({
        where: { userId: user.id, revokedAt: null },
        data: { revokedAt: new Date() },
      }),
      this.prisma.pushToken.deleteMany({ where: { userId: user.id } }),
      this.prisma.emailToken.deleteMany({ where: { userId: user.id, type: 'RESET_PASSWORD' } }),
    ]);
  }

  /** Ends this session and removes this device's push tokens when no session stays active. */
  async logout(userId: string, sessionId: string, deviceId: string): Promise<void> {
    await this.prisma.$transaction(async (tx) => {
      await tx.session.updateMany({
        where: { id: sessionId, userId, revokedAt: null },
        data: { revokedAt: new Date() },
      });
      const remaining = await tx.session.count({
        where: { userId, deviceId, revokedAt: null, expiresAt: { gt: new Date() } },
      });
      if (remaining === 0) {
        await tx.pushToken.deleteMany({ where: { userId, deviceId } });
      }
    });
  }

  async isSessionActive(userId: string, sessionId: string): Promise<boolean> {
    const session = await this.prisma.session.findFirst({
      where: { id: sessionId, userId, revokedAt: null, expiresAt: { gt: new Date() } },
      select: { id: true },
    });
    return session !== null;
  }

  /**
   * Verifies an access token for HTTP and WebSocket clients. Throws
   * UnauthorizedException when the token is invalid, expired or its session
   * was revoked.
   */
  async verifyAccessToken(token: string): Promise<AccessTokenPayload> {
    let payload: AccessTokenPayload;
    try {
      payload = await this.jwt.verifyAsync<AccessTokenPayload>(token, {
        secret: accessSecret(),
      });
    } catch {
      throw new UnauthorizedException('Invalid or expired access token');
    }
    if (!payload.sub || !payload.sid || !payload.did) {
      throw new UnauthorizedException('Invalid access token');
    }
    const active = await this.isSessionActive(payload.sub, payload.sid);
    if (!active) {
      throw new UnauthorizedException('Session is no longer valid');
    }
    return payload;
  }
}
