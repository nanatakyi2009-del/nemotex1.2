import {
  BadRequestException,
  ConflictException,
  Injectable,
  NotFoundException,
} from '@nestjs/common';
import { AppealStatus, ModerationStatus, Prisma } from '@prisma/client';
import { PrismaService } from '../prisma/prisma.service';
import { SmsService } from '../sms/sms.service';
import {
  CreateAppealDto,
  CreateReportDto,
  EmergencyContactDto,
  ResolveAppealDto,
  ResolveReportDto,
  TriggerSosDto,
} from './safety.dto';

export interface ReportView {
  id: string;
  reporterId: string;
  reportedUserId: string;
  reportedUsername: string;
  reportedDisplayName: string;
  messageId: string | null;
  conversationId: string | null;
  reason: string;
  details: string | null;
  status: ModerationStatus;
  resolutionNote: string | null;
  /** The caller's part in this report: REPORTER or REPORTED. */
  role: 'REPORTER' | 'REPORTED';
  createdAt: Date;
  resolvedAt: Date | null;
}

export interface AppealView {
  id: string;
  userId: string;
  reportId: string;
  text: string;
  status: AppealStatus;
  resolutionNote: string | null;
  createdAt: Date;
  resolvedAt: Date | null;
}

export interface EmergencyContactView {
  id: string;
  name: string;
  phone: string;
  createdAt: Date;
}

export interface SosResultView {
  id: string;
  contactsNotified: number;
  totalContacts: number;
  createdAt: Date;
}

const MAX_EMERGENCY_CONTACTS = 5;

const reportInclude = {
  reporter: { select: { username: true } },
  reportedUser: {
    select: { username: true, profile: { select: { displayName: true } } },
  },
} satisfies Prisma.ReportInclude;

type ReportWithUsers = Prisma.ReportGetPayload<{ include: typeof reportInclude }>;

function toReportView(report: ReportWithUsers, callerId: string): ReportView {
  return {
    id: report.id,
    reporterId: report.reporterId,
    reportedUserId: report.reportedUserId,
    reportedUsername: report.reportedUser.username,
    reportedDisplayName: report.reportedUser.profile?.displayName ?? report.reportedUser.username,
    messageId: report.messageId,
    conversationId: report.conversationId,
    reason: report.reason,
    details: report.details,
    status: report.status,
    resolutionNote: report.resolutionNote,
    role: report.reporterId === callerId ? 'REPORTER' : 'REPORTED',
    createdAt: report.createdAt,
    resolvedAt: report.resolvedAt,
  };
}

function toAppealView(appeal: {
  id: string;
  userId: string;
  reportId: string;
  text: string;
  status: AppealStatus;
  resolutionNote: string | null;
  createdAt: Date;
  resolvedAt: Date | null;
}): AppealView {
  return {
    id: appeal.id,
    userId: appeal.userId,
    reportId: appeal.reportId,
    text: appeal.text,
    status: appeal.status,
    resolutionNote: appeal.resolutionNote,
    createdAt: appeal.createdAt,
    resolvedAt: appeal.resolvedAt,
  };
}

function optionalText(value: string | undefined): string | null {
  if (value === undefined) return null;
  const trimmed = value.trim();
  return trimmed.length > 0 ? trimmed : null;
}

@Injectable()
export class SafetyService {
  constructor(
    private readonly prisma: PrismaService,
    private readonly sms: SmsService,
  ) {}

