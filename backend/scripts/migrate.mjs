// Applies committed Prisma migrations to the database in DIRECT_URL.
// Neon needs a direct (non-pooled) connection for migrations. Fall back to
// DATABASE_URL for local databases and CI where there is no pooler.
import { spawnSync } from 'node:child_process';

const databaseUrl = process.env.DIRECT_URL || process.env.DATABASE_URL;
if (!databaseUrl) {
  console.error('Set DIRECT_URL (direct connection) or DATABASE_URL before running migrations.');
  process.exit(1);
}

const isWindows = process.platform === 'win32';
const result = spawnSync(
  isWindows ? 'npx.cmd' : 'npx',
  ['prisma', 'migrate', 'deploy'],
  {
    stdio: 'inherit',
    shell: isWindows,
    env: { ...process.env, DATABASE_URL: databaseUrl },
  },
);

if (result.error) {
  console.error(result.error.message);
  process.exit(1);
}
process.exit(result.status ?? 1);
