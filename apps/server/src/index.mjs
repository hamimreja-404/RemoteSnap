import {createServer} from 'node:http';
import {existsSync} from 'node:fs';
import {networkInterfaces} from 'node:os';
import {fileURLToPath} from 'node:url';
import express from 'express';
import {attachRelay} from './relay.mjs';
import {advertiseRelay, RELAY_ID} from './discovery.mjs';

const dist = fileURLToPath(new URL('../../web/dist/', import.meta.url));
if (!existsSync(new URL('../../web/dist/index.html', import.meta.url))) {
  throw new Error('Run npm run build:remote before starting RemoteSnap.');
}

const app = express();
app.disable('x-powered-by');
app.get('/health', (_request, response) => response.json({ok: true, service: RELAY_ID}));
app.use(express.static(dist));
const server = createServer(app);
const relay = attachRelay(server);
const port = Number(process.env.CAMERA_REMOTE_PORT ?? 8787);
const host = process.env.CAMERA_REMOTE_HOST ?? '0.0.0.0';
let stopDiscovery;

server.listen(port, host, () => {
  const boundPort = server.address().port;
  stopDiscovery = advertiseRelay(host, boundPort);
  const addresses = host === '0.0.0.0'
    ? Object.values(networkInterfaces()).flat().filter(entry => entry?.family === 'IPv4' && !entry.internal)
      .map(entry => entry.address)
    : [host];
  for (const address of addresses) console.log(`RemoteSnap: http://${address}:${boundPort}`);
});

for (const signal of ['SIGINT', 'SIGTERM']) {
  process.once(signal, () => { stopDiscovery?.(); relay.close(); server.close(); });
}
