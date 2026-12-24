// NEMOTEX web client (Phase 11, expanded).
// A single-page app over the /v1 REST API with chats, groups, contacts,
// profile with avatar/pet studio, notifications, reports and appeals,
// Emergency SOS and message edit/delete.
// Pure helpers are exported so `node --test` can check them.

const STORAGE_KEY = 'nemotex.session';

// ---------------------------------------------------------------------------
// Pure helpers and shared options (safe to import in Node).

export const PALETTE = Object.freeze({
  navy: '#14224A',
  coral: '#FF6F61',
  turquoise: '#2EC4B6',
  mist: '#E8ECF7',
  plum: '#7B4B94',
  gold: '#F2C14E',
  lilac: '#C7A6F5',
  ink: '#070E22',
});

// Same ids as the backend allowlist and the Android studio.
export const AVATAR_OPTIONS = Object.freeze({
  background: ['navy', 'coral', 'turquoise', 'mist', 'plum'],
  body: ['coral', 'turquoise', 'mist', 'gold', 'lilac'],
  eyes: ['dot', 'wide', 'sleepy', 'happy', 'star'],
  accessory: ['none', 'hat', 'glasses', 'headphones', 'crown'],
});

export const PET_OPTIONS = Object.freeze({
  species: ['cat', 'dog', 'bunny', 'bot', 'dragon'],
  color: ['navy', 'coral', 'turquoise', 'mist', 'gold'],
  accessory: ['none', 'bow', 'scarf', 'sparkle'],
});

export const DEFAULT_AVATAR = Object.freeze({
  background: 'navy',
  body: 'turquoise',
  eyes: 'dot',
  accessory: 'none',
});

export const DEFAULT_PET = Object.freeze({
  species: 'cat',
  color: 'coral',
  accessory: 'none',
  name: 'Mochi',
});

export const REPORT_REASONS = ['SPAM', 'ABUSE', 'HARASSMENT', 'IMPERSONATION', 'OTHER'];

/** Title of a conversation row. Groups use the title, direct chats the peer name. */
export function conversationTitle(conversation) {
  if (!conversation) return 'Chat';
  if (conversation.type === 'GROUP') {
    return (conversation.title || '').trim() || 'Group';
  }
  const peer = conversation.peer || {};
  return (peer.displayName || '').trim() || peer.username || 'Chat';
}

/** One-line preview of the newest message. */
export function conversationPreview(conversation) {
  const message = conversation && conversation.lastMessage;
  if (!message) return '';
  if (message.deletedAt) return 'Message deleted';
  const body = (message.body || '').trim();
  if (body) return body;
  if (message.attachment) return message.attachment.fileName || 'Attachment';
  return '';
}

/** Short local time for a message. Invalid input becomes an empty string. */
export function formatTime(iso) {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '';
  return date.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
}

