import { parentPort } from 'node:worker_threads';

// Exercise the CPU without starting another match or sharing any game inputs.
function sortNumbers() {
  Array.from({ length: 10_000 }, Math.random).sort((a, b) => a - b);
}

sortNumbers();
parentPort.postMessage('ready');
while (true) sortNumbers();
