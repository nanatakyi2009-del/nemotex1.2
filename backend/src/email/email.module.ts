import { Module } from '@nestjs/common';
import {
  EMAIL_TRANSPORT,
  EmailService,
  EmailTransport,
  LogEmailTransport,
  ResendEmailTransport,
} from './email.service';

@Module({
  providers: [
    {
      provide: EMAIL_TRANSPORT,
      useFactory: (): EmailTransport => {
        const apiKey = process.env.RESEND_API_KEY;
        const from = process.env.EMAIL_FROM;
        if (apiKey && from) {
          return new ResendEmailTransport(apiKey, from);
        }
        return new LogEmailTransport();
      },
    },
    EmailService,
  ],
  exports: [EmailService, EMAIL_TRANSPORT],
})
export class EmailModule {}
