import {
  BadRequestException,
  ConflictException,
  Injectable,
  NotFoundException,
} from '@nestjs/common';
import { Prisma } from '@prisma/client';
import * as argon2 from 'argon2';
import { PrismaService } from '../prisma/prisma.service';
import { PublicUser } from '../auth/auth.service';
import { AvatarConfig, PetConfig, toProfileFields } from './customization';
import { UpdateMeDto, UpdateNotificationSettingsDto } from './dto';

export interface PublicProfileView {
  id: string;
  username: string;
  displayName: string;
  bio: string | null;
  avatarUrl: string | null;
  avatarConfig: AvatarConfig | null;
  pet: PetConfig | null;
  createdAt: Date;
}

export interface UserSearchView {
  id: string;
  username: string;
  displayName: string;
  avatarUrl: string | null;
}

export interface NotificationSettingsView {
  pushEnabled: boolean;
  previewEnabled: boolean;
  stealthEnabled: boolean;
}

export interface DeviceView {
  id: string;
  name: string;
  platform: string;
  lastSeenAt: Date;
  createdAt: Date;
  current: boolean;
}

const SEARCH_LIMIT = 20;

@Injectable()
export class UsersService {
  constructor(private readonly prisma: PrismaService) {}

  async getMe(userId: string): Promise<PublicUser> {
    const user = await this.prisma.user.findUnique({
      where: { id: userId },
      include: { profile: true },
    });
    if (!user || !user.profile) throw new NotFoundException('User not found');
    return {
      id: user.id,
      email: user.email,
      phone: user.phone,
      username: user.username,
      emailVerified: user.emailVerified,
      createdAt: user.createdAt,
      profile: toProfileFields(user.profile, user.username),
    };
  }

  async updateMe(userId: string, dto: UpdateMeDto): Promise<PublicUser> {
    const data: Prisma.ProfileUpdateInput = {};
    if (dto.displayName !== undefined) data.displayName = dto.displayName.trim();
    if (dto.bio !== undefined) data.bio = dto.bio;
    if (dto.avatarUrl !== undefined) data.avatarUrl = dto.avatarUrl;
    if (dto.avatarConfig !== undefined) {
      data.avatarConfig =
        dto.avatarConfig === null
          ? Prisma.DbNull
          : {
              background: dto.avatarConfig.background,
              body: dto.avatarConfig.body,
              eyes: dto.avatarConfig.eyes,
              accessory: dto.avatarConfig.accessory,
            };
    }
    if (dto.pet !== undefined) {
      data.pet =
        dto.pet === null
          ? Prisma.DbNull
          : {
              species: dto.pet.species,
              color: dto.pet.color,
              accessory: dto.pet.accessory,
              name: dto.pet.name.trim(),
            };
    }
    if (dto.phone !== undefined) {
      try {
        await this.prisma.user.update({
          where: { id: userId },
          data: { phone: dto.phone ?? null },
        });
      } catch (error) {
        if (
          error instanceof Prisma.PrismaClientKnownRequestError &&
          error.code === 'P2002'
        ) {
          throw new ConflictException('Phone number is already in use');
        }
        throw error;
      }
    }
    await this.prisma.profile.update({ where: { userId }, data });
    return this.getMe(userId);
  }

  async getPublicProfile(userId: string): Promise<PublicProfileView> {
    const user = await this.prisma.user.findUnique({
      where: { id: userId },
      include: { profile: true },
    });
    if (!user || !user.profile) throw new NotFoundException('User not found');
    const fields = toProfileFields(user.profile, user.username);
    return {
      id: user.id,
      username: user.username,
      ...fields,
      createdAt: user.createdAt,
    };
  }

  /** Finds users by a part of their username. Never returns email or private data. */
  async searchUsers(userId: string, query: string): Promise<UserSearchView[]> {
    const users = await this.prisma.user.findMany({
      where: {
        username: { contains: query.toLowerCase() },
        id: { not: userId },
      },
      orderBy: { username: 'asc' },
      take: SEARCH_LIMIT,
      include: { profile: true },
    });
    return users.map((user) => ({
      id: user.id,
      username: user.username,
      displayName: user.profile?.displayName ?? user.username,
      avatarUrl: user.profile?.avatarUrl ?? null,
    }));
  }

  /** Returns the caller's notification choices. Missing rows mean push and preview are on. */
  async getNotificationSettings(userId: string): Promise<NotificationSettingsView> {
    const row = await this.prisma.notificationSetting.findUnique({ where: { userId } });
    return {
      pushEnabled: row?.pushEnabled ?? true,
      previewEnabled: row?.previewEnabled ?? true,
      stealthEnabled: row?.stealthEnabled ?? false,
    };
  }

  /** Changes any notification choice and returns the stored result. */
  async updateNotificationSettings(
    userId: string,
    dto: UpdateNotificationSettingsDto,
  ): Promise<NotificationSettingsView> {
    if (
      dto.pushEnabled === undefined &&
      dto.previewEnabled === undefined &&
      dto.stealthEnabled === undefined
    ) {
      throw new BadRequestException('Nothing to update');
    }
    const row = await this.prisma.notificationSetting.upsert({
      where: { userId },
      create: {
        userId,
        pushEnabled: dto.pushEnabled ?? true,
        previewEnabled: dto.previewEnabled ?? true,
        stealthEnabled: dto.stealthEnabled ?? false,
      },
      update: {
        ...(dto.pushEnabled !== undefined ? { pushEnabled: dto.pushEnabled } : {}),
        ...(dto.previewEnabled !== undefined ? { previewEnabled: dto.previewEnabled } : {}),
        ...(dto.stealthEnabled !== undefined ? { stealthEnabled: dto.stealthEnabled } : {}),
      },
    });
    return {
      pushEnabled: row.pushEnabled,
      previewEnabled: row.previewEnabled,
      stealthEnabled: row.stealthEnabled,
    };
  }

  async deleteMe(userId: string, password: string): Promise<void> {
    const user = await this.prisma.user.findUnique({ where: { id: userId } });
    if (!user) throw new NotFoundException('User not found');
    const ok = await argon2.verify(user.passwordHash, password).catch(() => false);
    if (!ok) throw new NotFoundException('Account not found');
    await this.prisma.user.delete({ where: { id: userId } });
  }

  async listDevices(userId: string, currentDeviceId: string): Promise<DeviceView[]> {
    const devices = await this.prisma.device.findMany({
      where: { userId },
      orderBy: { createdAt: 'asc' },
    });
    return devices.map((d) => ({
      id: d.id,
      name: d.name,
      platform: d.platform,
      lastSeenAt: d.lastSeenAt,
      createdAt: d.createdAt,
      current: d.id === currentDeviceId,
    }));
  }

  async revokeDevice(userId: string, deviceId: string): Promise<void> {
    const device = await this.prisma.device.findFirst({
      where: { id: deviceId, userId },
      select: { id: true },
    });
    if (!device) throw new NotFoundException('Device not found');
    const now = new Date();
    await this.prisma.$transaction([
      this.prisma.session.updateMany({
        where: { userId, deviceId, revokedAt: null },
        data: { revokedAt: now },
      }),
      this.prisma.pushToken.deleteMany({ where: { userId, deviceId } }),
    ]);
  }
}