  /** Files a report about a message or a user. */
  async createReport(userId: string, dto: CreateReportDto): Promise<ReportView> {
    let reportedUserId: string;
    let messageId: string | null = null;
    let conversationId: string | null = null;

    if (dto.messageId) {
      const message = await this.prisma.message.findUnique({
        where: { id: dto.messageId },
        select: { id: true, conversationId: true, senderId: true },
      });
      if (!message) throw new NotFoundException('Message not found');
      if (dto.conversationId && dto.conversationId !== message.conversationId) {
        throw new BadRequestException('That message is not in the named chat');
      }
      const participant = await this.prisma.conversationParticipant.findUnique({
        where: {
          conversationId_userId: { conversationId: message.conversationId, userId },
        },
        select: { userId: true },
      });
      // People outside the chat may not learn that a message exists.
      if (!participant) throw new NotFoundException('Message not found');
      if (message.senderId === userId) {
        throw new BadRequestException('You cannot report your own message');
      }
      reportedUserId = message.senderId;
      messageId = message.id;
      conversationId = message.conversationId;
    } else if (dto.reportedUserId) {
      if (dto.reportedUserId === userId) {
        throw new BadRequestException('You cannot report yourself');
      }
      const target = await this.prisma.user.findUnique({
        where: { id: dto.reportedUserId },
        select: { id: true },
      });
      if (!target) throw new NotFoundException('User not found');
      reportedUserId = target.id;
    } else {
      throw new BadRequestException('Name a reported message or user');
    }

    const created = await this.prisma.report.create({
      data: {
        reporterId: userId,
        reportedUserId,
        messageId,
        conversationId,
        reason: dto.reason,
        details: optionalText(dto.details),
      },
      include: reportInclude,
    });
    return toReportView(created, userId);
  }

  /** Reports filed by the caller and reports about the caller. */
  async myReports(userId: string): Promise<ReportView[]> {
    const rows = await this.prisma.report.findMany({
      where: { OR: [{ reporterId: userId }, { reportedUserId: userId }] },
      orderBy: { createdAt: 'desc' },
      include: reportInclude,
    });
    return rows.map((row) => toReportView(row, userId));
  }

  /** Files one appeal about a resolved report the caller is part of. */
  async createAppeal(userId: string, dto: CreateAppealDto): Promise<AppealView> {
    const report = await this.prisma.report.findUnique({
      where: { id: dto.reportId },
      select: { id: true, reporterId: true, reportedUserId: true, status: true },
    });
    if (!report || (report.reporterId !== userId && report.reportedUserId !== userId)) {
      throw new NotFoundException('Report not found');
    }
    if (report.status === 'OPEN') {
      throw new BadRequestException('Reports can be appealed after moderation decides');
    }
    const open = await this.prisma.appeal.findFirst({
      where: { reportId: report.id, userId, status: 'OPEN' },
      select: { id: true },
    });
    if (open) throw new ConflictException('An open appeal already exists for this report');
    const created = await this.prisma.appeal.create({
      data: { userId, reportId: report.id, text: dto.text.trim() },
    });
    return toAppealView(created);
  }

  async myAppeals(userId: string): Promise<AppealView[]> {
    const rows = await this.prisma.appeal.findMany({
      where: { userId },
      orderBy: { createdAt: 'desc' },
    });
    return rows.map(toAppealView);
  }

  // Moderation routes (guarded by the moderation email list in the controller).

  async listReportsForModeration(status?: ModerationStatus): Promise<ReportView[]> {
    const rows = await this.prisma.report.findMany({
      where: status ? { status } : {},
      orderBy: { createdAt: 'asc' },
      include: reportInclude,
    });
    return rows.map((row) => toReportView(row, ''));
  }

  async resolveReport(
    reportId: string,
    dto: ResolveReportDto,
  ): Promise<ReportView> {
    const report = await this.prisma.report.findUnique({
      where: { id: reportId },
      select: { id: true },
    });
    if (!report) throw new NotFoundException('Report not found');
    const updated = await this.prisma.report.update({
      where: { id: reportId },
      data: {
        status: dto.status,
        resolutionNote: optionalText(dto.note),
        resolvedAt: new Date(),
      },
      include: reportInclude,
    });
    return toReportView(updated, '');
  }

