import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { startupFixture, storageFiles, storageFingerprint, stockFingerprints } from './storage.mjs';
import { workerFiles } from './worker.mjs';

const match = 'ffb-server/src/test/java/com/fumbbl/ffb/server/match/';
const bogruk = match + 'BogrukEngineFixture.java';
export const replayJavaFiles = [match + 'RecordedMatch.java', match + 'ReplayProbe.java'];
const replayLauncher = 'tools/validation/engine-replay.mjs';
const replacedReplayFiles = new Set([replayLauncher, ...replayJavaFiles]);
const trustedRoot = join(import.meta.dirname, '../..');
const files = {
  replay: [replayLauncher, 'tools/validation/engine-replay-reader.mjs',
    'tools/validation/format-4-parity-verifier.mjs', ...replayJavaFiles,
    bogruk, match + 'CompactSessionFixture.java', startupFixture],
  training: ['tools/validation/training-determinism.mjs', 'tools/validation/engine-comparison.mjs',
    match + 'TrainingEngineHost.java', bogruk, startupFixture,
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

// #828 changes how the fixtures bind the server and transcript. Require the
// complete before/after set for each workload, with no other harness edits.
const startupChanges = {
  [bogruk]: [
    'c081d3370def38492f0d155807cc5f937b9659ac2804f264999f92d2e79dfcd9',
    'b75a74149c29ea2f1180bbbcae6f0c730210a04631fc9db3bf9a925df851050a',
  ],
  [match + 'CompactSessionFixture.java']: [
    '5a86dc1aa03b0cd0b62e9e2b16a56864e1a84454b4b671a01610be5c68979568',
    '3e566c51a447eb28fd7477f616555c18fde07e5a592702fbb2a1efd41828e138',
  ],
  [startupFixture]: [null, '8c37f799c9ae7a709d4ea09b410fd60d6bf70aea3458778342d5da50e44a7380'],
};

function matchesStartupChange(name, left, right) {
  return [0, 1].some(side => files[name].every(path => {
    const pins = startupChanges[path];
    return pins ? left(path) === pins[side] && right(path) === pins[1 - side] : left(path) === right(path);
  }));
}

export function reviewedStock(name, base, head, controller) {
  if (!stockFingerprints.some(entry => entry[name] === controller)) return undefined;
  const first = stockFingerprints.find(entry => entry[name] === base);
  const second = stockFingerprints.find(entry => entry[name] === head);
  if (!first || !second) return undefined;
  if (first === second || second.compatibleWith === first.revision) return first.revision;
  if (first.compatibleWith === second.revision) return second.revision;
}

// Compare the same workload across #877 and #828 only after checking each
// capture (including delay controls) against its own pre-build source pin.
export function checkedStockSample(harness, side, sample) {
  if (sample.fingerprint !== harness.fingerprints[side]) throw Error('Stock harness changed after inspection');
  return { ...sample, sourceFingerprint: sample.fingerprint, fingerprint: harness.fingerprints.base };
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
      if (path !== startupFixture && (!pair.base || !pair.head)) missing.push(path);
      if (pair.base !== pair.head) changed.push(path);
    }
    // Worker PRs can add assertions. Surface every changed suite for inspection.
    let error;
    if (missing.length) error = 'Missing harness files ' + missing.join(', ');
    else if (hashes[bogruk] && ['base', 'head'].some(side =>
      hashes[bogruk][side] === startupChanges[bogruk][1] && hashes[startupFixture][side] !== startupChanges[startupFixture][1])) {
      error = 'Missing or unreviewed server setup in ' + startupFixture;
    } else if (stock) {
      const controller = await storageFingerprint(controllerRoot, name).catch(() => null);
      const fingerprints = { base: await storageFingerprint(base, name), head: await storageFingerprint(head, name) };
      const reference = reviewedStock(name, fingerprints.base, fingerprints.head, controller);
      if (!reference) {
        error = 'Unreviewed ' + name + ' harness on the controller or measured revisions';
        if (changed.length) error += ' in ' + changed.join(', ');
      } else {
        Object.assign(report.harnesses[name], { reference, controller, fingerprints, startupTransition: changed.length > 0 });
      }
    } else if (changed.length && name !== 'worker') {
      if (matchesStartupChange(name, path => hashes[path].base, path => hashes[path].head)) {
        report.harnesses[name].startupTransition = true;
      } else if (name === 'replay' && changed.every(path => replacedReplayFiles.has(path))) {
        const trusted = Object.fromEntries(await Promise.all(files.replay.map(async path =>
          [path, await digest(trustedRoot, path)])));
        // Older pairs can still use the trusted driver. It must match one
        // complete side apart from the exact startup adaptation above.
        if (['base', 'head'].some(side => files.replay.every(path => trusted[path] === hashes[path][side])
          || matchesStartupChange(name, path => hashes[path][side], path => trusted[path]))) {
          report.harnesses.replay.trusted = trusted;
        } else {
          error = 'Trusted replay harness matches neither measured revision';
        }
      } else {
        error = 'Harness changed in ' + changed.join(', ');
      }
    }
    if (error) report.results[name] = { verdict: 'INCONCLUSIVE', error };
  }
}
