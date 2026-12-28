import {
  IsIn,
  IsInt,
  IsOptional,
  IsString,
  IsUUID,
  Length,
  MaxLength,
  Min,
} from 'class-validator';

export const CALL_KINDS = ['AUDIO', 'VIDEO'] as const;
export type CallKind = (typeof CALL_KINDS)[number];

export class StartCallDto {
  @IsUUID()
  conversationId!: string;

  @IsIn(CALL_KINDS)
  kind!: CallKind;

  /** SDP offer created by the caller's WebRTC stack. */
  @IsString()
  @Length(1, 20000)
  sdpOffer!: string;
}

export class AnswerCallDto {
  /** SDP answer created by the callee's WebRTC stack. */
  @IsString()
  @Length(1, 20000)
  sdpAnswer!: string;
}

export class IceCandidateDto {
  @IsString()
  @Length(1, 4000)
  candidate!: string;

  @IsOptional()
  @IsString()
  @MaxLength(64)
  sdpMid?: string;

  @IsOptional()
  @IsInt()
  @Min(0)
  sdpMLineIndex?: number;

  @IsOptional()
  @IsUUID()
  restartId?: string;

  @IsOptional()
  @IsInt()
  @Min(0)
  generation?: number;
}

export class IceRestartOfferDto {
  @IsUUID()
  restartId!: string;

  @IsInt()
  @Min(0)
  generation!: number;

  @IsString()
  @Length(1, 20000)
  sdpOffer!: string;
}

export class IceRestartAnswerDto {
  @IsUUID()
  restartId!: string;

  @IsInt()
  @Min(0)
  generation!: number;

  @IsString()
  @Length(1, 20000)
  sdpAnswer!: string;
}