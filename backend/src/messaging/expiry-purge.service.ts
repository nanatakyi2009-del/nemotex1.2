import { Injectable, Logger, OnModuleDestroy, OnModuleInit } from '@nestjs/common';
import { MessagingService } from './messaging.service';

const DEFAULT_INTERVAL_MS = 60_000;

/**
 * Periodic cleanup for disappearing messages. Messages are already purged
 * when a conversation is read; this job also removes them while nobody is
 * looking, so expired text and files do not stay on disk.
 *
 * The interval comes from `MESSAGE_PURGE_INTERVAL_MS` (default 60 seconds).
 */
@Injectable()
export class ExpiryPurgeService implements OnModuleInit, OnModuleDestroy {
  private readonly logger = new Logger(ExpiryPurgeService.name);
  private timer: NodeJS.Timeout | null = null;
  private running = false;

  constructor(private readonly messaging: MessagingService) {}

  onModuleInit(): void {
    const configured = Number(process.env.MESSAGE_PURGE_INTERVAL_MS ?? DEFAULT_INTERVAL_MS);
    const intervalMs =
      Number.isFinite(configured) && configured > 0 ? configured : DEFAULT_INTERVAL_MS;
    this.timer = setInterval(() => void this.runOnce(), intervalMs);
    this.timer.unref();
  }

  onModuleDestroy(): void {
    if (this.timer) clearInterval(this.timer);
    this.timer = null;
  }

  /** Runs one purge pass. Overlapping passes are skipped. */
  async runOnce(): Promise<number> {
    if (this.running) return 0;
    this.running = true;
    try {
      const removed = await this.messaging.purgeAllExpired();
      if (removed > 0) {
        this.logger.log(`Purged ${removed} expired message(s)`);
      }
      return removed;
    } catch (error) {
      this.logger.warn(`Expired message purge failed: ${(error as Error).message}`);
      return 0;
    } finally {
      this.running = false;
    }
  }
}
