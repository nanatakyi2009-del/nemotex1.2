// NEMOTEX web client (Phase 11).
// A small single-page app over the /v1 REST API. It also runs as an
// installable web app (PWA) on desktop and mobile browsers.
// Pure helpers are exported at the top so `node --test` can check them.

const STORAGE_KEY = 'nemotex.session';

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

/** Turns an API error body into one readable line. */
export function errorMessageFrom(body, status) {
  if (typeof body === 'string' && body.trim()) return body;
  if (body && typeof body.message === 'string') return body.message;
  if (body && Array.isArray(body.message)) return body.message.join('; ');
  return `Request failed (${status})`;
}

/** Builds the WebSocket URL. The browser client uses REST polling instead. */
export function apiUrl(path) {
  return `/v1/${String(path).replace(/^\/+/, '')}`;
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
  let pollTimer = null;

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

  function show(id) {
    ['view-auth', 'view-chats', 'view-chat'].forEach((viewId) => {
      $(viewId).classList.toggle('hidden', viewId !== id);
    });
  }

  function showAuth() {
    stopPolling();
    me = null;
    activeConversation = null;
    $('who').textContent = '';
    show('view-auth');
  }

  function setError(id, text) {
    $(id).textContent = text || '';
  }

  async function enterApp() {
    try {
      me = await api('GET', 'users/me');
    } catch (error) {
      setError('auth-error', error.message);
      return;
    }
    $('who').textContent = me.profile?.displayName || me.username || '';
    show('view-chats');
    await loadConversations();
  }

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
      button.addEventListener('click', () => openConversation(conversation.id));
      item.append(button);
      list.append(item);
    }
  }

  function startPolling() {
    stopPolling();
    pollTimer = setInterval(async () => {
      if (!session) return;
      if (activeConversation) {
        await refreshActiveChat().catch(() => undefined);
      }
      await loadConversations().catch(() => undefined);
    }, 5000);
  }

  function stopPolling() {
    if (pollTimer) clearInterval(pollTimer);
    pollTimer = null;
  }

  async function openConversation(conversationId) {
    activeConversation = conversations.find((c) => c.id === conversationId) || null;
    activeMessages = [];
    $('chat-title').textContent = conversationTitle(activeConversation);
    setError('chat-error', '');
    show('view-chat');
    await refreshActiveChat().catch((error) => setError('chat-error', error.message));
    $('send-input').focus();
    startPolling();
  }

  async function refreshActiveChat() {
    if (!activeConversation) return;
    const conversation = await api('GET', `conversations/${activeConversation.id}`);
    activeConversation = conversation;
    $('chat-title').textContent = conversationTitle(conversation);
    const page = await api('GET', `conversations/${conversation.id}/messages?limit=50`);
    activeMessages = page.messages || [];
    renderMessages();
    if (conversation.lastMessage && conversation.lastMessage.seq) {
      await api('POST', `conversations/${conversation.id}/read`, {
        upToSeq: conversation.lastMessage.seq,
      }).catch(() => undefined);
    }
  }

  function renderMessages() {
    const box = $('messages');
    box.replaceChildren();
    for (const message of activeMessages) {
      const bubble = document.createElement('div');
      const mine = me && message.senderId === me.id;
      bubble.className = `bubble${mine ? ' mine' : ''}${message.deletedAt ? ' deleted' : ''}`;
      bubble.textContent = message.deletedAt
        ? 'Message deleted'
        : message.body || (message.attachment ? message.attachment.fileName : '');
      const meta = document.createElement('span');
      meta.className = 'meta';
      meta.textContent = `${message.editedAt && !message.deletedAt ? 'edited · ' : ''}${formatTime(message.createdAt)}`;
      bubble.append(meta);
      box.append(bubble);
    }
    box.scrollTop = box.scrollHeight;
  }

  async function sendMessage(text) {
    if (!activeConversation || !text.trim()) return;
    const clientMessageId = crypto.randomUUID
      ? crypto.randomUUID()
      : `c-${Date.now()}-${Math.random().toString(36).slice(2)}`;
    await api('POST', `conversations/${activeConversation.id}/messages`, {
      clientMessageId,
      body: text.trim(),
    });
    await refreshActiveChat();
    await loadConversations();
  }

  // --- Event wiring -------------------------------------------------------
  $('tab-login').addEventListener('click', () => {
    $('tab-login').classList.add('active');
    $('tab-register').classList.remove('active');
    $('login-form').classList.remove('hidden');
    $('register-form').classList.add('hidden');
    setError('auth-error', '');
  });
  $('tab-register').addEventListener('click', () => {
    $('tab-register').classList.add('active');
    $('tab-login').classList.remove('active');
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

  $('sign-out').addEventListener('click', async () => {
    try {
      await api('POST', 'auth/logout');
    } catch {
      // Sign-out must work offline.
    }
    saveSession(null);
    showAuth();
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

  $('chat-back').addEventListener('click', async () => {
    stopPolling();
    activeConversation = null;
    show('view-chats');
    await loadConversations();
  });

  $('send-form').addEventListener('submit', async (event) => {
    event.preventDefault();
    const input = $('send-input');
    const text = input.value;
    if (!text.trim()) return;
    const button = event.submitter;
    if (button) button.disabled = true;
    setError('chat-error', '');
    try {
      await sendMessage(text);
      input.value = '';
    } catch (error) {
      setError('chat-error', error.message);
    } finally {
      if (button) button.disabled = false;
    }
  });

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
