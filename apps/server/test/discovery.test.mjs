import assert from 'node:assert/strict';
import {test} from 'node:test';
import {discoveryTargets} from '../src/discovery.mjs';

test('advertises on private IPv4 subnets and respects an explicit listener address', () => {
  const interfaces = {
    WiFi: [{family: 'IPv4', address: '10.43.60.243', netmask: '255.255.255.0', internal: false}],
    Ethernet: [{family: 'IPv4', address: '172.20.12.5', netmask: '255.255.240.0', internal: false}],
    Loopback: [{family: 'IPv4', address: '127.0.0.1', netmask: '255.0.0.0', internal: true}],
    Other: [{family: 'IPv4', address: '203.0.113.4', netmask: '255.255.255.0', internal: false}],
  };
  assert.deepEqual([...discoveryTargets('0.0.0.0', interfaces)], ['10.43.60.255', '172.20.15.255']);
  assert.deepEqual([...discoveryTargets('10.43.60.243', interfaces)], ['10.43.60.255']);
  assert.deepEqual([...discoveryTargets('127.0.0.1', interfaces)], []);
});
