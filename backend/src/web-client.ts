import type { NestExpressApplication } from '@nestjs/platform-express';
import { existsSync } from 'node:fs';
import { join } from 'node:path';

/**
 * Serves the Phase 11 web client from the repository's web/ folder at "/".
 * API routes stay under /v1. Returns false (and serves nothing) when the
 * folder has no index.html, for example in a backend-only deployment.
 */
export function configureWebClient(
  app: NestExpressApplication,
  webDir: string = join(__dirname, '..', '..', 'web'),
): boolean {
  if (!existsSync(join(webDir, 'index.html'))) return false;
  app.useStaticAssets(webDir, { index: 'index.html' });
  return true;
}
