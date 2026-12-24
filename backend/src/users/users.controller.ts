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
  Query,
  UseGuards,
} from '@nestjs/common';
import { CurrentUser, CurrentUser as CurrentUserType } from '../auth/current-user.decorator';
import { JwtAuthGuard } from '../auth/jwt-auth.guard';
import { DeleteAccountDto } from '../auth/dto';
import { PublicUser } from '../auth/auth.service';
import {
  SearchUsersQueryDto,
  UpdateMeDto,
  UpdateNotificationSettingsDto,
} from './dto';
import {
  DeviceView,
  NotificationSettingsView,
  PublicProfileView,
  UserSearchView,
  UsersService,
} from './users.service';

@Controller()
@UseGuards(JwtAuthGuard)
export class UsersController {
  constructor(private readonly users: UsersService) {}

  @Get('users/me')
  getMe(@CurrentUser() user: CurrentUserType): Promise<PublicUser> {
    return this.users.getMe(user.userId);
  }

  @Patch('users/me')
  updateMe(
    @CurrentUser() user: CurrentUserType,
    @Body() dto: UpdateMeDto,
  ): Promise<PublicUser> {
    return this.users.updateMe(user.userId, dto);
  }

  @Delete('users/me')
  @HttpCode(HttpStatus.NO_CONTENT)
  deleteMe(
    @CurrentUser() user: CurrentUserType,
    @Body() dto: DeleteAccountDto,
  ): Promise<void> {
    return this.users.deleteMe(user.userId, dto.password);
  }

  @Get('users/me/notifications')
  getNotificationSettings(
    @CurrentUser() user: CurrentUserType,
  ): Promise<NotificationSettingsView> {
    return this.users.getNotificationSettings(user.userId);
  }

  @Patch('users/me/notifications')
  updateNotificationSettings(
    @CurrentUser() user: CurrentUserType,
    @Body() dto: UpdateNotificationSettingsDto,
  ): Promise<NotificationSettingsView> {
    return this.users.updateNotificationSettings(user.userId, dto);
  }

  /** Search by username. Declared before `users/:id` so "search" is not read as an ID. */
  @Get('users/search')
  searchUsers(
    @CurrentUser() user: CurrentUserType,
    @Query() query: SearchUsersQueryDto,
  ): Promise<UserSearchView[]> {
    return this.users.searchUsers(user.userId, query.q);
  }

  @Get('users/:id')
  getProfile(@Param('id', ParseUUIDPipe) id: string): Promise<PublicProfileView> {
    return this.users.getPublicProfile(id);
  }

  @Get('devices')
  listDevices(@CurrentUser() user: CurrentUserType): Promise<DeviceView[]> {
    return this.users.listDevices(user.userId, user.deviceId);
  }

  @Delete('devices/:id')
  @HttpCode(HttpStatus.NO_CONTENT)
  revokeDevice(
    @CurrentUser() user: CurrentUserType,
    @Param('id', ParseUUIDPipe) id: string,
  ): Promise<void> {
    return this.users.revokeDevice(user.userId, id);
  }
}
