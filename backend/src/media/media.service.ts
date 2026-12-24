import {
  BadRequestException,
  Injectable,
  NotFoundException,
  PayloadTooLargeException,
} from '@nestjs/common';
import { MediaAttachment, MessageKind, Prisma } from '@prisma/client';
import { randomUUID } from 'node:crypto';
import { PrismaService } from '../prisma/prisma.service';
import { MAX_MEDIA_BYTES, sanitizeFileName, sniffContent } from './content-sniffer';
import { MediaStorageService } from './media-storage.service';

export interface AttachmentView {
  id: string;
  kind: MessageKind;
  contentType: string;
  fileName: string;
  sizeBytes: number;
  durationMs: number | null;
  createdAt: Date;
}

export type AttachmentRow = Prisma.MediaAttachmentGetPayload<object>;

export function toAttachmentView(attachment: AttachmentRow): AttachmentView {
  return {
    id: attachment.id,
    kind: attachment.kind,
    contentType: attachment.contentType,
    fileName: attachment.fileName,
    sizeBytes: attachment.sizeBytes,
    durationMs: attachment.durationMs,
    createdAt: attachment.createdAt,
  };
}

@Injectable()
export class MediaService {
  constructor(
    private readonly prisma: PrismaService,
    private readonly storage: MediaStorageService,
  ) {}

  async upload(
    userId: string,
    data: Buffer,
    options: { fileName?: string; durationMs?: number },
  ): Promise<AttachmentView> {
    if (data.length === 0) throw new BadRequestException('File is empty');
    if (data.length > MAX_MEDIA_BYTES) {
      throw new PayloadTooLargeException('File is too large');
    }
    const sniffed = sniffContent(data);
    if (!sniffed) throw new BadRequestException('Unsupported file type');

    const fileName = sanitizeFileName(
      options.fileName,
      `${sniffed.kind.toLowerCase()}.${sniffed.extension}`,
    );
    const storageKey = randomUUID();
    await this.storage.save(storageKey, data);
    try {
      const row = await this.prisma.mediaAttachment.create({
        data: {
          uploaderId: userId,
          kind: sniffed.kind,
          contentType: sniffed.contentType,
          fileName,
          sizeBytes: data.length,
          durationMs: sniffed.kind === 'AUDIO' ? (options.durationMs ?? null) : null,
          storageKey,
        },
      });
      return toAttachmentView(row);
    } catch (error) {
      await this.storage.remove(storageKey).catch(() => undefined);
      throw error;
    }
  }

  /**
   * Returns the file when the caller may read it. Attached files require the
   * caller to be a participant of the conversation and the message must not
   * have expired. An unattached upload is visible only to its uploader.
   */
  async download(
    userId: string,
    attachmentId: string,
  ): Promise<{ attachment: AttachmentRow; data: Buffer }> {
    const attachment = await this.prisma.mediaAttachment.findUnique({
      where: { id: attachmentId },
      include: { message: true },
    });
    if (!attachment) throw new NotFoundException('Media not found');

    if (attachment.message) {
      const message = attachment.message;
      if (message.expiresAt && message.expiresAt.getTime() <= Date.now()) {
        await this.purgeExpiredMessage(message.id, attachment.storageKey);
        throw new NotFoundException('Media not found');
      }
      const participant = await this.prisma.conversationParticipant.findUnique({
        where: {
          conversationId_userId: {
            conversationId: message.conversationId,
            userId,
          },
        },
        select: { userId: true },
      });
      if (!participant) throw new NotFoundException('Media not found');
    } else if (attachment.uploaderId !== userId) {
      throw new NotFoundException('Media not found');
    }

    const data = await this.storage.read(attachment.storageKey);
    if (!data) throw new NotFoundException('Media not found');
    return { attachment, data };
  }

  /** Cancels an upload that has not been sent in a message yet. */
  async removeUnattached(userId: string, attachmentId: string): Promise<void> {
    const attachment = await this.prisma.mediaAttachment.findFirst({
      where: { id: attachmentId, uploaderId: userId, messageId: null },
      select: { id: true, storageKey: true },
    });
    if (!attachment) throw new NotFoundException('Media not found');
    await this.prisma.mediaAttachment.delete({ where: { id: attachment.id } });
    await this.storage.remove(attachment.storageKey).catch(() => undefined);
  }

  async removeFile(storageKey: string): Promise<void> {
    await this.storage.remove(storageKey);
  }

  private async purgeExpiredMessage(messageId: string, storageKey: string): Promise<void> {
    await this.prisma.message.deleteMany({ where: { id: messageId } }).catch(() => undefined);
    await this.storage.remove(storageKey).catch(() => undefined);
  }
}
