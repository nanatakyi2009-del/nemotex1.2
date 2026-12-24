import { Transform } from 'class-transformer';
import { IsString, Matches } from 'class-validator';

export class AddContactDto {
  @Transform(({ value }) => (typeof value === 'string' ? value.trim().toLowerCase() : value))
  @IsString()
  @Matches(/^[a-z0-9_]{3,30}$/, {
    message: 'username must be 3-30 characters: lowercase letters, digits or underscore',
  })
  username!: string;
}
