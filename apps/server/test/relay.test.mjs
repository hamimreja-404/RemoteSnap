import assert from 'node:assert/strict';
import {createServer} from 'node:http';
import {once} from 'node:events';
import {test} from 'node:test';
import {setTimeout as delay} from 'node:timers/promises';
import {WebSocket} from 'ws';
import {attachRelay} from '../src/relay.mjs';

async function fixture(t) {
  const server = createServer();
  const relay = attachRelay(server);
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  const address = `127.0.0.1:${server.address().port}`;
  t.after(() => {
    relay.close();
    server.close();
  });
  return async (browser = false) => {
    const socket = new WebSocket(`ws://${address}/socket`, browser ? {origin: `http://${address}`} : {});
    const messages = [];
    socket.on('message', data => messages.push(JSON.parse(data.toString())));
    await once(socket, 'open');
    return {
      socket, messages,
      send: message => socket.send(JSON.stringify(message)),
      async waitFor(match) {
        for (let attempt = 0; attempt < 100; attempt++) {
          const message = messages.find(match);
          if (message) return message;
          await delay(10);
        }
        assert.fail(`Missing relay message. Received ${JSON.stringify(messages.map(item => item.type))}`);
      },
    };
  };
}

const type = value => message => message.type === value;
const state = value => message => message.type === 'state' && message.state === value;

test('pairs, requires owner approval, forwards one shot and returns Android result', async t => {
  const connect = await fixture(t);
  const owner = await connect();
  owner.send({type: 'create'});
  const invite = await owner.waitFor(type('created'));
  assert.match(invite.code, /^\d{6}$/);
  assert.match(invite.qr, /^data:image\/png;base64,/);
  const remote = await connect(true);
  remote.send({type: 'join', invite: invite.code});
  await remote.waitFor(state('approval'));
  await owner.waitFor(type('joined'));

  const another = await connect(true);
  another.send({type: 'join', invite: invite.code});
  await another.waitFor(type('rejected'));
  remote.send({type: 'takePhoto'});
  const lease = '7ead31ec-3597-4061-b711-e7841546485c';
  owner.send({type: 'ready', lease});
  await delay(25);
  assert.equal(owner.messages.some(type('takePhoto')), false);
  assert.equal(remote.messages.some(state('ready')), false);

  owner.send({type: 'approve'});
  owner.send({type: 'ready', lease});
  await remote.waitFor(state('ready'));
  remote.send({type: 'takePhoto'});
  remote.send({type: 'takePhoto'});
  const command = await owner.waitFor(type('takePhoto'));
  assert.equal(command.lease, lease);
  assert.equal(command.delaySeconds, 0);
  owner.send({type: 'result', id: command.id, result: 'SHUTTER_PRESSED'});
  const result = await remote.waitFor(type('result'));
  assert.equal(result.result, 'SHUTTER_PRESSED');
  assert.equal(owner.messages.filter(type('takePhoto')).length, 1);

  owner.socket.close();
  await remote.waitFor(type('ended'));
});

test('forwards a three-second shutter command and the matching Android countdown', async t => {
  const connect = await fixture(t);
  const owner = await connect();
  owner.send({type: 'create'});
  const invite = await owner.waitFor(type('created'));
  const remote = await connect(true);
  remote.send({type: 'join', invite: invite.code});
  await owner.waitFor(type('joined'));
  const lease = '7ead31ec-3597-4061-b711-e7841546485c';
  owner.send({type: 'approve'});
  owner.send({type: 'ready', lease});
  await remote.waitFor(state('ready'));
  remote.send({type: 'takePhoto', delaySeconds: 5});
  remote.send({type: 'takePhoto', delaySeconds: 3});
  const command = await owner.waitFor(type('takePhoto'));
  assert.equal(command.delaySeconds, 3);
  assert.equal(command.lease, lease);

  owner.send({type: 'countdown', seconds: 3});
  owner.send({type: 'countdown', id: 'wrong-id', seconds: 1});
  owner.send({type: 'countdown', id: command.id, seconds: 3});
  owner.send({type: 'countdown', id: command.id, seconds: 3});
  owner.send({type: 'countdown', id: command.id, seconds: 2});
  owner.send({type: 'countdown', id: command.id, seconds: 1});
  owner.send({type: 'countdown', id: command.id, seconds: 0});
  owner.send({type: 'result', id: command.id, result: 'SHUTTER_PRESSED'});
  await remote.waitFor(type('result'));
  assert.deepEqual(remote.messages.filter(type('countdown')).map(item => item.seconds), [3, 2, 1, 0]);
  assert.equal(owner.messages.filter(type('takePhoto')).length, 1);

  remote.send({type: 'end'});
  await owner.waitFor(type('ended'));
});

test('accepts the invite token from the QR and ends when the browser leaves', async t => {
  const connect = await fixture(t);
  const owner = await connect();
  owner.send({type: 'create'});
  const invite = await owner.waitFor(type('created'));
  const remote = await connect(true);
  remote.send({type: 'join', invite: new URL(invite.invite).hash.slice(1)});
  await remote.waitFor(state('approval'));
  remote.socket.close();
  await owner.waitFor(type('ended'));
});

test('relays WebRTC video signaling between approved peers only', async t => {
  const connect = await fixture(t);
  const owner = await connect();
  owner.send({type: 'create'});
  const invite = await owner.waitFor(type('created'));
  const remote = await connect(true);
  remote.send({type: 'join', invite: invite.code});
  await remote.waitFor(state('approval'));

  owner.send({type: 'offer', sdp: 'unapproved offer'});
  remote.send({type: 'answer', sdp: 'unapproved answer'});
  await delay(25);
  assert.equal(remote.messages.some(type('offer')), false);
  assert.equal(owner.messages.some(type('answer')), false);

  owner.send({type: 'approve'});
  await remote.waitFor(state('opening'));
  const offer = {type: 'offer', sdp: 'v=0\r\n' + 'a'.repeat(4000)};
  const answer = {type: 'answer', sdp: 'v=0\r\n'};
  const ice = {type: 'ice', candidate: 'candidate:1 1 UDP 2122260223 10.0.0.2 54321 typ host',
    mid: '0', index: 0};
  owner.send({type: 'previewState', status: 'starting'});
  owner.send(offer);
  owner.send(ice);
  assert.equal((await remote.waitFor(type('previewState'))).status, 'starting');
  assert.deepEqual(await remote.waitFor(type('offer')), offer);
  assert.deepEqual(await remote.waitFor(type('ice')), ice);

  remote.send(answer);
  remote.send(ice);
  assert.deepEqual(await owner.waitFor(type('answer')), answer);
  assert.deepEqual(await owner.waitFor(type('ice')), ice);
});
