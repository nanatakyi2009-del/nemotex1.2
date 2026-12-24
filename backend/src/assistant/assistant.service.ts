import {
  BadGatewayException,
  Inject,
  Injectable,
  Logger,
  NotFoundException,
} from '@nestjs/common';
import { PrismaService } from '../prisma/prisma.service';
import {
  assertAssistantEnabled,
  ASSISTANT_CONFIG,
  AssistantConfig,
} from './assistant.config';
import {
  AssistantChatDto,
  SmartRepliesDto,
  TranslateDto,
} from './assistant.dto';
import { AI_PROVIDER, AiProvider, ProviderMessage } from './assistant.provider';

export interface AssistantConfigView {
  enabled: boolean;
}

export interface AssistantReplyView {
  reply: string;
}

export interface SmartRepliesView {
  suggestions: string[];
}

export interface TranslationView {
  translatedText: string;
}

const BASE_PROMPT =
  'You are the NEMOTEX assistant inside a private messaging app. ' +
  'Be clear, friendly and brief. Do not claim to read chats unless their messages are given to you.';

const MAX_CHAT_CONTEXT = 20;
const MAX_REPLY_CONTEXT = 10;
const MAX_SUGGESTIONS = 3;

/**
 * Pulls up to three short reply strings out of a model answer. Accepts a JSON
 * array (also inside code fences) and falls back to one item per line.
 */
export function parseSuggestions(raw: string): string[] {
  const cleaned = raw.replace(/```(?:json)?/gi, '').trim();
  let items: unknown = null;
  try {
    items = JSON.parse(cleaned);
  } catch {
    const start = cleaned.indexOf('[');
    const end = cleaned.lastIndexOf(']');
    if (start >= 0 && end > start) {
      try {
        items = JSON.parse(cleaned.slice(start, end + 1));
      } catch {
        items = null;
      }
    }
  }
  const list: unknown[] = Array.isArray(items) ? items : cleaned.split('\n');
  return list
    .filter((item): item is string => typeof item === 'string')
    .map((item) =>
      item
        .replace(/^\s*(?:[-*]|\d+[.)])\s*/, '')
        .replace(/^["'`]+|["'`]+$/g, '')
        .trim(),
    )
    .filter((item) => item.length > 0)
    .slice(0, MAX_SUGGESTIONS);
}

@Injectable()
export class AssistantService {
  private readonly logger = new Logger(AssistantService.name);

  constructor(
    private readonly prisma: PrismaService,
    @Inject(ASSISTANT_CONFIG) private readonly config: AssistantConfig,
    @Inject(AI_PROVIDER) private readonly provider: AiProvider,
  ) {}

  getConfig(): AssistantConfigView {
    return { enabled: this.config.enabled };
  }

  /**
   * Answers a question or continues a conversation with the assistant. When
   * the user attaches a chat, the assistant sees its recent messages only if
   * the user is a participant of that chat.
   */
  async chat(userId: string, dto: AssistantChatDto): Promise<AssistantReplyView> {
    assertAssistantEnabled(this.config);
    const messages: ProviderMessage[] = [{ role: 'system', content: BASE_PROMPT }];
    if (dto.conversationId) {
      const context = await this.chatContext(userId, dto.conversationId);
      if (context.length > 0) {
        messages.push({
          role: 'system',
          content:
            'The user chose to share recent messages from one of their chats. ' +
            'Use them only to help this user:\n' +
            context.join('\n'),
        });
      }
    }
    for (const message of dto.messages) {
      messages.push({ role: message.role, content: message.content });
    }
    const reply = await this.complete(messages);
    return { reply };
  }

  /**
   * Suggests short replies for the user in a chat. The user must be a
   * participant of the conversation.
   */
  async smartReplies(userId: string, dto: SmartRepliesDto): Promise<SmartRepliesView> {
    assertAssistantEnabled(this.config);
    const messages = await this.recentMessages(userId, dto.conversationId, MAX_REPLY_CONTEXT);
    if (messages.length === 0) return { suggestions: [] };
    const transcript = messages
      .map((m) => `${m.senderId === userId ? 'You' : 'Them'}: ${m.body}`)
      .join('\n');
    const reply = await this.complete([
      {
        role: 'system',
        content:
          'You suggest short replies for the user in a chat. Answer with a JSON array ' +
          `of exactly ${MAX_SUGGESTIONS} short reply suggestions as text, in the language ` +
          'of the chat. Write each suggestion from the user\'s point of view. No other text.',
      },
      { role: 'user', content: `Recent chat messages:\n${transcript}` },
    ]);
    return { suggestions: parseSuggestions(reply) };
  }

  /** Translates one message. The text is not stored on the server. */
  async translate(dto: TranslateDto): Promise<TranslationView> {
    assertAssistantEnabled(this.config);
    const reply = await this.complete([
      {
        role: 'system',
        content:
          `Translate the user's message to the language "${dto.targetLanguage}". ` +
          'Return only the translation, with no notes, quotes or extra text.',
      },
      { role: 'user', content: dto.text },
    ]);
    if (reply.length === 0) {
      throw new BadGatewayException('The AI assistant could not translate. Try again.');
    }
    return { translatedText: reply };
  }

  /** Checks membership and returns recent readable messages, oldest first. */
  private async recentMessages(
    userId: string,
    conversationId: string,
    limit: number,
  ): Promise<{ senderId: string; body: string }[]> {
    const participant = await this.prisma.conversationParticipant.findUnique({
      where: { conversationId_userId: { conversationId, userId } },
      select: { userId: true },
    });
    if (!participant) throw new NotFoundException('Conversation not found');
    const rows = await this.prisma.message.findMany({
      where: {
        conversationId,
        deletedAt: null,
        OR: [{ expiresAt: null }, { expiresAt: { gt: new Date() } }],
      },
      orderBy: { seq: 'desc' },
      take: limit,
      select: { senderId: true, body: true },
    });
    return rows
      .reverse()
      .map((row) => ({ senderId: row.senderId, body: row.body.trim() }))
      .filter((row) => row.body.length > 0);
  }

  private async chatContext(userId: string, conversationId: string): Promise<string[]> {
    const rows = await this.recentMessages(userId, conversationId, MAX_CHAT_CONTEXT);
    return rows.map((m) => `${m.senderId === userId ? 'You' : 'Them'}: ${m.body}`);
  }

  private async complete(messages: ProviderMessage[]): Promise<string> {
    try {
      return await this.provider.complete(messages);
    } catch (error) {
      this.logger.warn(
        `AI provider error: ${error instanceof Error ? error.message : String(error)}`,
      );
      throw new BadGatewayException('The AI assistant could not answer. Try again.');
    }
  }
}
