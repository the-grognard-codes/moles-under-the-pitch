import assert from 'node:assert/strict';
import { test } from 'node:test';
import { computerSpeeds, rememberComputerSpeed, savedComputerSpeed } from '../src/computer-speed.ts';

test('only slider stops persist, and unavailable storage falls back to Normal', t => {
  const descriptor = Object.getOwnPropertyDescriptor(globalThis, 'localStorage');
  t.after(() => {
    if (descriptor) Object.defineProperty(globalThis, 'localStorage', descriptor);
    else Reflect.deleteProperty(globalThis, 'localStorage');
  });
  const values = new Map<string, string>();
  Object.defineProperty(globalThis, 'localStorage', { configurable: true, value: {
    setItem: (key: string, value: string) => values.set(key, value),
    getItem: (key: string) => values.get(key) ?? null
  } });
  assert.equal(savedComputerSpeed(), 1);
  for (const speed of computerSpeeds) {
    rememberComputerSpeed(speed);
    assert.equal(savedComputerSpeed(), speed);
  }
  rememberComputerSpeed(0);
  assert.equal(savedComputerSpeed(), 1);
  Object.defineProperty(globalThis, 'localStorage', { configurable: true, get() { throw Error('disabled'); } });
  rememberComputerSpeed(2);
  assert.equal(savedComputerSpeed(), 1);
});
