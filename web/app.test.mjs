// Run with: node --test web/app.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import {
  AVATAR_OPTIONS,
  PET_OPTIONS,
  PALETTE,
  apiUrl,
  avatarSvg,
  conversationPreview,
  conversationTitle,
  errorMessageFrom,
  formatDateTime,
  formatTime,
  mergeMessages,
  normalizeAvatar,
  normalizePet,
  parseUsernames,
  petSvg,
  reportReasonLabel,
  statusLabel,
} from './app.js';

test('conversationTitle uses the group title or the direct peer name', () => {
  assert.equal(conversationTitle(null), 'Chat');
  assert.equal(
    conversationTitle({ type: 'GROUP', title: '  Team  ', peer: null }),
    'Team',
  );
  assert.equal(conversationTitle({ type: 'GROUP', title: null }), 'Group');
  assert.equal(
    conversationTitle({ type: 'DIRECT', peer: { displayName: 'Ada', username: 'ada' } }),
    'Ada',
  );
  assert.equal(
    conversationTitle({ type: 'DIRECT', peer: { displayName: '  ', username: 'ada' } }),
    'ada',
  );
  assert.equal(conversationTitle({ type: 'DIRECT', peer: null }), 'Chat');
});

test('conversationPreview hides previews of deleted messages', () => {
  assert.equal(conversationPreview({ lastMessage: null }), '');
  assert.equal(
    conversationPreview({ lastMessage: { body: 'Hi there', deletedAt: null } }),
    'Hi there',
  );
  assert.equal(
    conversationPreview({ lastMessage: { body: '', deletedAt: '2026-12-24T00:00:00Z' } }),
    'Message deleted',
  );
  assert.equal(
    conversationPreview({
      lastMessage: {
        body: '',
        deletedAt: null,
        attachment: { fileName: 'photo.jpg' },
      },
    }),
    'photo.jpg',
  );
  assert.equal(
    conversationPreview({ lastMessage: { body: '  ', attachment: null, deletedAt: null } }),
    '',
  );
});

test('errorMessageFrom reads API error shapes', () => {
  assert.equal(errorMessageFrom({ message: 'Not found', statusCode: 404 }, 404), 'Not found');
  assert.equal(
    errorMessageFrom({ message: ['a must be a uuid', 'b is required'] }, 400),
    'a must be a uuid; b is required',
  );
  assert.equal(errorMessageFrom(null, 500), 'Request failed (500)');
  assert.equal(errorMessageFrom('  ', 502), 'Request failed (502)');
  assert.equal(errorMessageFrom('Plain text', 400), 'Plain text');
});

test('apiUrl puts every path under /v1', () => {
  assert.equal(apiUrl('conversations'), '/v1/conversations');
  assert.equal(apiUrl('/auth/login'), '/v1/auth/login');
  assert.equal(apiUrl('conversations/abc/messages?limit=50'), '/v1/conversations/abc/messages?limit=50');
});

test('formatTime and formatDateTime reject invalid dates', () => {
  assert.equal(formatTime('not a date'), '');
  assert.equal(formatDateTime('not a date'), '');
  assert.equal(typeof formatTime('2026-12-24T10:15:00.000Z'), 'string');
  assert.ok(formatTime('2026-12-24T10:15:00.000Z').length > 0);
  assert.ok(formatDateTime('2026-12-24T10:15:00.000Z').length > 0);
});

test('parseUsernames splits, lowercases and removes repeats', () => {
  assert.deepEqual(parseUsernames('Ada_Lovelace, bob_builder  ada_lovelace;'), [
    'ada_lovelace',
    'bob_builder',
  ]);
  assert.deepEqual(parseUsernames('   '), []);
  assert.deepEqual(parseUsernames(null), []);
});

test('normalizeAvatar only accepts allowlisted options', () => {
  assert.deepEqual(normalizeAvatar(null), {
    background: 'navy',
    body: 'turquoise',
    eyes: 'dot',
    accessory: 'none',
  });
  assert.deepEqual(
    normalizeAvatar({
      background: 'plum',
      body: 'gold',
      eyes: 'star',
      accessory: 'crown',
    }),
    { background: 'plum', body: 'gold', eyes: 'star', accessory: 'crown' },
  );
  // Unknown values fall back to the defaults.
  assert.deepEqual(
    normalizeAvatar({
      background: 'script',
      body: '<script>',
      eyes: 42,
      accessory: null,
    }),
    { background: 'navy', body: 'turquoise', eyes: 'dot', accessory: 'none' },
  );
});

