import { Module } from '@nestjs/common';
import { AuthModule } from '../auth/auth.module';
import { PrismaModule } from '../prisma/prisma.module';
import { SmsModule } from '../sms/sms.module';
import { ModerationController } from './moderation.controller';
import { SafetyController } from './safety.controller';
import { SafetyService } from './safety.service';

@Module({
  imports: [AuthModule, PrismaModule, SmsModule],
  controllers: [SafetyController, ModerationController],
  providers: [SafetyService],
})
export class SafetyModule {}
