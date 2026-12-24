import { Transform, Type } from 'class-transformer';
import {
  IsEmail,
  IsEnum,
  IsIn,
  IsOptional,
  IsString,
  Length,
  Matches,
  MaxLength,
  ValidateNested,
} from 'class-validator';
import { DevicePlatform } from '@prisma/client';

export class DeviceDto {
  @IsString()
  @Length(1, 80)
  name!: string;

  @IsEnum(DevicePlatform)
  platform!: DevicePlatform;
}

export class RegisterDto {
  @Transform(({ value }) => (typeof value === 'string' ? value.trim().toLowerCase() : value))
  @IsEmail()
  @MaxLength(254)
  email!: string;

  @Transform(({ value }) => (typeof value === 'string' ? value.trim().toLowerCase() : value))
  @IsString()
  @Matches(/^[a-z0-9_]{3,30}$/, {
    message: 'username must be 3-30 characters: lowercase letters, digits or underscore',
  })
  username!: string;

  /** Optional E.164 phone number for SMS verification fallback. */
  @IsOptional()
  @Transform(({ value }) => (typeof value === 'string' ? value.trim() : value))
  @IsString()
  @Matches(/^\+[1-9]\d{7,14}$/, {
    message: 'phone must be an international number like +15551234567',
  })
  phone?: string;

  @IsString()
  @Length(8, 128)
  password!: string;

  @IsString()
  @Length(1, 50)
  displayName!: string;

  @IsOptional()
  @ValidateNested()
  @Type(() => DeviceDto)
  device?: DeviceDto;
}

export class LoginDto {
  @Transform(({ value }) => (typeof value === 'string' ? value.trim().toLowerCase() : value))
  @IsString()
  @Length(3, 254)
  identifier!: string;

  @IsString()
  @Length(1, 128)
  password!: string;

  @IsOptional()
  @ValidateNested()
  @Type(() => DeviceDto)
  device?: DeviceDto;
}

export class RefreshDto {
  @IsString()
  @Length(32, 256)
  refreshToken!: string;
}

export class DeleteAccountDto {
  @IsString()
  @Length(1, 128)
  password!: string;
}

export const VERIFY_CHANNELS = ['EMAIL', 'SMS'] as const;
export type VerifyChannel = (typeof VERIFY_CHANNELS)[number];

/** Channel for a new verification code. Missing channel means email. */
export class RequestEmailVerificationDto {
  @IsOptional()
  @Transform(({ value }) => (typeof value === 'string' ? value.trim().toUpperCase() : value))
  @IsIn(VERIFY_CHANNELS)
  channel?: VerifyChannel;
}

export class VerifyEmailDto {
  @IsString()
  @Length(4, 32)
  code!: string;
}

export class ForgotPasswordDto {
  @Transform(({ value }) => (typeof value === 'string' ? value.trim().toLowerCase() : value))
  @IsEmail()
  @MaxLength(254)
  email!: string;
}

export class ResetPasswordDto {
  @Transform(({ value }) => (typeof value === 'string' ? value.trim().toLowerCase() : value))
  @IsEmail()
  @MaxLength(254)
  email!: string;

  @IsString()
  @Length(4, 32)
  code!: string;

  @IsString()
  @Length(8, 128)
  newPassword!: string;
}
