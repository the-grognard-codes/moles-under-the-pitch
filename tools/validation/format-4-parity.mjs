import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';

import { Engine } from '../../computer-player/training/engine.mjs';
import { games, playParityGame } from './format-4-games.mjs';
import { createFormat4ParityVerifier } from './format-4-parity-verifier.mjs';

const classpath = (await readFile(process.env.FFB_STATE_SYNC_CLASSPATH_FILE ?? '.tools/training-classpath.txt', 'utf8')).trim();
const java = process.env.JAVA_HOME ? join(process.env.JAVA_HOME, 'bin', process.platform === 'win32' ? 'java.exe' : 'java') : 'java';
const removals = new Set();
let playerLeftPitch = false;

for (const [seed, rosters] of games) {
  const engine = new Engine({ java, classpath, heapMiB: 768, matchesPerJvm: 1, priority: 'normal',
    jvmArguments: ['-Dffb.format4.parity=true'] });
  const verifier = createFormat4ParityVerifier('seed ' + seed);
  const workerNanos = [];
  let hasActivation = false, finished = false;
  try {
    const result = await playParityGame({
      get error() { return engine.error; },
      async command(request, timeout) {
        const response = await engine.command(request, timeout);
        if (response.format4) {
          verifier.accept(response.format4);
          if (hasActivation) workerNanos.push(response.format4.workerNanos);
          hasActivation = true;
        }
        return response;
      },
    }, seed);
    assert.ok(result.completed, `seed ${seed} failed: ${result.error ?? result.failureCode}\n${engine.diagnostic}`);
    const total = verifier.finish();
    const { view, records, outcomes, keyframes } = total;
    assert.ok(records > 100 && outcomes > 100);
    assert.deepEqual([view.homeScore, view.awayScore], result.score);
    for (const section of total.removals) removals.add(section);
    playerLeftPitch ||= total.playerLeftPitch;
    await engine.finish();
    finished = true;
    workerNanos.sort((first, second) => first - second);
    const p99 = workerNanos[Math.ceil(workerNanos.length * 0.99) - 1] / 1e6;
    console.log(`Seed ${seed} (${rosters.join(' vs ')}) matched all ${records} revisions, ${outcomes} native outcomes and ${keyframes} keyframes. Worker p99 without database I/O: ${p99.toFixed(1)} ms.`);
  } finally {
    if (!finished) await engine.close();
  }
}

for (const section of ['ball', 'passing', 'kickoff', 'activePlayerAction', 'blockContext'])
  assert.ok(removals.has(section), `Full matches must exercise removal of ${section}`);
assert.ok(playerLeftPitch, 'Full matches must exercise a player leaving the pitch');
