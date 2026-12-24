import { Module } from '@nestjs/common';
import { AuthModule } from '../auth/auth.module';
import {
  ASSISTANT_CONFIG,
  AssistantConfig,
  createAssistantConfigFromEnv,
} from './assistant.config';
import { AssistantController } from './assistant.controller';
import { AI_PROVIDER, AiProvider, BytePlusProvider } from './assistant.provider';
import { AssistantService } from './assistant.service';

@Module({
  imports: [AuthModule],
  controllers: [AssistantController],
  providers: [
    {
      provide: ASSISTANT_CONFIG,
      useFactory: (): AssistantConfig => createAssistantConfigFromEnv(),
    },
    {
      provide: AI_PROVIDER,
      inject: [ASSISTANT_CONFIG],
      useFactory: (config: AssistantConfig): AiProvider => new BytePlusProvider(config),
    },
    AssistantService,
  ],
  exports: [AssistantService, ASSISTANT_CONFIG],
})
export class AssistantModule {}
