import { Transform } from 'class-transformer';
import {
  IsEnum,
  IsIn,
  IsNumber,
  IsOptional,
  IsString,
  IsUUID,
  Length,
  Matches,
  Max,
  MaxLength,
  Min,
} from 'class-validator';
import { AppealStatus, ModerationStatus, ReportReason } from '@prisma/client';

const trim = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() : value;

export class CreateReportDto {
  /** Reported user, when no message is named. */
  @IsOptional()
  @IsUUID()
  reportedUserId?: string;

  /** Reported message. The server finds the conversation and its sender. */
  @IsOptional()
  @IsUUID()
  messageId?: string;

  /** Optional chat of the reported message. Checked when present. */
  @IsOptional()
  @IsUUID()
  conversationId?: string;

  @IsEnum(ReportReason)
  reason!: ReportReason;

  @IsOptional()
  @Transform(trim)
  @IsString()
  @MaxLength(500)
  details?: string;
}

export class CreateAppealDto {
  @IsUUID()
  reportId!: string;

  @Transform(trim)
  @IsString()
  @Length(10, 1000, { message: 'Appeal text must be 10-1000 characters' })
  text!: string;
}

export class EmergencyContactDto {
  @Transform(trim)
  @IsString()
  @Length(1, 50, { message: 'Contact name must be 1-50 characters' })
  name!: string;

  @Transform(trim)
  @IsString()
  @Matches(/^\+[1-9]\d{7,14}$/, {
    message: 'phone must be an international number like +15551234567',
  })
  phone!: string;
}

export class TriggerSosDto {
  @IsOptional()
  @Transform(trim)
  @IsString()
  @MaxLength(300)
  message?: string;

  @IsOptional()
  @IsNumber()
  @Min(-90)
  @Max(90)
  latitude?: number;

  @IsOptional()
  @IsNumber()
  @Min(-180)
  @Max(180)
  longitude?: number;
}

export class ListModerationQueryDto {
  @IsOptional()
  @IsIn(['OPEN', 'RESOLVED', 'DISMISSED'])
  status?: ModerationStatus;
}

export class ResolveReportDto {
  @IsIn(['RESOLVED', 'DISMISSED'])
  status!: 'RESOLVED' | 'DISMISSED';

  @IsOptional()
  @Transform(trim)
  @IsString()
  @MaxLength(300)
  note?: string;
}

export class ResolveAppealDto {
  @IsIn(['ACCEPTED', 'REJECTED'])
  status!: 'ACCEPTED' | 'REJECTED';

  @IsOptional()
  @Transform(trim)
  @IsString()
  @MaxLength(300)
  note?: string;
}

export class ListAppealsQueryDto {
  @IsOptional()
  @IsIn(['OPEN', 'ACCEPTED', 'REJECTED'])
  status?: AppealStatus;
}
