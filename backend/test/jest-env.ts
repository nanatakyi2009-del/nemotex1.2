// Environment used by all automated tests.
// The test database is an embedded PostgreSQL instance started per test run.
process.env.NODE_ENV = 'test';
process.env.JWT_ACCESS_SECRET = 'test-access-secret-not-for-production-use';
process.env.JWT_ACCESS_TTL_SECONDS = '900';
process.env.REFRESH_TTL_DAYS = '30';
// Functional tests send many requests from one IP. The rate-limit spec sets
// these back to production values before it loads the application.
process.env.AUTH_THROTTLE_LIMIT = '1000';
process.env.REFRESH_THROTTLE_LIMIT = '1000';
process.env.EMAIL_THROTTLE_LIMIT = '1000';
process.env.PASSWORD_RESET_THROTTLE_LIMIT = '1000';
// Private media files written during tests go to a scratch directory.
process.env.MEDIA_DIR = '/tmp/nemotex-media-test';
process.env.DATABASE_URL =
  process.env.TEST_DATABASE_URL ??
  'postgresql://nemotex:nemotex@127.0.0.1:55432/nemotex_test?schema=public';
