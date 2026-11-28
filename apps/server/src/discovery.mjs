import {createSocket} from 'node:dgram';
import {networkInterfaces} from 'node:os';

export const DISCOVERY_PORT = 8788;
export const RELAY_ID = 'camera-remote';

function isPrivate(address) {
  const [first, second] = address.split('.').map(Number);
  return first === 10 || (first === 172 && second >= 16 && second <= 31) ||
    (first === 192 && second === 168) || (first === 169 && second === 254);
}

export function discoveryTargets(host, interfaces = networkInterfaces()) {
  const targets = new Set();
  for (const entry of Object.values(interfaces).flat()) {
    if (entry?.family !== 'IPv4' || entry.internal || !isPrivate(entry.address) ||
      (host !== '0.0.0.0' && host !== entry.address)) continue;
    const mask = entry.netmask.split('.').map(Number);
    if (mask.every(octet => octet === 255)) continue;
    targets.add(entry.address.split('.').map((octet, index) => Number(octet) | (255 ^ mask[index])).join('.'));
  }
  return targets;
}

export function advertiseRelay(host, port) {
  const socket = createSocket('udp4');
  const message = Buffer.from(`${RELAY_ID}/1 ${port}`);
  let timer;
  let stopped = false;
  function announce() {
    for (const target of discoveryTargets(host)) {
      socket.send(message, DISCOVERY_PORT, target, () => {});
    }
  }

  function stop() {
    if (stopped) return;
    stopped = true;
    clearInterval(timer);
    socket.close();
  }

  socket.once('error', error => {
    console.warn(`RemoteSnap discovery unavailable: ${error.code ?? error.message}`);
    stop();
  });
  socket.once('close', () => clearInterval(timer));
  socket.bind(0, host, () => {
    if (stopped) return;
    socket.setBroadcast(true);
    socket.unref();
    announce();
    timer = setInterval(announce, 1_000);
    timer.unref();
  });
  return stop;
}