  async listAppealsForModeration(status?: AppealStatus): Promise<AppealView[]> {
    const rows = await this.prisma.appeal.findMany({
      where: status ? { status } : {},
      orderBy: { createdAt: 'asc' },
    });
    return rows.map(toAppealView);
  }

  async resolveAppeal(appealId: string, dto: ResolveAppealDto): Promise<AppealView> {
    const appeal = await this.prisma.appeal.findUnique({
      where: { id: appealId },
      select: { id: true },
    });
    if (!appeal) throw new NotFoundException('Appeal not found');
    const updated = await this.prisma.appeal.update({
      where: { id: appealId },
      data: {
        status: dto.status,
        resolutionNote: optionalText(dto.note),
        resolvedAt: new Date(),
      },
    });
    return toAppealView(updated);
  }

  // Emergency SOS.

  async listEmergencyContacts(userId: string): Promise<EmergencyContactView[]> {
    const rows = await this.prisma.emergencyContact.findMany({
      where: { userId },
      orderBy: { createdAt: 'asc' },
    });
    return rows.map((row) => ({
      id: row.id,
      name: row.name,
      phone: row.phone,
      createdAt: row.createdAt,
    }));
  }

  async addEmergencyContact(
    userId: string,
    dto: EmergencyContactDto,
  ): Promise<EmergencyContactView> {
    const count = await this.prisma.emergencyContact.count({ where: { userId } });
    if (count >= MAX_EMERGENCY_CONTACTS) {
      throw new BadRequestException(
        `You can save up to ${MAX_EMERGENCY_CONTACTS} emergency contacts`,
      );
    }
    try {
      const created = await this.prisma.emergencyContact.create({
        data: { userId, name: dto.name.trim(), phone: dto.phone.trim() },
      });
      return {
        id: created.id,
        name: created.name,
        phone: created.phone,
        createdAt: created.createdAt,
      };
    } catch (error) {
      if (
        error instanceof Prisma.PrismaClientKnownRequestError &&
        error.code === 'P2002'
      ) {
        throw new ConflictException('That number is already an emergency contact');
      }
      throw error;
    }
  }

  async removeEmergencyContact(userId: string, contactId: string): Promise<void> {
    const deleted = await this.prisma.emergencyContact.deleteMany({
      where: { id: contactId, userId },
    });
    if (deleted.count === 0) throw new NotFoundException('Emergency contact not found');
  }

  /**
   * Sends the SOS alert SMS to every saved emergency contact and records the
   * event. It answers even when some SMS fail; the count says how many went.
   */
  async triggerSos(userId: string, dto: TriggerSosDto): Promise<SosResultView> {
    const hasLat = dto.latitude !== undefined;
    const hasLng = dto.longitude !== undefined;
    if (hasLat !== hasLng) {
      throw new BadRequestException('Give both latitude and longitude, or neither');
    }
    const contacts = await this.prisma.emergencyContact.findMany({
      where: { userId },
      orderBy: { createdAt: 'asc' },
    });
    if (contacts.length === 0) {
      throw new BadRequestException('Add an emergency contact first');
    }
    const user = await this.prisma.user.findUnique({
      where: { id: userId },
      include: { profile: true },
    });
    if (!user) throw new NotFoundException('User not found');
    const senderName = user.profile?.displayName ?? user.username;
    const message = optionalText(dto.message);
    let notified = 0;
    for (const contact of contacts) {
      const ok = await this.sms.trySendEmergencyAlert(
        contact.phone,
        senderName,
        message,
        dto.latitude ?? null,
        dto.longitude ?? null,
      );
      if (ok) notified += 1;
    }
    const event = await this.prisma.sosEvent.create({
      data: {
        userId,
        message,
        latitude: dto.latitude ?? null,
        longitude: dto.longitude ?? null,
        contactsNotified: notified,
      },
    });
    return {
      id: event.id,
      contactsNotified: notified,
      totalContacts: contacts.length,
      createdAt: event.createdAt,
    };
  }
}
