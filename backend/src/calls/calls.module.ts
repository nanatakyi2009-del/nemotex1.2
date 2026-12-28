import { Module } from '@nestjs/common';
import { AuthModule } from '../auth/auth.module';
import { MessagingModule } from '../messaging/messaging.module';
import { PushModule } from '../push/push.module';
import { createCallConfigFromEnv, CALL_CONFIG, CallConfig } from './calls.config';
import { CallsController } from './calls.controller';
import { CallsService } from './calls.service';

@Module({
  imports: [AuthModule, MessagingModule, PushModule],
  controllers: [CallsController],
  providers: [
    {
      provide: CALL_CONFIG,
      useFactory: (): CallConfig => createCallConfigFromEnv(),
    },
    CallsService,
  ],
  exports: [CallsService, CALL_CONFIG],
})
export class CallsModule {}
