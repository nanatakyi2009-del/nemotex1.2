import {
  Body,
  Controller,
  Get,
  HttpCode,
  HttpStatus,
  Post,
  UseGuards,
} from '@nestjs/common';
import { Throttle } from '@nestjs/throttler';
import { CurrentUser } from '../auth/current-user.decorator';
import { JwtAuthGuard } from '../auth/jwt-auth.guard';
import { AssistantChatDto, SmartRepliesDto, TranslateDto } from './assistant.dto';
import {
  AssistantConfigView,
  AssistantReplyView,
  AssistantService,
  SmartRepliesView,
  TranslationView,
} from './assistant.service';

@Controller('assistant')
@UseGuards(JwtAuthGuard)
@Throttle({ default: { limit: 30, ttl: 60_000 } })
export class AssistantController {
  constructor(private readonly assistant: AssistantService) {}

  /** Tells the client whether the AI assistant is on for this server. */
  @Get('config')
  config(): AssistantConfigView {
    return this.assistant.getConfig();
  }

  @Post('chat')
  @HttpCode(HttpStatus.OK)
  chat(
    @CurrentUser() user: { userId: string },
    @Body() dto: AssistantChatDto,
  ): Promise<AssistantReplyView> {
    return this.assistant.chat(user.userId, dto);
  }

  @Post('smart-replies')
  @HttpCode(HttpStatus.OK)
  smartReplies(
    @CurrentUser() user: { userId: string },
    @Body() dto: SmartRepliesDto,
  ): Promise<SmartRepliesView> {
    return this.assistant.smartReplies(user.userId, dto);
  }

  @Post('translate')
  @HttpCode(HttpStatus.OK)
  translate(@Body() dto: TranslateDto): Promise<TranslationView> {
    return this.assistant.translate(dto);
  }
}
