import { BadRequestException, ConflictException, Injectable, NotFoundException } from '@nestjs/common';
import { PrismaService } from '../prisma/prisma.service';
import { AddContactDto } from './dto';

export interface ContactView {
  userId: string;
  username: string;
  displayName: string;
  avatarUrl: string | null;
  addedAt: Date;
}

@Injectable()
export class ContactsService {
  constructor(private readonly prisma: PrismaService) {}

  /** Returns the caller's saved contacts with public profile fields only. */
  async list(userId: string): Promise<ContactView[]> {
    const rows = await this.prisma.contact.findMany({
      where: { ownerId: userId },
      orderBy: { createdAt: 'asc' },
      include: { contact: { include: { profile: true } } },
    });
    return rows.map((row) => ({
      userId: row.contact.id,
      username: row.contact.username,
      displayName: row.contact.profile?.displayName ?? row.contact.username,
      avatarUrl: row.contact.profile?.avatarUrl ?? null,
      addedAt: row.createdAt,
    }));
  }

  /** Saves a user as a contact of the caller. The contact is not notified. */
  async add(userId: string, dto: AddContactDto): Promise<ContactView> {
    const username = dto.username.trim().toLowerCase();
    const target = await this.prisma.user.findUnique({
      where: { username },
      include: { profile: true },
    });
    if (!target) throw new NotFoundException('User not found');
    if (target.id === userId) {
      throw new BadRequestException('Cannot add yourself as a contact');
    }
    const existing = await this.prisma.contact.findUnique({
      where: { ownerId_contactId: { ownerId: userId, contactId: target.id } },
      select: { ownerId: true },
    });
    if (existing) throw new ConflictException('User is already a contact');
    const row = await this.prisma.contact.create({
      data: { ownerId: userId, contactId: target.id },
    });
    return {
      userId: target.id,
      username: target.username,
      displayName: target.profile?.displayName ?? target.username,
      avatarUrl: target.profile?.avatarUrl ?? null,
      addedAt: row.createdAt,
    };
  }

  /** Removes a contact from the caller's own list. It never affects the other user. */
  async remove(userId: string, contactId: string): Promise<void> {
    const deleted = await this.prisma.contact.deleteMany({
      where: { ownerId: userId, contactId },
    });
    if (deleted.count === 0) throw new NotFoundException('Contact not found');
  }
}
