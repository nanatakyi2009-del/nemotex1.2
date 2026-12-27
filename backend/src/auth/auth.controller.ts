import {
  Body,
  Controller,
  HttpCode,
  HttpStatus,
  Post,
  UseGuards,
} from '@nestjs/common';
import { Throttle } from '@nestjs/throttler';
import { AuthService, AuthResult, PublicUser, TokenPair } from './auth.service';
import { CurrentUser, CurrentUser as CurrentUserType } from './current-user.decorator';
import {
  ForgotPasswordDto,
  LoginDto,
  RefreshDto,
  RegisterDto,
  RequestEmailVerificationDto,
  ResetPasswordDto,
  VerifyEmailDto,
} from './dto';
import { JwtAuthGuard } from './jwt-auth.guard';

// Limits are read at module load. Tests raise them; production uses the defaults.
const AUTH_THROTTLE_LIMIT = Number(process.env.AUTH_THROTTLE_LIMIT ?? 10);
const REFRESH_THROTTLE_LIMIT = Number(process.env.REFRESH_THROTTLE_LIMIT ?? 30);
const EMAIL_THROTTLE_LIMIT = Number(process.env.EMAIL_THROTTLE_LIMIT ?? 5);
const PASSWORD_RESET_THROTTLE_LIMIT = Number(process.env.PASSWORD_RESET_THROTTLE_LIMIT ?? 10);

@Controller('auth')
export class AuthController {
  constructor(private readonly auth: AuthService) {}

  @Post('register')
  @Throttle({ default: { limit: AUTH_THROTTLE_LIMIT, ttl: 60_000 } })
  register(@Body() dto: RegisterDto): Promise<AuthResult> {
    return this.auth.register(dto);
  }

  @Post('login')
  @HttpCode(HttpStatus.OK)
  @Throttle({ default: { limit: 10, ttl: 60_000 } })
  login(@Body() dto: LoginDto): Promise<AuthResult> {
    return this.auth.login(dto);
  }

  @Post('refresh')
  @HttpCode(HttpStatus.OK)
  @Throttle({ default: { limit: REFRESH_THROTTLE_LIMIT, ttl: 60_000 } })
  refresh(@Body() dto: RefreshDto): Promise<TokenPair> {
    return this.auth.refresh(dto.refreshToken);
  }

  @Post('logout')
  @HttpCode(HttpStatus.NO_CONTENT)
  @UseGuards(JwtAuthGuard)
  async logout(@CurrentUser() user: CurrentUserType): Promise<void> {
    await this.auth.logout(user.userId, user.sessionId, user.deviceId);
  }

  /** Sends a new verification code by email (default) or SMS. */
  @Post('email/verify/request')
  @HttpCode(HttpStatus.NO_CONTENT)
  @UseGuards(JwtAuthGuard)
  @Throttle({ default: { limit: EMAIL_THROTTLE_LIMIT, ttl: 60_000 } })
  requestEmailVerification(
    @CurrentUser() user: CurrentUserType,
    @Body() dto: RequestEmailVerificationDto,
  ): Promise<void> {
    return this.auth.requestEmailVerification(user.userId, dto.channel ?? 'EMAIL');
  }

  /** Confirms the email address with the code from the email. */
  @Post('email/verify')
  @HttpCode(HttpStatus.OK)
  @UseGuards(JwtAuthGuard)
  @Throttle({ default: { limit: EMAIL_THROTTLE_LIMIT, ttl: 60_000 } })
  verifyEmail(@CurrentUser() user: CurrentUserType, @Body() dto: VerifyEmailDto): Promise<PublicUser> {
    return this.auth.verifyEmail(user.userId, dto.code);
  }

  /** Sends a password reset code. Always answers 204, even for unknown emails. */
  @Post('password/forgot')
  @HttpCode(HttpStatus.NO_CONTENT)
  @Throttle({ default: { limit: EMAIL_THROTTLE_LIMIT, ttl: 60_000 } })
  forgotPassword(@Body() dto: ForgotPasswordDto): Promise<void> {
    return this.auth.requestPasswordReset(dto.email);
  }

  /** Sets a new password with a reset code. Ends every existing session. */
  @Post('password/reset')
  @HttpCode(HttpStatus.NO_CONTENT)
  @Throttle({ default: { limit: PASSWORD_RESET_THROTTLE_LIMIT, ttl: 60_000 } })
  resetPassword(@Body() dto: ResetPasswordDto): Promise<void> {
    return this.auth.resetPassword(dto.email, dto.code, dto.newPassword);
  }
}