/** Short date and time for lists. Invalid input becomes an empty string. */
export function formatDateTime(iso) {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '';
  return date.toLocaleString([], { month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' });
}

/** Turns an API error body into one readable line. */
export function errorMessageFrom(body, status) {
  if (typeof body === 'string' && body.trim()) return body;
  if (body && typeof body.message === 'string') return body.message;
  if (body && Array.isArray(body.message)) return body.message.join('; ');
  return `Request failed (${status})`;
}

/** Builds a REST path under /v1. The browser client uses REST polling for chat updates. */
export function apiUrl(path) {
  return `/v1/${String(path).replace(/^\/+/, '')}`;
}

/** Capitalizes an enum value for display: HARASSMENT -> Harassment. */
export function wordLabel(value) {
  const text = String(value || '');
  if (!text) return '';
  return text.charAt(0).toUpperCase() + text.slice(1).toLowerCase();
}

export function reportReasonLabel(reason) {
  const labels = {
    SPAM: 'Spam',
    ABUSE: 'Abuse',
    HARASSMENT: 'Harassment',
    IMPERSONATION: 'Impersonation',
    OTHER: 'Other',
  };
  return labels[reason] || wordLabel(reason);
}

export function statusLabel(status) {
  const labels = {
    OPEN: 'Open',
    RESOLVED: 'Resolved',
    DISMISSED: 'Dismissed',
    ACCEPTED: 'Accepted',
    REJECTED: 'Rejected',
  };
  return labels[status] || wordLabel(status);
}

/** Splits a comma or space separated username list, lowercases and removes repeats. */
export function parseUsernames(text) {
  const seen = new Set();
  for (const part of String(text || '').split(/[\s,;]+/)) {
    const name = part.trim().toLowerCase();
    if (name) seen.add(name);
  }
  return [...seen];
}

/** Replaces each known avatar option, and falls back to the default. */
export function normalizeAvatar(config) {
  const source = config && typeof config === 'object' ? config : {};
  const pick = (key) =>
    AVATAR_OPTIONS[key].includes(source[key]) ? source[key] : DEFAULT_AVATAR[key];
  return {
    background: pick('background'),
    body: pick('body'),
    eyes: pick('eyes'),
    accessory: pick('accessory'),
  };
}

/** Returns a safe pet object, or null when there is no pet. */
export function normalizePet(pet) {
  if (!pet || typeof pet !== 'object') return null;
  const pick = (key) =>
    PET_OPTIONS[key].includes(pet[key]) ? pet[key] : DEFAULT_PET[key];
  const rawName = typeof pet.name === 'string' ? pet.name.trim().slice(0, 20) : '';
  return {
    species: pick('species'),
    color: pick('color'),
    accessory: pick('accessory'),
    name: rawName || DEFAULT_PET.name,
  };
}

/** Merges two message lists by id, newest changes win, sorted by seq. */
export function mergeMessages(existing, incoming) {
  const byId = new Map();
  for (const message of existing || []) byId.set(message.id, message);
  for (const message of incoming || []) byId.set(message.id, message);
  return [...byId.values()].sort((a, b) => a.seq - b.seq);
}

/** Pixel-art avatar on a 12 x 12 grid as an SVG string. Inputs are allowlisted. */
export function avatarSvg(config, size = 72) {
  const avatar = normalizeAvatar(config);
  const parts = [];
  const rect = (x, y, w, h, fill, extra = '') =>
    parts.push(`<rect x="${x}" y="${y}" width="${w}" height="${h}" fill="${fill}"${extra}/>`);
  const ink = PALETTE.ink;
  const body = PALETTE[avatar.body];

  rect(0, 0, 120, 120, PALETTE[avatar.background]);
  // Head and shoulders.
  rect(30, 30, 60, 60, body);
  rect(20, 50, 10, 30, body);
  rect(90, 50, 10, 30, body);
  // Mouth.
  rect(54, 72, 12, 4, ink, ' opacity="0.35"');

  // Eyes.
  for (const x of [42, 68]) {
    if (avatar.eyes === 'dot') {
      rect(x, 44, 10, 12, ink);
    } else if (avatar.eyes === 'wide') {
      rect(x - 2, 42, 16, 16, PALETTE.mist);
      rect(x + 2, 47, 7, 7, ink);
    } else if (avatar.eyes === 'sleepy') {
      rect(x - 2, 50, 14, 5, ink);
    } else if (avatar.eyes === 'happy') {
      rect(x - 2, 50, 14, 6, ink);
      rect(x - 2, 46, 4, 4, ink);
      rect(x + 8, 46, 4, 4, ink);
    } else if (avatar.eyes === 'star') {
      const cx = x + 5;
      const cy = 50;
      rect(cx - 3, cy - 9, 6, 18, PALETTE.gold);
      rect(cx - 9, cy - 3, 18, 6, PALETTE.gold);
    }
  }

  // Accessory.
  if (avatar.accessory === 'hat') {
    rect(26, 20, 68, 10, PALETTE.coral);
    rect(38, 6, 44, 14, PALETTE.coral);
  } else if (avatar.accessory === 'glasses') {
    parts.push(`<rect x="34" y="38" width="26" height="20" fill="none" stroke="${ink}" stroke-width="4"/>`);
    parts.push(`<rect x="60" y="38" width="26" height="20" fill="none" stroke="${ink}" stroke-width="4"/>`);
  } else if (avatar.accessory === 'headphones') {
    rect(24, 26, 72, 10, ink);
    rect(16, 44, 12, 26, ink);
    rect(92, 44, 12, 26, ink);
  } else if (avatar.accessory === 'crown') {
    rect(38, 10, 44, 10, PALETTE.gold);
    rect(38, 2, 8, 10, PALETTE.gold);
    rect(56, 0, 8, 12, PALETTE.gold);
    rect(74, 2, 8, 10, PALETTE.gold);
  }

  return (
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 120 120" width="${size}" height="${size}" ` +
    `shape-rendering="crispEdges" aria-hidden="true">${parts.join('')}</svg>`
  );
}

/** Pixel-art pet as an SVG string. Returns '' when there is no pet. */
export function petSvg(pet, size = 72) {
  const sprite = normalizePet(pet);
  if (!sprite) return '';
  const parts = [];
  const rect = (x, y, w, h, fill, extra = '') =>
    parts.push(`<rect x="${x}" y="${y}" width="${w}" height="${h}" fill="${fill}"${extra}/>`);
  const ink = PALETTE.ink;
  const color = PALETTE[sprite.color];

  rect(0, 0, 120, 120, PALETTE.navy);

  // Ears or head parts by species.
  if (sprite.species === 'cat') {
    rect(32, 18, 14, 14, color);
    rect(36, 10, 8, 10, color);
    rect(74, 18, 14, 14, color);
    rect(76, 10, 8, 10, color);
  } else if (sprite.species === 'dog') {
    rect(22, 32, 14, 32, color);
    rect(84, 32, 14, 32, color);
  } else if (sprite.species === 'bunny') {
    rect(40, 4, 10, 32, color);
    rect(70, 4, 10, 32, color);
  } else if (sprite.species === 'bot') {
    rect(58, 14, 4, 16, color);
    rect(52, 6, 16, 8, color);
  } else if (sprite.species === 'dragon') {
    rect(38, 16, 8, 16, color);
    rect(74, 16, 8, 16, color);
  }

  // Head, body and feet.
  rect(36, 28, 48, 36, color);
  rect(28, 62, 64, 38, color);
  rect(32, 96, 16, 10, color);
  rect(72, 96, 16, 10, color);

  // Face.
  rect(46, 42, 8, 8, ink);
  rect(66, 42, 8, 8, ink);
  rect(56, 54, 8, 5, ink, ' opacity="0.35"');

  // Accessory.
  if (sprite.accessory === 'bow') {
    rect(48, 62, 10, 10, PALETTE.coral);
    rect(62, 62, 10, 10, PALETTE.coral);
    rect(58, 64, 4, 6, PALETTE.coral);
  } else if (sprite.accessory === 'scarf') {
    rect(30, 62, 60, 8, PALETTE.turquoise);
    rect(70, 70, 8, 18, PALETTE.turquoise);
  } else if (sprite.accessory === 'sparkle') {
    for (const [cx, cy] of [[22, 30], [96, 30]]) {
      rect(cx - 2, cy - 8, 4, 16, PALETTE.gold);
      rect(cx - 8, cy - 2, 16, 4, PALETTE.gold);
    }
  }

  return (
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 120 120" width="${size}" height="${size}" ` +
    `shape-rendering="crispEdges" aria-hidden="true">${parts.join('')}</svg>`
  );
}

// ---------------------------------------------------------------------------
// Browser part. Nothing below runs in Node (document is undefined there).

function init() {
  const $ = (id) => document.getElementById(id);

  let session = loadSession();
  let me = null;
  let conversations = [];
  let activeConversation = null;
  let activeMessages = [];
  let messagesHasMore = false;
  let members = [];
  let editingMessageId = null;
  let reportTarget = null;
  let pollTimer = null;
  let toastTimer = null;
  let currentView = 'auth';
  let notifications = { pushEnabled: true, previewEnabled: true, stealthEnabled: false };
  let safetyReports = [];
  let safetyAppeals = [];

  function loadSession() {
    try {
      return JSON.parse(sessionStorage.getItem(STORAGE_KEY) || 'null');
    } catch {
      return null;
    }
  }

  function saveSession(next) {
    session = next;
    if (next) sessionStorage.setItem(STORAGE_KEY, JSON.stringify(next));
    else sessionStorage.removeItem(STORAGE_KEY);
  }

  function setError(id, text) {
    $(id).textContent = text || '';
  }

  function showToast(text) {
    const toast = $('toast');
    toast.textContent = text;
    toast.classList.remove('hidden');
    if (toastTimer) clearTimeout(toastTimer);
    toastTimer = setTimeout(() => {
      toast.classList.add('hidden');
      toast.textContent = '';
    }, 4000);
  }

  function makeId() {
    return crypto.randomUUID
      ? crypto.randomUUID()
      : `c-${Date.now()}-${Math.random().toString(36).slice(2)}`;
  }

  // --- HTTP ---------------------------------------------------------------

  async function rawRequest(method, path, body, accessToken) {
    const headers = {};
    if (accessToken) headers.Authorization = `Bearer ${accessToken}`;
    if (body !== undefined) headers['Content-Type'] = 'application/json';
    const response = await fetch(apiUrl(path), {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    const text = await response.text();
    let parsed = text;
    try {
      parsed = text ? JSON.parse(text) : null;
    } catch {
      // Keep the raw text for the error message.
    }
    if (!response.ok) {
      const error = new Error(errorMessageFrom(parsed, response.status));
      error.status = response.status;
      throw error;
    }
    return parsed;
  }

  async function refreshSession() {
    if (!session || !session.refreshToken) return null;
    const tokens = await rawRequest('POST', 'auth/refresh', { refreshToken: session.refreshToken });
    saveSession(tokens);
    return tokens;
  }

  async function api(method, path, body) {
    if (!session) throw new Error('Not signed in');
    try {
      return await rawRequest(method, path, body, session.accessToken);
    } catch (error) {
      if (error.status !== 401) throw error;
      // Access token expired: rotate once and retry.
      const tokens = await refreshSession().catch(() => null);
      if (!tokens) {
        saveSession(null);
        showAuth();
        throw new Error('Your session ended. Sign in again.');
      }
      return rawRequest(method, path, body, tokens.accessToken);
    }
  }

  // --- Navigation ---------------------------------------------------------

  function showView(name) {
    if (name !== 'chat') stopPolling();
    currentView = name;
    const sections = {
      auth: 'view-auth',
      chats: 'view-chats',
      chat: 'view-chat',
      contacts: 'view-contacts',
      profile: 'view-profile',
      safety: 'view-safety',
      sos: 'view-sos',
    };
    for (const [key, id] of Object.entries(sections)) {
      $(id).classList.toggle('hidden', key !== name);
    }
    $('main-nav').classList.toggle('hidden', name === 'auth');
    document.querySelectorAll('.nav-btn').forEach((btn) => {
      const target = btn.dataset.view;
      const active = target === name || (target === 'chats' && name === 'chat');
      btn.classList.toggle('active', active);
      if (active) btn.setAttribute('aria-current', 'page');
      else btn.removeAttribute('aria-current');
    });
    if (name === 'profile') fillProfileForm();
    else if (name === 'contacts') loadContacts();
    else if (name === 'safety') loadSafety();
    else if (name === 'sos') loadSos();
  }

  function showAuth() {
    stopPolling();
    me = null;
    activeConversation = null;
    activeMessages = [];
    members = [];
    clearEdit();
    $('who').replaceChildren();
    showView('auth');
  }

  function renderMe() {
    const who = $('who');
    who.replaceChildren();
    if (!me) return;
    const avatar = document.createElement('span');
    avatar.className = 'who-avatar';
    avatar.innerHTML = avatarSvg(me.profile && me.profile.avatarConfig, 26);
    const name = document.createElement('span');
    name.textContent = (me.profile && me.profile.displayName) || me.username || '';
    who.append(avatar, name);
  }

  async function enterApp() {
    try {
      me = await api('GET', 'users/me');
      notifications = await api('GET', 'users/me/notifications');
    } catch (error) {
      setError('auth-error', error.message);
      showAuth();
      return;
    }
    renderMe();
    showView('chats');
    await loadConversations();
  }

  async function signOut() {
    leaveChat();
    try {
      await api('POST', 'auth/logout');
    } catch {
      // Sign-out must work offline.
    }
    saveSession(null);
    showAuth();
  }

  // --- Conversations ------------------------------------------------------

  async function loadConversations() {
    try {
      conversations = await api('GET', 'conversations');
      setError('chats-error', '');
    } catch (error) {
      setError('chats-error', error.message);
      return;
    }
    const list = $('conversation-list');
    list.replaceChildren();
    $('chats-empty').classList.toggle('hidden', conversations.length > 0);
    for (const conversation of conversations) {
      const item = document.createElement('li');
      const button = document.createElement('button');
      button.type = 'button';
      button.className = 'conversation';
      const title = document.createElement('span');
      title.className = 'conversation-title';
      title.textContent = conversationTitle(conversation);
      const preview = document.createElement('span');
      preview.className = 'conversation-preview';
      preview.textContent = conversationPreview(conversation);
      button.append(title, preview);
      if (conversation.unreadCount > 0) {
        const badge = document.createElement('span');
        badge.className = 'badge';
        badge.textContent = `${conversation.unreadCount} new`;
        button.append(badge);
      }
      button.addEventListener('click', () => {
        openConversation(conversation.id).catch((error) => setError('chat-error', error.message));
      });
      item.append(button);
      list.append(item);
    }
  }

  // --- Chat ---------------------------------------------------------------

  function stopPolling() {
    if (pollTimer) clearInterval(pollTimer);
    pollTimer = null;
  }

  function startPolling() {
    stopPolling();
    pollTimer = setInterval(async () => {
      if (!session || currentView !== 'chat' || !activeConversation) return;
      try {
        await loadLatest();
        if (activeConversation && activeConversation.type === 'GROUP') await loadMembers();
      } catch {
        // Keep the chat usable while offline.
      }
    }, 5000);
  }

  function leaveChat() {
    stopPolling();
    activeConversation = null;
    activeMessages = [];
    messagesHasMore = false;
    members = [];
    clearEdit();
  }

  async function openConversation(conversationId) {
    stopPolling();
    clearEdit();
    activeConversation = conversations.find((c) => c.id === conversationId) || null;
    if (!activeConversation) activeConversation = await api('GET', `conversations/${conversationId}`);
    activeMessages = [];
    messagesHasMore = false;
    members = [];
    $('chat-title').textContent = conversationTitle(activeConversation);
    const isGroup = activeConversation.type === 'GROUP';
    $('group-toggle').classList.toggle('hidden', !isGroup);
    $('group-toggle').setAttribute('aria-expanded', 'false');
    $('group-panel').classList.add('hidden');
    setError('chat-error', '');
    setError('group-error', '');
    showView('chat');
    startPolling();
    try {
      await loadLatest(true);
      if (isGroup) await loadMembers();
    } catch (error) {
      setError('chat-error', error.message);
    }
    $('send-input').focus();
  }

  async function loadLatest(full = false) {
    if (!activeConversation) return;
    const conversation = await api('GET', `conversations/${activeConversation.id}`);
    activeConversation = conversation;
    $('chat-title').textContent = conversationTitle(conversation);
    const page = await api('GET', `conversations/${conversation.id}/messages?limit=50`);
    const incoming = page.messages || [];
    if (full) {
      activeMessages = mergeMessages([], incoming);
      messagesHasMore = page.hasMore === true;
    } else {
      const hadOlder = activeMessages.length > incoming.length;
      activeMessages = mergeMessages(activeMessages, incoming);
      if (!hadOlder) messagesHasMore = page.hasMore === true;
    }
    renderMessages(full);
    const lastSeq = conversation.lastMessage && conversation.lastMessage.seq;
    if (lastSeq) {
      await api('POST', `conversations/${conversation.id}/read`, { upToSeq: lastSeq }).catch(
        () => undefined,
      );
    }
  }

  async function loadOlder() {
    if (!activeConversation || activeMessages.length === 0) return;
    const oldest = activeMessages[0].seq;
    const page = await api(
      'GET',
      `conversations/${activeConversation.id}/messages?limit=50&beforeSeq=${oldest}`,
    );
    activeMessages = mergeMessages(activeMessages, page.messages || []);
    messagesHasMore = page.hasMore === true;
    renderMessages(false);
  }

  function senderName(userId) {
    const member = members.find((m) => m.userId === userId);
    return member ? member.displayName || member.username : 'Member';
  }

  function actionButton(label, onClick) {
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'link-btn';
    button.textContent = label;
    button.addEventListener('click', onClick);
    return button;
  }

  function renderMessages(scrollToBottom = true) {
    const box = $('messages');
    const beforeTop = box.scrollTop;
    const beforeHeight = box.scrollHeight;
    const nearBottom = beforeHeight - beforeTop - box.clientHeight < 60;
    box.replaceChildren();

    if (messagesHasMore) {
      const older = document.createElement('button');
      older.type = 'button';
      older.className = 'secondary small load-older';
      older.textContent = 'Load older messages';
      older.addEventListener('click', () => {
        loadOlder().catch((error) => setError('chat-error', error.message));
      });
      box.append(older);
    }

    const group = Boolean(activeConversation && activeConversation.type === 'GROUP');
    for (const message of activeMessages) {
      const mine = Boolean(me && message.senderId === me.id);
      const deleted = Boolean(message.deletedAt);
      const bubble = document.createElement('div');
      bubble.className = `bubble${mine ? ' mine' : ''}${deleted ? ' deleted' : ''}`;

      if (group && !mine && !deleted) {
        const sender = document.createElement('span');
        sender.className = 'bubble-sender';
        sender.textContent = senderName(message.senderId);
        bubble.append(sender);
      }

      const text = document.createElement('span');
      text.className = 'bubble-text';
      text.textContent = deleted
        ? 'Message deleted'
        : message.body || (message.attachment ? message.attachment.fileName : '');
      if (text.textContent) bubble.append(text);

      const meta = document.createElement('span');
      meta.className = 'meta';
      const edited = message.editedAt && !deleted ? 'edited · ' : '';
      meta.textContent = `${edited}${formatTime(message.createdAt)}`;
      bubble.append(meta);

      if (!deleted) {
        const actions = document.createElement('div');
        actions.className = 'bubble-actions';
        if (mine) {
          actions.append(actionButton('Edit', () => startEdit(message)));
          actions.append(actionButton('Delete', () => deleteMessage(message)));
        } else {
          const who = group ? senderName(message.senderId) : conversationTitle(activeConversation);
          actions.append(
            actionButton('Report', () =>
              openReportDialog({
                messageId: message.id,
                conversationId: activeConversation.id,
                label: `Message from ${who}`,
              }),
            ),
          );
        }
        bubble.append(actions);
      }
      box.append(bubble);
    }

    if (scrollToBottom || nearBottom) {
      box.scrollTop = box.scrollHeight;
    } else if (box.scrollHeight !== beforeHeight) {
      box.scrollTop = beforeTop + (box.scrollHeight - beforeHeight);
    }
  }

  function startEdit(message) {
    if (message.deletedAt) return;
    editingMessageId = message.id;
    $('send-input').value = message.body || '';
    $('send-button').textContent = 'Save';
    $('edit-bar').classList.remove('hidden');
    $('send-input').focus();
  }

  function clearEdit() {
    editingMessageId = null;
    $('send-button').textContent = 'Send';
    $('edit-bar').classList.add('hidden');
  }

  async function deleteMessage(message) {
    if (!activeConversation) return;
    if (!window.confirm('Delete this message?')) return;
    setError('chat-error', '');
    try {
      await api('DELETE', `conversations/${activeConversation.id}/messages/${message.id}`);
      await loadLatest();
      await loadConversations();
    } catch (error) {
      setError('chat-error', error.message);
    }
  }

  // --- Groups -------------------------------------------------------------

  async function loadMembers() {
    if (!activeConversation || activeConversation.type !== 'GROUP') return;
    members = await api('GET', `conversations/${activeConversation.id}/members`);
    renderGroupPanel();
  }

  function renderGroupPanel() {
    const list = $('group-members');
    list.replaceChildren();
    if (!activeConversation || !me) return;
    const myRole = activeConversation.myRole;
    for (const member of members) {
      const li = document.createElement('li');
      li.className = 'list-row';
      const label = document.createElement('span');
      label.textContent = `${member.displayName || member.username} (@${member.username}) · ${member.role.toLowerCase()}`;
      li.append(label);
      const canRemove =
        member.userId !== me.id &&
        (myRole === 'OWNER' || (myRole === 'ADMIN' && member.role === 'MEMBER'));
      if (canRemove) {
        li.append(
          actionButton('Remove', async () => {
            setError('group-error', '');
            try {
              await api(
                'DELETE',
                `conversations/${activeConversation.id}/members/${member.userId}`,
              );
              await loadMembers();
              await loadConversations();
            } catch (error) {
              setError('group-error', error.message);
            }
          }),
        );
      }
      list.append(li);
    }
    $('leave-group').classList.toggle('hidden', myRole === 'OWNER');
  }

  async function leaveGroup() {
    if (!activeConversation || !me) return;
    if (!window.confirm('Leave this group?')) return;
    setError('group-error', '');
    try {
      await api('DELETE', `conversations/${activeConversation.id}/members/${me.id}`);
      leaveChat();
      showView('chats');
      await loadConversations();
    } catch (error) {
      setError('group-error', error.message);
    }
  }

  // --- Contacts -----------------------------------------------------------

  async function loadContacts() {
    setError('contacts-error', '');
    try {
      const contacts = await api('GET', 'contacts');
      renderContacts(Array.isArray(contacts) ? contacts : []);
    } catch (error) {
      setError('contacts-error', error.message);
    }
  }

  function renderContacts(contacts) {
    const list = $('contact-list');
    list.replaceChildren();
    $('contacts-empty').classList.toggle('hidden', contacts.length > 0);
    for (const contact of contacts) {
      const li = document.createElement('li');
      li.className = 'list-row';
      const label = document.createElement('span');
      label.textContent = `${contact.displayName || contact.username} (@${contact.username})`;
      const buttons = document.createElement('span');
      buttons.className = 'row';
      const chat = document.createElement('button');
      chat.type = 'button';
      chat.className = 'primary small';
      chat.textContent = 'Chat';
      chat.addEventListener('click', async () => {
        setError('contacts-error', '');
        try {
          const conversation = await api('POST', 'conversations', { username: contact.username });
          await loadConversations();
          await openConversation(conversation.id);
        } catch (error) {
          setError('contacts-error', error.message);
        }
      });
      const remove = actionButton('Remove', async () => {
        setError('contacts-error', '');
        try {
          await api('DELETE', `contacts/${contact.userId}`);
          await loadContacts();
        } catch (error) {
          setError('contacts-error', error.message);
        }
      });
      buttons.append(chat, remove);
      li.append(label, buttons);
      list.append(li);
    }
  }

  // --- Profile and studio -------------------------------------------------

  function fillSelect(select, values, current, labels = {}) {
    select.replaceChildren();
    for (const value of values) {
      const option = document.createElement('option');
      option.value = value;
      option.textContent = labels[value] || wordLabel(value);
      select.append(option);
    }
    if (current !== undefined && current !== null && values.includes(current)) select.value = current;
  }

  function readAvatarForm() {
    return {
      background: $('avatar-background').value,
      body: $('avatar-body').value,
      eyes: $('avatar-eyes').value,
      accessory: $('avatar-accessory').value,
    };
  }

  function readPetForm() {
    const species = $('pet-species').value;
    if (!species) return null;
    return {
      species,
      color: $('pet-color').value,
      accessory: $('pet-accessory').value,
      name: $('pet-name').value.trim(),
    };
  }

  function updateStudioPreviews() {
    $('avatar-preview').innerHTML = avatarSvg(readAvatarForm(), 96);
    const pet = readPetForm();
    $('pet-preview').innerHTML = pet
      ? petSvg(pet, 90)
      : '<span class="muted">No pet</span>';
  }

  function fillProfileForm() {
    if (!me) return;
    const profile = me.profile || {};
    $('profile-account').textContent = `Signed in as @${me.username} · ${me.email}`;
    $('profile-name').value = profile.displayName || '';
    $('profile-bio').value = profile.bio || '';

    const avatar = normalizeAvatar(profile.avatarConfig);
    fillSelect($('avatar-background'), AVATAR_OPTIONS.background, avatar.background);
    fillSelect($('avatar-body'), AVATAR_OPTIONS.body, avatar.body);
    fillSelect($('avatar-eyes'), AVATAR_OPTIONS.eyes, avatar.eyes);
    fillSelect($('avatar-accessory'), AVATAR_OPTIONS.accessory, avatar.accessory);

    const pet = normalizePet(profile.pet);
    fillSelect($('pet-species'), ['', ...PET_OPTIONS.species], pet ? pet.species : '', {
      '': 'No pet',
    });
    fillSelect($('pet-color'), PET_OPTIONS.color, pet ? pet.color : DEFAULT_PET.color);
    fillSelect($('pet-accessory'), PET_OPTIONS.accessory, pet ? pet.accessory : DEFAULT_PET.accessory);
    $('pet-name').value = pet ? pet.name : '';
    $('pet-name').disabled = !pet;

    updateStudioPreviews();
    $('notify-push').checked = notifications.pushEnabled === true;
    $('notify-preview').checked = notifications.previewEnabled === true;
    $('notify-stealth').checked = notifications.stealthEnabled === true;
    setError('profile-error', '');
    setError('notify-error', '');
    $('profile-saved').textContent = '';
  }

  async function saveProfile(event) {
    event.preventDefault();
    setError('profile-error', '');
    $('profile-saved').textContent = '';
    const displayName = $('profile-name').value.trim();
    if (!displayName) {
      setError('profile-error', 'Display name is required.');
      return;
    }
    const pet = readPetForm();
    if (pet && !pet.name) {
      setError('profile-error', 'Give your pet a name (1-20 characters).');
      return;
    }
    const bio = $('profile-bio').value.trim();
    try {
      me = await api('PATCH', 'users/me', {
        displayName,
        bio: bio || null,
        avatarConfig: readAvatarForm(),
        pet,
      });
      renderMe();
      const savedPet = me.profile && me.profile.pet;
      $('pet-name').value = savedPet ? savedPet.name : '';
      $('profile-saved').textContent = 'Profile saved.';
    } catch (error) {
      setError('profile-error', error.message);
    }
  }

  function bindNotificationToggle(id, field) {
    $(id).addEventListener('change', async () => {
      const checkbox = $(id);
      setError('notify-error', '');
      try {
        notifications = await api('PATCH', 'users/me/notifications', { [field]: checkbox.checked });
        checkbox.checked = notifications[field] === true;
      } catch (error) {
        checkbox.checked = notifications[field] === true;
        setError('notify-error', error.message);
      }
    });
  }

  // --- Reports and appeals ------------------------------------------------

  async function loadSafety() {
    setError('safety-error', '');
    try {
      const [reports, appeals] = await Promise.all([
        api('GET', 'reports/me'),
        api('GET', 'appeals/me'),
      ]);
      safetyReports = Array.isArray(reports) ? reports : [];
      safetyAppeals = Array.isArray(appeals) ? appeals : [];
      renderSafety();
    } catch (error) {
      setError('safety-error', error.message);
    }
  }

  function renderSafety() {
    const openAppeals = new Set(
      safetyAppeals.filter((a) => a.status === 'OPEN').map((a) => a.reportId),
    );

    const reportList = $('report-list');
    reportList.replaceChildren();
    $('reports-empty').classList.toggle('hidden', safetyReports.length > 0);
    for (const report of safetyReports) {
      const li = document.createElement('li');
      li.className = 'card item';
      const title = document.createElement('strong');
      title.textContent = `${report.reportedDisplayName || report.reportedUsername} (@${report.reportedUsername})`;
      const meta = document.createElement('span');
      meta.className = 'muted';
      meta.textContent = `${reportReasonLabel(report.reason)} · ${statusLabel(report.status)} · you are the ${report.role.toLowerCase()}`;
      li.append(title, meta);
      if (report.details) {
        const details = document.createElement('span');
        details.textContent = `Details: ${report.details}`;
        li.append(details);
      }
      if (report.resolutionNote) {
        const note = document.createElement('span');
        note.className = 'muted';
        note.textContent = `Moderator note: ${report.resolutionNote}`;
        li.append(note);
      }
      const time = document.createElement('span');
      time.className = 'muted small-note';
      time.textContent = formatDateTime(report.createdAt);
      li.append(time);
      if (report.status !== 'OPEN' && !openAppeals.has(report.id)) {
        li.append(
          actionButton('Appeal this decision', () => {
            const select = $('appeal-report');
            if (select.value !== report.id) select.value = report.id;
            $('appeal-text').focus();
            $('appeal-form').scrollIntoView({ behavior: 'smooth', block: 'center' });
          }),
        );
      }
      reportList.append(li);
    }

    // Appeal form: only decided reports without an open appeal.
    const decided = safetyReports.filter(
      (report) => report.status !== 'OPEN' && !openAppeals.has(report.id),
    );
    const select = $('appeal-report');
    select.replaceChildren();
    if (decided.length === 0) {
      const option = document.createElement('option');
      option.value = '';
      option.textContent = 'No decided reports to appeal';
      select.append(option);
      select.disabled = true;
      $('appeal-submit').disabled = true;
    } else {
      for (const report of decided) {
        const option = document.createElement('option');
        option.value = report.id;
        option.textContent = `@${report.reportedUsername} — ${reportReasonLabel(report.reason)} (${statusLabel(report.status).toLowerCase()})`;
        select.append(option);
      }
      select.disabled = false;
      $('appeal-submit').disabled = false;
    }

    const appealList = $('appeal-list');
    appealList.replaceChildren();
    $('appeals-empty').classList.toggle('hidden', safetyAppeals.length > 0);
    for (const appeal of safetyAppeals) {
      const li = document.createElement('li');
      li.className = 'card item';
      const text = document.createElement('span');
      text.textContent = appeal.text;
      const meta = document.createElement('span');
      meta.className = 'muted';
      meta.textContent = `${statusLabel(appeal.status)} · ${formatDateTime(appeal.createdAt)}`;
      li.append(text, meta);
      if (appeal.resolutionNote) {
        const note = document.createElement('span');
        note.className = 'muted';
        note.textContent = `Moderator note: ${appeal.resolutionNote}`;
        li.append(note);
      }
      appealList.append(li);
    }
  }

  // --- Report dialog ------------------------------------------------------

  function openReportDialog(target) {
    reportTarget = target;
    $('report-title').textContent = target.messageId ? 'Report message' : 'Report user';
    $('report-target').textContent = target.label || '';
    $('report-reason').value = 'SPAM';
    $('report-details').value = '';
    setError('report-error', '');
    const dialog = $('report-dialog');
    if (typeof dialog.showModal === 'function') {
      if (!dialog.open) dialog.showModal();
    } else {
      dialog.setAttribute('open', '');
    }
  }

  function closeReportDialog() {
    const dialog = $('report-dialog');
    if (typeof dialog.close === 'function') dialog.close();
    else dialog.removeAttribute('open');
    reportTarget = null;
  }

  async function submitReport(event) {
    event.preventDefault();
    if (!reportTarget) return;
    setError('report-error', '');
    const body = { reason: $('report-reason').value };
    const details = $('report-details').value.trim();
    if (details) body.details = details;
    if (reportTarget.messageId) {
      body.messageId = reportTarget.messageId;
      body.conversationId = reportTarget.conversationId;
    } else {
      body.reportedUserId = reportTarget.userId;
    }
    const button = $('report-submit');
    button.disabled = true;
    try {
      await api('POST', 'reports', body);
      closeReportDialog();
      showToast('Report sent. Thank you.');
      if (currentView === 'safety') await loadSafety();
    } catch (error) {
      setError('report-error', error.message);
    } finally {
      button.disabled = false;
    }
  }

  async function searchUsers(event) {
    event.preventDefault();
    setError('safety-error', '');
    const query = $('user-search-input').value.trim().toLowerCase();
    const list = $('user-search-results');
    list.replaceChildren();
    try {
      const users = await api('GET', `users/search?q=${encodeURIComponent(query)}`);
      if (!users.length) {
        const li = document.createElement('li');
        li.className = 'muted';
        li.textContent = 'No users found.';
        list.append(li);
        return;
      }
      for (const user of users) {
        const li = document.createElement('li');
        li.className = 'list-row';
        const label = document.createElement('span');
        label.textContent = `${user.displayName || user.username} (@${user.username})`;
        const report = document.createElement('button');
        report.type = 'button';
        report.className = 'secondary small';
        report.textContent = 'Report';
        report.addEventListener('click', () =>
          openReportDialog({ userId: user.id, label: `@${user.username}` }),
        );
        li.append(label, report);
        list.append(li);
      }
    } catch (error) {
      setError('safety-error', error.message);
    }
  }

  // --- Emergency SOS ------------------------------------------------------

  async function loadSos() {
    setError('sos-contacts-error', '');
    try {
      const contacts = await api('GET', 'sos/contacts');
      renderSosContacts(Array.isArray(contacts) ? contacts : []);
    } catch (error) {
      setError('sos-contacts-error', error.message);
    }
  }

  function renderSosContacts(contacts) {
    const list = $('sos-contact-list');
    list.replaceChildren();
    $('sos-empty').classList.toggle('hidden', contacts.length > 0);
    for (const contact of contacts) {
      const li = document.createElement('li');
      li.className = 'list-row';
      const label = document.createElement('span');
      label.textContent = `${contact.name} · ${contact.phone}`;
      const remove = actionButton('Remove', async () => {
        remove.disabled = true;
        setError('sos-contacts-error', '');
        try {
          await api('DELETE', `sos/contacts/${contact.id}`);
          await loadSos();
        } catch (error) {
          remove.disabled = false;
          setError('sos-contacts-error', error.message);
        }
      });
      li.append(label, remove);
      list.append(li);
    }
  }

  function readLocation() {
    return new Promise((resolve) => {
      if (!('geolocation' in navigator)) {
        resolve(null);
        return;
      }
      let done = false;
      const finish = (value) => {
        if (!done) {
          done = true;
          resolve(value);
        }
      };
      try {
        navigator.geolocation.getCurrentPosition(
          (position) =>
            finish({ latitude: position.coords.latitude, longitude: position.coords.longitude }),
          () => finish(null),
          { timeout: 8000, maximumAge: 60000 },
        );
      } catch {
        finish(null);
      }
    });
  }

  async function sendSos() {
    setError('sos-error', '');
    $('sos-result').textContent = '';
    if (!window.confirm('Send the SOS alert to your emergency contacts now?')) return;
    const button = $('sos-send');
    button.disabled = true;
    try {
      const body = {};
      const message = $('sos-message').value.trim();
      if (message) body.message = message;
      if ($('sos-location').checked) {
        const coords = await readLocation();
        if (coords) {
          body.latitude = coords.latitude;
          body.longitude = coords.longitude;
        }
      }
      const result = await api('POST', 'sos/trigger', body);
      $('sos-result').textContent =
        result.totalContacts === 0
          ? 'SOS sent, but you have no emergency contacts.'
          : `SOS sent. ${result.contactsNotified} of ${result.totalContacts} contacts were notified.`;
    } catch (error) {
      setError('sos-error', error.message);
    } finally {
      button.disabled = false;
    }
  }

  // --- Event wiring -------------------------------------------------------

  $('tab-login').addEventListener('click', () => {
    $('tab-login').classList.add('active');
    $('tab-login').setAttribute('aria-selected', 'true');
    $('tab-register').classList.remove('active');
    $('tab-register').setAttribute('aria-selected', 'false');
    $('login-form').classList.remove('hidden');
    $('register-form').classList.add('hidden');
    setError('auth-error', '');
  });
  $('tab-register').addEventListener('click', () => {
    $('tab-register').classList.add('active');
    $('tab-register').setAttribute('aria-selected', 'true');
    $('tab-login').classList.remove('active');
    $('tab-login').setAttribute('aria-selected', 'false');
    $('register-form').classList.remove('hidden');
    $('login-form').classList.add('hidden');
    setError('auth-error', '');
  });

  $('login-form').addEventListener('submit', async (event) => {
    event.preventDefault();
    setError('auth-error', '');
    const button = event.submitter;
    if (button) button.disabled = true;
    try {
      const identifier = $('login-identifier').value.trim().toLowerCase();
      const password = $('login-password').value;
      const result = await rawRequest('POST', 'auth/login', {
        identifier,
        password,
        device: { name: 'NEMOTEX web', platform: 'WEB' },
      });
      saveSession(result.tokens);
      $('login-password').value = '';
      await enterApp();
    } catch (error) {
      setError('auth-error', error.message);
    } finally {
      if (button) button.disabled = false;
    }
  });

  $('register-form').addEventListener('submit', async (event) => {
    event.preventDefault();
    setError('auth-error', '');
    const button = event.submitter;
    if (button) button.disabled = true;
    try {
      const result = await rawRequest('POST', 'auth/register', {
        email: $('register-email').value.trim().toLowerCase(),
        username: $('register-username').value.trim().toLowerCase(),
        displayName: $('register-display').value.trim(),
        password: $('register-password').value,
        device: { name: 'NEMOTEX web', platform: 'WEB' },
      });
      saveSession(result.tokens);
      $('register-password').value = '';
      await enterApp();
    } catch (error) {
      setError('auth-error', error.message);
    } finally {
      if (button) button.disabled = false;
    }
  });

  $('sign-out').addEventListener('click', signOut);

  document.querySelectorAll('.nav-btn').forEach((btn) => {
    btn.addEventListener('click', async () => {
      const view = btn.dataset.view;
      if (currentView === 'chat') leaveChat();
      showView(view);
      if (view === 'chats') await loadConversations();
    });
  });

  $('new-group-toggle').addEventListener('click', () => {
    $('new-group-form').classList.toggle('hidden');
  });

  $('new-chat-form').addEventListener('submit', async (event) => {
    event.preventDefault();
    setError('chats-error', '');
    const input = $('new-chat-username');
    const username = input.value.trim().toLowerCase();
    if (!username) return;
    try {
      const conversation = await api('POST', 'conversations', { username });
      input.value = '';
      await loadConversations();
      await openConversation(conversation.id);
    } catch (error) {
      setError('chats-error', error.message);
    }
  });

  $('new-group-form').addEventListener('submit', async (event) => {
    event.preventDefault();
    setError('chats-error', '');
    const title = $('group-title').value.trim();
    const description = $('group-description').value.trim();
    const memberUsernames = parseUsernames($('group-members').value);
    if (!title) {
      setError('chats-error', 'Group name is required.');
      return;
    }
    if (memberUsernames.length === 0) {
      setError('chats-error', 'Add at least one member username.');
      return;
    }
    const button = event.submitter;
    if (button) button.disabled = true;
    try {
      const body = { title, memberUsernames };
      if (description) body.description = description;
      const conversation = await api('POST', 'conversations/groups', body);
      $('new-group-form').reset();
      $('new-group-form').classList.add('hidden');
      await loadConversations();
      await openConversation(conversation.id);
    } catch (error) {
      setError('chats-error', error.message);
    } finally {
      if (button) button.disabled = false;
    }
  });

  $('chat-back').addEventListener('click', async () => {
    leaveChat();
    showView('chats');
    await loadConversations();
  });

  $('group-toggle').addEventListener('click', () => {
    const panel = $('group-panel');
    const opening = panel.classList.contains('hidden');
    panel.classList.toggle('hidden', !opening);
    $('group-toggle').setAttribute('aria-expanded', opening ? 'true' : 'false');
  });

  $('add-member-form').addEventListener('submit', async (event) => {
    event.preventDefault();
    if (!activeConversation) return;
    setError('group-error', '');
    const input = $('add-member-username');
    const username = input.value.trim().toLowerCase();
    if (!username) return;
    try {
      await api('POST', `conversations/${activeConversation.id}/members`, { username });
      input.value = '';
      await loadMembers();
      await loadConversations();
    } catch (error) {
      setError('group-error', error.message);
    }
  });

  $('leave-group').addEventListener('click', leaveGroup);

  $('edit-cancel').addEventListener('click', () => {
    clearEdit();
    $('send-input').value = '';
  });

  $('send-form').addEventListener('submit', async (event) => {
    event.preventDefault();
    const input = $('send-input');
    const text = input.value;
    if (!activeConversation || !text.trim()) return;
    const button = $('send-button');
    button.disabled = true;
    setError('chat-error', '');
    try {
      if (editingMessageId) {
        await api('PATCH', `conversations/${activeConversation.id}/messages/${editingMessageId}`, {
          body: text.trim(),
        });
        clearEdit();
      } else {
        await api('POST', `conversations/${activeConversation.id}/messages`, {
          clientMessageId: makeId(),
          body: text.trim(),
        });
      }
      input.value = '';
      await loadLatest();
      await loadConversations();
    } catch (error) {
      setError('chat-error', error.message);
    } finally {
      button.disabled = false;
    }
  });

  $('add-contact-form').addEventListener('submit', async (event) => {
    event.preventDefault();
    setError('contacts-error', '');
    const input = $('add-contact-username');
    const username = input.value.trim().toLowerCase();
    if (!username) return;
    try {
      await api('POST', 'contacts', { username });
      input.value = '';
      await loadContacts();
    } catch (error) {
      setError('contacts-error', error.message);
    }
  });

  $('profile-form').addEventListener('submit', saveProfile);
  for (const id of [
    'avatar-background',
    'avatar-body',
    'avatar-eyes',
    'avatar-accessory',
    'pet-species',
    'pet-color',
    'pet-accessory',
  ]) {
    $(id).addEventListener('change', () => {
      if (id === 'pet-species') $('pet-name').disabled = !$('pet-species').value;
      updateStudioPreviews();
    });
  }
  $('pet-name').addEventListener('input', updateStudioPreviews);
  bindNotificationToggle('notify-push', 'pushEnabled');
  bindNotificationToggle('notify-preview', 'previewEnabled');
  bindNotificationToggle('notify-stealth', 'stealthEnabled');

  $('appeal-form').addEventListener('submit', async (event) => {
    event.preventDefault();
    setError('safety-error', '');
    const reportId = $('appeal-report').value;
    const text = $('appeal-text').value.trim();
    if (!reportId) return;
    if (text.length < 10) {
      setError('safety-error', 'Appeal text must have at least 10 characters.');
      return;
    }
    try {
      await api('POST', 'appeals', { reportId, text });
      $('appeal-text').value = '';
      await loadSafety();
      showToast('Appeal sent.');
    } catch (error) {
      setError('safety-error', error.message);
    }
  });

  $('user-search-form').addEventListener('submit', searchUsers);
  $('report-form').addEventListener('submit', submitReport);
  $('report-cancel').addEventListener('click', closeReportDialog);
  $('report-dialog').addEventListener('close', () => {
    reportTarget = null;
  });

  $('add-sos-contact-form').addEventListener('submit', async (event) => {
    event.preventDefault();
    setError('sos-contacts-error', '');
    const name = $('sos-contact-name').value.trim();
    const phone = $('sos-contact-phone').value.trim();
    if (!name || !phone) return;
    try {
      await api('POST', 'sos/contacts', { name, phone });
      $('sos-contact-name').value = '';
      $('sos-contact-phone').value = '';
      await loadSos();
    } catch (error) {
      setError('sos-contacts-error', error.message);
    }
  });

  $('sos-send').addEventListener('click', sendSos);

  // Restore a saved session on load.
  if (session) {
    enterApp();
  } else {
    showAuth();
  }

  // Optional service worker so the shell opens as an installed desktop app.
  if ('serviceWorker' in navigator) {
    navigator.serviceWorker.register('/sw.js').catch(() => undefined);
  }
}

if (typeof document !== 'undefined') {
  init();
}
