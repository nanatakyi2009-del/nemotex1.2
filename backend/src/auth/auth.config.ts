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
  return Number(process.env.JWT_ACCESS_TTL_SECONDS ?? 900);
}

export function refreshTtlDays(): number {
  return Number(process.env.REFRESH_TTL_DAYS ?? 30);
}

export interface AccessTokenPayload {
  sub: string;
  sid: string;
  did: string;
}
