import { Transform, Type } from 'class-transformer';
import {
  IsBoolean,
  IsIn,
  IsOptional,
  IsString,
  IsUrl,
  Length,
  Matches,
  MaxLength,
  ValidateNested,
} from 'class-validator';
import {
  AVATAR_ACCESSORIES,
  AVATAR_BACKGROUNDS,
  AVATAR_BODIES,
  AVATAR_EYES,
  PET_ACCESSORIES,
  PET_COLORS,
  PET_SPECIES,
} from './customization';

/** Pixel-art avatar choices saved with the profile. */
export class AvatarConfigDto {
  @IsIn([...AVATAR_BACKGROUNDS])
  background!: string;

  @IsIn([...AVATAR_BODIES])
  body!: string;

  @IsIn([...AVATAR_EYES])
  eyes!: string;

  @IsIn([...AVATAR_ACCESSORIES])
  accessory!: string;
}

/** Pixel-art pet saved with the profile. */
export class PetConfigDto {
  @IsIn([...PET_SPECIES])
  species!: string;

  @IsIn([...PET_COLORS])
  color!: string;

  @IsIn([...PET_ACCESSORIES])
  accessory!: string;

  @IsString()
  @Transform(({ value }) => (typeof value === 'string' ? value.trim() : value))
  @Length(1, 20, { message: 'Pet name must be 1-20 characters' })
  name!: string;
}

export class UpdateMeDto {
  @IsOptional()
  @IsString()
  @Length(1, 50)
  displayName?: string;

  @IsOptional()
  @IsString()
  @MaxLength(300)
  bio?: string | null;

  @IsOptional()
  @IsUrl({ require_tld: false })
  @MaxLength(500)
  avatarUrl?: string | null;

  /** Avatar studio choices. Null clears the custom avatar. */
  @IsOptional()
  @ValidateNested()
  @Type(() => AvatarConfigDto)
  avatarConfig?: AvatarConfigDto | null;

  /** Pet studio choices. Null removes the pet. */
  @IsOptional()
  @ValidateNested()
  @Type(() => PetConfigDto)
  pet?: PetConfigDto | null;

  /** E.164 phone number for SMS verification fallback. Null clears it. */
  @IsOptional()
  @Transform(({ value }) => (typeof value === 'string' ? value.trim() : value))
  @IsString()
  @Matches(/^\+[1-9]\d{7,14}$/, {
    message: 'phone must be an international number like +15551234567',
  })
  phone?: string | null;
}

export class SearchUsersQueryDto {
  @Transform(({ value }) => (typeof value === 'string' ? value.trim().toLowerCase() : value))
  @IsString()
  @Length(2, 30, { message: 'Search text must be 2-30 characters' })
  @Matches(/^[a-z0-9_]+$/, {
    message: 'Search text may only use lowercase letters, digits or underscore',
  })
  q!: string;
}

/** At least one field must be present; omitted fields keep their value. */
export class UpdateNotificationSettingsDto {
  @IsOptional()
  @IsBoolean()
  pushEnabled?: boolean;

  @IsOptional()
  @IsBoolean()
  previewEnabled?: boolean;

  /** Stealth Mode: pushes never show the sender name or the message text. */
  @IsOptional()
  @IsBoolean()
  stealthEnabled?: boolean;
}
