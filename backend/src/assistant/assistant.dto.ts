import { Type } from 'class-transformer';
import {
  ArrayMaxSize,
  ArrayMinSize,
  IsArray,
  IsIn,
  IsOptional,
  IsString,
  IsUUID,
  Length,
  Matches,
  ValidateNested,
} from 'class-validator';

export const ASSISTANT_ROLES = ['user', 'assistant'] as const;
export type AssistantMessageRole = (typeof ASSISTANT_ROLES)[number];

export class AssistantMessageDto {
  @IsIn(ASSISTANT_ROLES)
  role!: AssistantMessageRole;

  @IsString()
  @Length(1, 4000)
  content!: string;
}

export class AssistantChatDto {
  @IsArray()
  @ArrayMinSize(1)
  @ArrayMaxSize(20)
  @ValidateNested({ each: true })
  @Type(() => AssistantMessageDto)
  messages!: AssistantMessageDto[];

  /**
   * Optional chat the user lets the assistant read. The user must be a
   * participant of this conversation; otherwise the request gets 404.
   */
  @IsOptional()
  @IsUUID()
  conversationId?: string;
}

export class SmartRepliesDto {
  @IsUUID()
  conversationId!: string;
}

export class TranslateDto {
  @IsString()
  @Length(1, 4000)
  text!: string;

  /** Language code or name, such as "es", "en-GB" or "Spanish". */
  @IsString()
  @Matches(/^[A-Za-z][A-Za-z -]{1,34}$/)
  targetLanguage!: string;
}
