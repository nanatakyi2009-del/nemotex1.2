import {
  Body,
  Controller,
  Delete,
  HttpCode,
  HttpStatus,
  Post,
  UseGuards,
} from '@nestjs/common';
import { CurrentUser, CurrentUser as CurrentUserType } from '../auth/current-user.decorator';
import { JwtAuthGuard } from '../auth/jwt-auth.guard';
import { RegisterPushTokenDto, UnregisterPushTokenDto } from './dto';
import { PushService } from './push.service';

@Controller('push/tokens')
@UseGuards(JwtAuthGuard)
export class PushController {
  constructor(private readonly push: PushService) {}

  /** Registers this device's push token for the signed-in user. */
  @Post()
  @HttpCode(HttpStatus.NO_CONTENT)
  register(@CurrentUser() user: CurrentUserType, @Body() dto: RegisterPushTokenDto): Promise<void> {
    return this.push.register(user.userId, user.deviceId, dto.token, dto.platform);
  }

  /** Removes a push token, for example on sign-out. */
  @Delete()
  @HttpCode(HttpStatus.NO_CONTENT)
  unregister(
    @CurrentUser() user: CurrentUserType,
    @Body() dto: UnregisterPushTokenDto,
  ): Promise<void> {
    return this.push.unregister(user.userId, user.deviceId, dto.token);
  }
}
