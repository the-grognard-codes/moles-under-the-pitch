import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { storageFiles, storageFingerprint, stockFingerprints } from './storage.mjs';
import { workerFiles } from './worker.mjs';

const match = 'ffb-server/src/test/java/com/fumbbl/ffb/server/match/';
export const replayJavaFiles = [match + 'RecordedMatch.java', match + 'ReplayProbe.java'];
const replayLauncher = 'tools/validation/engine-replay.mjs';
const replacedReplayFiles = new Set([replayLauncher, ...replayJavaFiles]);
const trustedRoot = join(import.meta.dirname, '../..');
const files = {
  replay: [replayLauncher, 'tools/validation/engine-replay-reader.mjs',
    'tools/validation/format-4-parity-verifier.mjs', ...replayJavaFiles,
    match + 'BogrukEngineFixture.java', match + 'CompactSessionFixture.java'],
  training: ['tools/validation/training-determinism.mjs', 'tools/validation/engine-comparison.mjs',
    match + 'TrainingEngineHost.java', match + 'BogrukEngineFixture.java',
    ...['benchmark', 'config', 'diagnostics', 'engine', 'features', 'inference',
      'match', 'records', 'run', 'seed-trace', 'worker'].map(name => 'computer-player/training/' + name + '.mjs')],
  worker: workerFiles,
  storage: storageFiles('storage', trustedRoot),
  restore: storageFiles('restore', trustedRoot),
  teams: [], // The controller supplies the probe and its fixtures.
};

async function digest(root, path) {
  try {
    const source = await readFile(join(root, path), 'utf8');
    return createHash('sha256').update(source.replaceAll('\r\n', '\n')).digest('hex');
  } catch (error) {
    if (error.code === 'ENOENT') return null;
    throw error;
  }
}

// Inspect the clean sources before either build. Keep both digests even if a later build fails.
export async function checkHarnesses(report, base, head) {
  report.harnesses = {};
  for (const name of report.plan.workloads) {
    if (!files[name].length) continue;
    const hashes = {}, changed = [], missing = [];
    report.harnesses[name] = { hashes, changed };
    for (const path of files[name]) {
      const pair = { base: await digest(base, path), head: await digest(head, path) };
      hashes[path] = pair;
      if (!pair.base || !pair.head) missing.push(path);
      if (pair.base !== pair.head) changed.push(path);
    }
    // Worker PRs can add assertions. Surface every changed suite for inspection.
    let error;
    if (missing.length) error = 'Missing harness files ' + missing.join(', ');
    else if (changed.length && name !== 'worker') {
      if (name === 'replay' && changed.every(path => replacedReplayFiles.has(path))) {
        const trusted = Object.fromEntries(await Promise.all(files.replay.map(async path =>
          [path, await digest(trustedRoot, path)])));
        if (files.replay.every(path => trusted[path] === hashes[path].base)) {
          report.harnesses.replay.trusted = trusted;
        } else {
          error = 'Trusted replay harness differs from the clean merge base';
        }
      } else {
        error = 'Harness changed in ' + changed.join(', ');
      }
    } else if (name === 'storage' || name === 'restore') {
      const controller = await storageFingerprint(trustedRoot, name);
      const pin = stockFingerprints.find(entry => entry[name] === controller);
      if (!pin || await storageFingerprint(base, name) !== controller || await storageFingerprint(head, name) !== controller) {
        error = 'The ' + name + ' harness must match the controller and a reviewed reference';
      } else {
        report.harnesses[name].reference = pin.revision;
      }
    }
    if (error) report.results[name] = { verdict: 'INCONCLUSIVE', error };
  }
}
