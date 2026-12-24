import { Module } from '@nestjs/common';
import { AuthModule } from '../auth/auth.module';
import { PrismaModule } from '../prisma/prisma.module';
import { PushController } from './push.controller';
import { FcmPushTransport, PUSH_TRANSPORT, PushService, PushTransport } from './push.service';

@Module({
  imports: [PrismaModule, AuthModule],
  controllers: [PushController],
  providers: [
    {
      provide: PUSH_TRANSPORT,
      useFactory: (): PushTransport | null => {
        const json = process.env.FCM_SERVICE_ACCOUNT_JSON;
        if (!json) return null;
        return new FcmPushTransport(json);
      },
    },
    PushService,
  ],
  exports: [PushService, PUSH_TRANSPORT],
})
export class PushModule {}
