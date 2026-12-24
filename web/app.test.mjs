// Run with: node --test web/app.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import {
  apiUrl,
  conversationPreview,
  conversationTitle,
  errorMessageFrom,
  formatTime,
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

test('formatTime rejects invalid dates', () => {
  assert.equal(formatTime('not a date'), '');
  assert.equal(typeof formatTime('2026-12-24T10:15:00.000Z'), 'string');
  assert.ok(formatTime('2026-12-24T10:15:00.000Z').length > 0);
});
