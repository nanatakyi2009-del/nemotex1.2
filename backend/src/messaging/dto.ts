import { Type } from 'class-transformer';
import {
  ArrayMaxSize,
  ArrayMinSize,
  IsArray,
  IsIn,
  IsInt,
  IsOptional,
  IsString,
  IsUUID,
  Length,
  Matches,
  Max,
  MaxLength,
  Min,
} from 'class-validator';

/** Values accepted for disappearing messages, in seconds. 0 turns it off. */
export const DISAPPEARING_SECONDS = [0, 60, 3600, 86400, 604800] as const;

const USERNAME_PATTERN = /^[a-zA-Z0-9_]+$/;

export class CreateConversationDto {
  @IsString()
  @Length(3, 30)
  @Matches(USERNAME_PATTERN, {
    message: 'username must contain only letters, digits or underscores',
  })
  username!: string;
}

export class CreateGroupDto {
  @IsString()
  @Length(1, 80)
  title!: string;

  @IsOptional()
  @IsString()
  @MaxLength(300)
  description?: string;

  @IsArray()
  @ArrayMinSize(1)
  @ArrayMaxSize(49)
  @Matches(USERNAME_PATTERN, {
    each: true,
    message: 'member usernames must contain only letters, digits or underscores',
  })
  @Length(3, 30, { each: true })
  memberUsernames!: string[];

  @IsOptional()
  @IsIn(DISAPPEARING_SECONDS)
  disappearingSeconds?: number;
}

export class SendMessageDto {
  @IsString()
  @Length(1, 64)
  @Matches(/^[A-Za-z0-9_-]+$/, {
    message: 'clientMessageId must contain only letters, digits, hyphens or underscores',
  })
  clientMessageId!: string;

  /** Text body, or the caption when an attachment is present. */
  @IsOptional()
  @IsString()
  @MaxLength(4000)
  body?: string;

  /** An attachment uploaded by the sender and not used by another message. */
  @IsOptional()
  @IsUUID()
  attachmentId?: string;
}

export class EditMessageDto {
  @IsString()
  @Length(1, 4000)
  body!: string;
}

export class MarkReadDto {
  @IsInt()
  @Min(0)
  @Max(2_147_483_647)
  upToSeq!: number;
}

export class ListMessagesQueryDto {
  @IsOptional()
  @Type(() => Number)
  @IsInt()
  @Min(1)
  @Max(100)
  limit?: number;

  @IsOptional()
  @Type(() => Number)
  @IsInt()
  @Min(1)
  @Max(2_147_483_647)
  beforeSeq?: number;

  @IsOptional()
  @Type(() => Number)
  @IsInt()
  @Min(0)
  @Max(2_147_483_647)
  afterSeq?: number;
}

export class UpdateConversationDto {
  @IsOptional()
  @IsString()
  @Length(1, 80)
  title?: string;

  @IsOptional()
  @IsString()
  @MaxLength(300)
  description?: string;

  @IsOptional()
  @IsIn(DISAPPEARING_SECONDS)
  disappearingSeconds?: number;
}

export class AddMemberDto {
  @IsString()
  @Length(3, 30)
  @Matches(USERNAME_PATTERN, {
    message: 'username must contain only letters, digits or underscores',
  })
  username!: string;
}

export class UpdateMemberRoleDto {
  @IsIn(['ADMIN', 'MEMBER'])
  role!: 'ADMIN' | 'MEMBER';
}
