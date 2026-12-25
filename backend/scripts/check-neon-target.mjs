// Safety check for the manual Neon migration workflow.
// The connection string comes from a secret; this script never prints it.
const raw = process.env.DIRECT_URL || '';

function fail(message) {
  console.error(message);
  process.exit(1);
}

if (!raw) fail('The NEON_DIRECT_URL repository secret is not set.');

let url;
try {
  url = new URL(raw);
} catch {
  fail('NEON_DIRECT_URL is not a valid URL.');
}

if (url.protocol !== 'postgresql:' && url.protocol !== 'postgres:') {
  fail('NEON_DIRECT_URL must start with postgresql:// or postgres://');
}
if (url.hostname.includes('-pooler')) {
  fail('NEON_DIRECT_URL must be the direct Neon host, not the pooler.');
}
if (!url.hostname.endsWith('.neon.tech')) {
  fail('NEON_DIRECT_URL does not point to a Neon host.');
}

const expected = (process.env.EXPECTED_NEON_HOST || '').trim();
if (!expected) {
  fail('Set the NEMOTEX_NEON_HOST repository variable to the host name from the direct connection string.');
}
if (url.hostname !== expected) {
  fail('NEON_DIRECT_URL host does not match NEMOTEX_NEON_HOST.');
}

console.log('Database target check passed.');
