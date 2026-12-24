import {
  Body,
  Controller,
  Delete,
  Get,
  HttpCode,
  HttpStatus,
  Param,
  ParseUUIDPipe,
  Patch,
  Post,
  Query,
  UseGuards,
} from '@nestjs/common';
import { CurrentUser } from '../auth/current-user.decorator';
import { JwtAuthGuard } from '../auth/jwt-auth.guard';
import {
  AddMemberDto,
  CreateConversationDto,
  CreateGroupDto,
  EditMessageDto,
  ListMessagesQueryDto,
  MarkReadDto,
  SendMessageDto,
  UpdateConversationDto,
  UpdateMemberRoleDto,
} from './dto';
import {
  ConversationView,
  MemberView,
  MessagePage,
  MessageView,
  MessagingService,
  ReadResult,
} from './messaging.service';

@Controller('conversations')
@UseGuards(JwtAuthGuard)
export class MessagingController {
  constructor(private readonly messaging: MessagingService) {}

  @Get()
  list(@CurrentUser() user: { userId: string }): Promise<ConversationView[]> {
    return this.messaging.listConversations(user.userId);
  }

  @Post()
  create(
    @CurrentUser() user: { userId: string },
    @Body() dto: CreateConversationDto,
  ): Promise<ConversationView> {
    return this.messaging.createDirect(user.userId, dto);
  }

  @Post('groups')
  createGroup(
    @CurrentUser() user: { userId: string },
    @Body() dto: CreateGroupDto,
  ): Promise<ConversationView> {
    return this.messaging.createGroup(user.userId, dto);
  }

  @Get(':id/members')
  listMembers(
    @CurrentUser() user: { userId: string },
    @Param('id', ParseUUIDPipe) id: string,
  ): Promise<MemberView[]> {
    return this.messaging.listMembers(user.userId, id);
  }

  @Post(':id/members')
  addMember(
    @CurrentUser() user: { userId: string },
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: AddMemberDto,
  ): Promise<MemberView> {
    return this.messaging.addMember(user.userId, id, dto);
  }

  @Patch(':id/members/:userId')
  setMemberRole(
    @CurrentUser() user: { userId: string },
    @Param('id', ParseUUIDPipe) id: string,
    @Param('userId', ParseUUIDPipe) targetUserId: string,
    @Body() dto: UpdateMemberRoleDto,
  ): Promise<MemberView> {
    return this.messaging.setMemberRole(user.userId, id, targetUserId, dto);
  }

  @Delete(':id/members/:userId')
  @HttpCode(HttpStatus.NO_CONTENT)
  removeMember(
    @CurrentUser() user: { userId: string },
    @Param('id', ParseUUIDPipe) id: string,
    @Param('userId', ParseUUIDPipe) targetUserId: string,
  ): Promise<void> {
    return this.messaging.removeMember(user.userId, id, targetUserId);
  }

  @Get(':id')
  getOne(
    @CurrentUser() user: { userId: string },
    @Param('id', ParseUUIDPipe) id: string,
  ): Promise<ConversationView> {
    return this.messaging.getConversation(user.userId, id);
  }

  @Patch(':id')
  update(
    @CurrentUser() user: { userId: string },
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: UpdateConversationDto,
  ): Promise<ConversationView> {
    return this.messaging.updateConversation(user.userId, id, dto);
  }

  @Get(':id/messages')
  listMessages(
    @CurrentUser() user: { userId: string },
    @Param('id', ParseUUIDPipe) id: string,
    @Query() query: ListMessagesQueryDto,
  ): Promise<MessagePage> {
    return this.messaging.listMessages(user.userId, id, query);
  }

  @Post(':id/messages')
  sendMessage(
    @CurrentUser() user: { userId: string },
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: SendMessageDto,
  ): Promise<MessageView> {
    return this.messaging.sendMessage(user.userId, id, dto);
  }

  @Patch(':id/messages/:messageId')
  editMessage(
    @CurrentUser() user: { userId: string },
    @Param('id', ParseUUIDPipe) id: string,
    @Param('messageId', ParseUUIDPipe) messageId: string,
    @Body() dto: EditMessageDto,
  ): Promise<MessageView> {
    return this.messaging.editMessage(user.userId, id, messageId, dto);
  }

  @Delete(':id/messages/:messageId')
  @HttpCode(HttpStatus.NO_CONTENT)
  deleteMessage(
    @CurrentUser() user: { userId: string },
    @Param('id', ParseUUIDPipe) id: string,
    @Param('messageId', ParseUUIDPipe) messageId: string,
  ): Promise<void> {
    return this.messaging.deleteMessage(user.userId, id, messageId);
  }

  @Post(':id/read')
  @HttpCode(HttpStatus.OK)
  markRead(
    @CurrentUser() user: { userId: string },
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: MarkReadDto,
  ): Promise<ReadResult> {
    return this.messaging.markRead(user.userId, id, dto.upToSeq);
  }
}
