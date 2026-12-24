import { Type } from 'class-transformer';
import { IsInt, IsOptional, IsString, Max, MaxLength, Min } from 'class-validator';

export class UploadMediaQueryDto {
  /** Display name hint only. The server sanitizes it and never trusts a path. */
  @IsOptional()
  @IsString()
  @MaxLength(200)
  fileName?: string;

  /** Duration hint for voice messages, in milliseconds. */
  @IsOptional()
  @Type(() => Number)
  @IsInt()
  @Min(0)
  @Max(3_600_000)
  durationMs?: number;
}
