import { execFileSync } from 'node:child_process';
import { mkdirSync, rmSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { Client } from 'pg';

export const TEST_DB_PORT = 55432;
export const TEST_DB_NAME = 'nemotex_test';
export const TEST_DB_URL = `postgresql://nemotex:nemotex@127.0.0.1:${TEST_DB_PORT}/${TEST_DB_NAME}?schema=public`;

export interface RunningTestDb {
  stop: () => Promise<void>;
}

/**
 * Starts a real PostgreSQL server in a temporary directory using the
 * `@embedded-postgres/linux-x64` binaries (no root or system install needed),
 * then applies the committed Prisma migrations. Used by integration tests only.
 */
export async function startTestDb(): Promise<RunningTestDb> {
  const nativeDir = path.join(
    process.cwd(),
    'node_modules',
    '@embedded-postgres',
    'linux-x64',
    'native',
  );
  const binDir = path.join(nativeDir, 'bin');
  const libDir = path.join(nativeDir, 'lib');
  const dataDir = `/tmp/nemotex-pg-${process.pid}`;
  const pwFile = `/tmp/nemotex-pg-pw-${process.pid}`;
  const logFile = `/tmp/nemotex-pg-${process.pid}.log`;

  rmSync(dataDir, { recursive: true, force: true });
  mkdirSync(dataDir, { recursive: true });
  writeFileSync(pwFile, 'nemotex\n', { mode: 0o600 });

  const env = {
    ...process.env,
    LD_LIBRARY_PATH: `${libDir}:${process.env.LD_LIBRARY_PATH ?? ''}`,
    LC_ALL: 'C',
  };

  execFileSync(
    path.join(binDir, 'initdb'),
    [
      '-D',
      dataDir,
      '-U',
      'nemotex',
      '--auth=scram-sha-256',
      `--pwfile=${pwFile}`,
      '--encoding=UTF8',
      '--locale=C',
    ],
    { env, stdio: 'pipe' },
  );

  execFileSync(
    path.join(binDir, 'pg_ctl'),
    [
      '-D',
      dataDir,
      '-l',
      logFile,
      '-o',
      `-p ${TEST_DB_PORT} -k /tmp -h 127.0.0.1`,
      '-w',
      'start',
    ],
    { env, stdio: 'pipe' },
  );

  const admin = new Client({
    host: '127.0.0.1',
    port: TEST_DB_PORT,
    user: 'nemotex',
    password: 'nemotex',
    database: 'postgres',
  });
  await admin.connect();
  await admin.query(`CREATE DATABASE ${TEST_DB_NAME}`);
  await admin.end();

  process.env.DATABASE_URL = TEST_DB_URL;
  execFileSync(
    'npx',
    ['prisma', 'migrate', 'deploy'],
    {
      cwd: process.cwd(),
      env: { ...process.env, DATABASE_URL: TEST_DB_URL },
      stdio: 'pipe',
    },
  );

  return {
    stop: async () => {
      try {
        execFileSync(path.join(binDir, 'pg_ctl'), ['-D', dataDir, '-m', 'fast', '-w', 'stop'], {
          env,
          stdio: 'pipe',
        });
      } catch {
        // Server may already be stopped.
      }
      rmSync(dataDir, { recursive: true, force: true });
      rmSync(pwFile, { force: true });
    },
  };
}