test('normalizePet validates options and the name', () => {
  assert.equal(normalizePet(null), null);
  assert.equal(normalizePet('cat'), null);
  assert.deepEqual(
    normalizePet({ species: 'dragon', color: 'gold', accessory: 'sparkle', name: '  Spark  ' }),
    { species: 'dragon', color: 'gold', accessory: 'sparkle', name: 'Spark' },
  );
  assert.deepEqual(
    normalizePet({ species: 'unicorn', color: 'pink', accessory: 'jetpack', name: '   ' }),
    { species: 'cat', color: 'coral', accessory: 'none', name: 'Mochi' },
  );
  const long = normalizePet({
    species: 'bot',
    color: 'mist',
    accessory: 'bow',
    name: 'x'.repeat(50),
  });
  assert.equal(long.name.length, 20);
});

test('avatarSvg uses allowlisted colors and never echoes bad input', () => {
  const svg = avatarSvg(
    {
      background: 'plum',
      body: 'gold',
      eyes: 'star',
      accessory: 'hat',
    },
    48,
  );
  assert.ok(svg.startsWith('<svg '));
  assert.ok(svg.includes(`fill="${PALETTE.plum}"`));
  assert.ok(svg.includes(`fill="${PALETTE.gold}"`));
  assert.ok(svg.includes('width="48"'));
  assert.ok(svg.includes('height="48"'));

  const bad = avatarSvg({
    background: '"><script>alert(1)</script>',
    body: '#000',
    eyes: 'evil',
    accessory: 'onerror',
  });
  assert.ok(!bad.includes('<script'));
  assert.ok(!bad.includes('onerror'));
  assert.ok(bad.includes(`fill="${PALETTE.navy}"`));
  assert.ok(bad.includes(`fill="${PALETTE.turquoise}"`));
});

test('avatarSvg draws every allowed option', () => {
  for (const background of AVATAR_OPTIONS.background) {
    for (const eyes of AVATAR_OPTIONS.eyes) {
      const svg = avatarSvg({ background, body: 'mist', eyes, accessory: 'none' });
      assert.ok(svg.includes(`fill="${PALETTE[background]}"`), background);
    }
  }
  for (const accessory of AVATAR_OPTIONS.accessory) {
    const svg = avatarSvg({ background: 'navy', body: 'coral', eyes: 'dot', accessory });
    assert.ok(svg.includes('</svg>'), accessory);
  }
});

test('petSvg returns nothing without a pet and draws every species', () => {
  assert.equal(petSvg(null), '');
  assert.ok(petSvg({ species: 'cat', color: 'coral', accessory: 'bow', name: 'Mochi' }).startsWith('<svg '));
  for (const species of PET_OPTIONS.species) {
    const svg = petSvg({ species, color: 'turquoise', accessory: 'sparkle', name: 'Pet' });
    assert.ok(svg.includes(`fill="${PALETTE.turquoise}"`), species);
  }
  const bad = petSvg({ species: '<img>', color: 'red', accessory: 'x', name: 'Pet' });
  assert.ok(!bad.includes('<img'));
  assert.ok(bad.includes(`fill="${PALETTE.coral}"`));
});

test('mergeMessages keeps older loaded rows and applies edits', () => {
  const existing = [
    { id: 'a', seq: 1, body: 'old' },
    { id: 'b', seq: 2, body: 'first' },
  ];
  const merged = mergeMessages(existing, [
    { id: 'b', seq: 2, body: 'edited' },
    { id: 'c', seq: 3, body: 'new' },
  ]);
  assert.deepEqual(
    merged.map((m) => [m.id, m.seq, m.body]),
    [
      ['a', 1, 'old'],
      ['b', 2, 'edited'],
      ['c', 3, 'new'],
    ],
  );
  assert.deepEqual(mergeMessages(null, null), []);
});

test('labels for report reasons and moderation statuses', () => {
  assert.equal(reportReasonLabel('HARASSMENT'), 'Harassment');
  assert.equal(reportReasonLabel('UNKNOWN'), 'Unknown');
  assert.equal(statusLabel('OPEN'), 'Open');
  assert.equal(statusLabel('RESOLVED'), 'Resolved');
  assert.equal(statusLabel('ACCEPTED'), 'Accepted');
  assert.equal(statusLabel('REJECTED'), 'Rejected');
});
