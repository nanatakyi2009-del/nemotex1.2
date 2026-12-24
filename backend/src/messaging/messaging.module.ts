import { Module } from '@nestjs/common';
import { AuthModule } from '../auth/auth.module';
import { MediaModule } from '../media/media.module';
import { PushModule } from '../push/push.module';
import { ExpiryPurgeService } from './expiry-purge.service';
import { MessagingController } from './messaging.controller';
import { MessagingService } from './messaging.service';
import { RealtimeService } from './realtime.service';

@Module({
  imports: [AuthModule, MediaModule, PushModule],
  controllers: [MessagingController],
  providers: [MessagingService, RealtimeService, ExpiryPurgeService],
  exports: [RealtimeService],
})
export class MessagingModule {}
