import { DevicePlatform } from '@prisma/client';
import { IsEnum, IsString, Length } from 'class-validator';

export class RegisterPushTokenDto {
  @IsString()
  @Length(8, 4096)
  token!: string;

  @IsEnum(DevicePlatform)
  platform!: DevicePlatform;
}

export class UnregisterPushTokenDto {
  @IsString()
  @Length(8, 4096)
  token!: string;
}
