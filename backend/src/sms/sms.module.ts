import { Module } from '@nestjs/common';
import {
  createSmsTransportFromEnv,
  SMS_TRANSPORT,
  SmsTransport,
  SmsService,
} from './sms.service';

@Module({
  providers: [
    {
      provide: SMS_TRANSPORT,
      useFactory: (): SmsTransport => createSmsTransportFromEnv(),
    },
    SmsService,
  ],
  exports: [SmsService, SMS_TRANSPORT],
})
export class SmsModule {}
