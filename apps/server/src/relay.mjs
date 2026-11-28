import {randomInt, randomUUID} from 'node:crypto';
import {performance} from 'node:perf_hooks';
import QRCode from 'qrcode';
import {WebSocket, WebSocketServer} from 'ws';

const SESSION_MS = 10 * 60_000;
const SHOT_TIMEOUT_MS = 4_000;
const READY_TIMEOUT_MS = 3_000;
const COOL_DOWN_MS = 600;

export function attachRelay(server) {
  const relay = new WebSocketServer({noServer: true, maxPayload: 64 * 1024});
  const invites = new Map();
  const sessions = new Set();

  function send(socket, message) {
    if (socket?.readyState === WebSocket.OPEN) socket.send(JSON.stringify(message));
  }

  function end(session) {
    if (!sessions.delete(session)) return;
    invites.delete(session.code);
    clearTimeout(session.expiry);
    clearTimeout(session.pending?.timeout);
    for (const socket of [session.owner, session.remote]) {
      send(socket, {type: 'ended'});
      socket?.close(1000, 'Session ended');
    }
  }

  function state(session, value) {
    session.state = value;
    send(session.remote, {type: 'state', state: value});
  }

  function previewMessage(session, message, fromBrowser) {
    if (!['opening', 'ready', 'busy'].includes(session.state)) return;
    const target = fromBrowser ? session.owner : session.remote;
    const {type, sdp, candidate, mid, index, status} = message;
    if (type === (fromBrowser ? 'answer' : 'offer') &&
      typeof sdp === 'string' && sdp.length > 0 && sdp.length <= 48_000) {
      send(target, {type, sdp});
    } else if (type === 'ice' && typeof candidate === 'string' &&
      candidate.length > 0 && candidate.length <= 4_000 && typeof mid === 'string' &&
      mid.length <= 64 && Number.isInteger(index) && index >= 0 && index <= 8) {
      send(target, {type, candidate, mid, index});
    } else if (type === 'previewState' && (fromBrowser ? status === 'unavailable'
      : ['off', 'starting', 'unavailable', 'stopped'].includes(status))) {
      send(target, {type, status});
    }
  }

  function ownerMessage(session, message) {
    if (message.type === 'approve' && session.state === 'approval') {
      state(session, 'opening');
    }
    if (message.type === 'ready' && ['opening', 'ready', 'busy'].includes(session.state) &&
      typeof message.lease === 'string' && /^[a-f0-9-]{36}$/.test(message.lease)) {
      session.lease = message.lease;
      session.lastReady = performance.now();
      if (session.state === 'opening') state(session, 'ready');
    }
    const pending = session.pending;
    if (!pending || pending.id !== message.id) return;
    if (message.type === 'countdown' &&
      Number.isInteger(message.seconds) && message.seconds >= 0 &&
      message.seconds < pending.nextCountdown) {
      pending.nextCountdown = message.seconds;
      send(session.remote, {type: 'countdown', seconds: message.seconds});
    }
    if (message.type === 'result' &&
      typeof message.result === 'string' && /^[A-Z_]{1,40}$/.test(message.result)) {
      clearTimeout(pending.timeout);
      session.pending = null;
      session.nextShot = performance.now() + COOL_DOWN_MS;
      state(session, 'ready');
      send(session.remote, {type: 'result', result: message.result});
    }
  }

  function remoteMessage(session, message) {
    if (message.type !== 'takePhoto' || session.state !== 'ready') return;
    const delaySeconds = message.delaySeconds ?? 0;
    if (delaySeconds !== 0 && delaySeconds !== 3) return;
    const now = performance.now();
    if (now < session.nextShot) {
      send(session.remote, {type: 'result', result: 'TRY_AGAIN'});
      return;
    }
    if (now - session.lastReady > READY_TIMEOUT_MS) {
      end(session);
      return;
    }
    const id = randomUUID();
    const timeout = setTimeout(() => {
      send(session.remote, {type: 'result', result: 'ACTION_UNCONFIRMED'});
      end(session);
    }, SHOT_TIMEOUT_MS + delaySeconds * 1_000);
    session.pending = {id, timeout, nextCountdown: delaySeconds ? delaySeconds + 1 : 0};
    state(session, 'busy');
    send(session.owner, {type: 'takePhoto', id, lease: session.lease, delaySeconds});
  }

  server.on('upgrade', (request, socket, head) => {
    const host = request.headers.host;
    const origin = request.headers.origin;
    if (request.url !== '/socket' || !host || relay.clients.size >= 32 ||
      (origin !== undefined && origin !== `http://${host}`)) {
      socket.end('HTTP/1.1 403 Forbidden\r\nConnection: close\r\n\r\n');
      return;
    }
    relay.handleUpgrade(request, socket, head, connection => {
      relay.emit('connection', connection, {host, browser: origin !== undefined});
    });
  });

  relay.on('connection', (socket, {host, browser}) => {
    let session;
    let attempts = 0;
    let alive = true;
    const joinTimeout = setTimeout(() => socket.close(), 15_000);
    const heartbeat = setInterval(() => {
      if (!alive) {
        socket.terminate();
        return;
      }
      alive = false;
      socket.ping();
    }, 5_000);
    socket.on('pong', () => { alive = true; });
    socket.on('error', () => socket.terminate());
    socket.on('close', () => {
      clearTimeout(joinTimeout);
      clearInterval(heartbeat);
      if (session) end(session);
    });
    socket.on('message', (raw, isBinary) => {
      let message;
      try { message = isBinary ? null : JSON.parse(raw.toString()); } catch {}
      if (!message || typeof message.type !== 'string') return;

      if (session) {
        if (!sessions.has(session)) return;
        if (message.type === 'end') end(session);
        else if (['offer', 'answer', 'ice', 'previewState'].includes(message.type)) {
          previewMessage(session, message, browser);
        }
        else if (browser) remoteMessage(session, message);
        else ownerMessage(session, message);
        return;
      }

      if (!browser && message.type === 'create') {
        clearTimeout(joinTimeout);
        let code;
        do { code = String(randomInt(100_000, 1_000_000)); } while (invites.has(code));
        const token = randomUUID();
        const invite = `http://${host}/#${token}`;
        session = {
          code, token, owner: socket, remote: null, state: 'waiting', lease: null,
          lastReady: 0, pending: null, nextShot: 0,
          expiry: setTimeout(() => end(session), SESSION_MS),
        };
        invites.set(code, session);
        sessions.add(session);
        QRCode.toDataURL(invite, {margin: 4, width: 320}).then(
          qr => send(socket, {type: 'created', code, invite, qr}),
          () => send(socket, {type: 'created', code, invite, qr: ''}),
        );
      }

      if (browser && message.type === 'join') {
        attempts += 1;
        const match = typeof message.invite === 'string' &&
          (invites.get(message.invite) ?? [...invites.values()].find(entry => entry.token === message.invite));
        if (!match) {
          send(socket, {type: 'rejected'});
          if (attempts >= 5) socket.close(1008, 'Too many attempts');
          return;
        }
        clearTimeout(joinTimeout);
        session = match;
        invites.delete(session.code);
        session.remote = socket;
        state(session, 'approval');
        send(session.owner, {type: 'joined'});
      }
    });
  });

  return {close() {
    for (const session of sessions) end(session);
    for (const socket of relay.clients) socket.terminate();
    relay.close();
  }};
}
