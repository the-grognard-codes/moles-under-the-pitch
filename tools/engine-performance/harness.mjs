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

// Read only the harness blobs from local history. Planning never checks out or runs a revision.
export async function readHarness(revision, git) {
  const paths = new Set([...Object.values(files).flat(), match + 'SetupSessionMovementTest.java', match + 'MatchTurnFixture.java']);
  const present = new Set((await git('ls-tree', '--name-only', revision, '--', ...paths)).split('\n'));
  const sources = new Map();
  for (const path of paths) {
    if (present.has(path)) sources.set(path, await git('show', revision + ':' + path));
  }
  return sources;
}

async function digest(root, path) {
  try {
    const source = root instanceof Map ? root.get(path) : await readFile(join(root, path), 'utf8');
    if (source === undefined) return null;
    return createHash('sha256').update(source.replaceAll('\r\n', '\n')).digest('hex');
  } catch (error) {
    if (error.code === 'ENOENT') return null;
    throw error;
  }
}

export function reviewedStock(name, base, head, controller) {
  if (base !== head || !stockFingerprints.some(entry => entry[name] === controller)) return undefined;
  return stockFingerprints.find(entry => entry[name] === base)?.revision;
}

// Inspect the clean sources before either build. Keep both digests even if a later build fails.
export async function checkHarnesses(report, base, head, controllerRoot = trustedRoot) {
  report.harnesses = {};
  for (const name of report.plan.workloads) {
    if (!files[name].length) continue;
    const hashes = {}, changed = [], missing = [];
    report.harnesses[name] = { hashes, changed };
    const stock = name === 'storage' || name === 'restore';
    const paths = stock ? new Set([...storageFiles(name, base), ...storageFiles(name, head)]) : files[name];
    for (const path of paths) {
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
        if (['base', 'head'].some(side => files.replay.every(path => trusted[path] === hashes[path][side]))) {
          report.harnesses.replay.trusted = trusted;
        } else {
          error = 'Trusted replay harness matches neither measured revision';
        }
      } else {
        error = 'Harness changed in ' + changed.join(', ');
      }
    } else if (stock) {
      // Only scripts and analyzers run from the controller. Both reviewed sets pin
      // identical copies of those files. The Java fixture runs from each checkout.
      const controller = await storageFingerprint(controllerRoot, name).catch(() => null);
      const reference = reviewedStock(name, await storageFingerprint(base, name), await storageFingerprint(head, name), controller);
      if (!reference) {
        error = 'Unreviewed ' + name + ' harness on the controller or measured revisions';
      } else {
        report.harnesses[name].reference = reference;
        report.harnesses[name].controller = controller;
      }
    }
    if (error) report.results[name] = { verdict: 'INCONCLUSIVE', error };
  }
}
