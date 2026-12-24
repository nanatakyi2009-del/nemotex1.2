import {
  Body,
  Controller,
  Delete,
  Get,
  HttpCode,
  HttpStatus,
  Param,
  ParseUUIDPipe,
  Post,
  UseGuards,
} from '@nestjs/common';
import { CurrentUser, CurrentUser as CurrentUserType } from '../auth/current-user.decorator';
import { JwtAuthGuard } from '../auth/jwt-auth.guard';
import { AddContactDto } from './dto';
import { ContactsService, ContactView } from './contacts.service';

@Controller('contacts')
@UseGuards(JwtAuthGuard)
export class ContactsController {
  constructor(private readonly contacts: ContactsService) {}

  @Get()
  list(@CurrentUser() user: CurrentUserType): Promise<ContactView[]> {
    return this.contacts.list(user.userId);
  }

  @Post()
  add(@CurrentUser() user: CurrentUserType, @Body() dto: AddContactDto): Promise<ContactView> {
    return this.contacts.add(user.userId, dto);
  }

  @Delete(':userId')
  @HttpCode(HttpStatus.NO_CONTENT)
  remove(
    @CurrentUser() user: CurrentUserType,
    @Param('userId', ParseUUIDPipe) contactId: string,
  ): Promise<void> {
    return this.contacts.remove(user.userId, contactId);
  }
}
