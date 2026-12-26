const DEV_FALLBACK_SECRET = 'dev-only-access-secret';

export function accessSecret(): string {
  const secret = process.env.JWT_ACCESS_SECRET;
  if (secret && secret.length > 0) return secret;
  if (process.env.NODE_ENV === 'production') {
    throw new Error('JWT_ACCESS_SECRET must be set in production');
  }
  return DEV_FALLBACK_SECRET;
}

export function accessTtlSeconds(): number {
  const value = Number(process.env.JWT_ACCESS_TTL_SECONDS ?? 900);
  if (!Number.isInteger(value) || value < 60 || value > 3600) {
    throw new Error('JWT_ACCESS_TTL_SECONDS must be an integer from 60 to 3600');
  }
  return value;
}

export function refreshTtlDays(): number {
  const value = Number(process.env.REFRESH_TTL_DAYS ?? 30);
  if (!Number.isInteger(value) || value < 1 || value > 365) {
    throw new Error('REFRESH_TTL_DAYS must be an integer from 1 to 365');
  }
  return value;
}

export interface AccessTokenPayload {
  sub: string;
  sid: string;
  did: string;
}
