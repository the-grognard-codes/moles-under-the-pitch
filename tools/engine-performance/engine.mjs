import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { copyFile, mkdir, readFile, readdir, writeFile } from 'node:fs/promises';
import { basename, delimiter, join } from 'node:path';
import { corpus as replayCorpus } from '../validation/engine-replay.mjs';
import { readCorpus } from '../validation/engine-replay-reader.mjs';
import { replayJavaFiles } from './harness.mjs';

// Stage 0 #792, comment 7926161979. The replay digest covers both the input and expected output.
const corpus = 'e925b72230a5d144eda98817eed6c041b4c4a2086e3e96f1f1a1b0a01d5a7453';
const phases = {
  activation: [1, 10.4], decision: [932, 0.7], step: [1125, 1.5], offer: [2800, 0.4],
  recordEncode: [929, 0.3], checkpointWrite: [929, 1.3], recordDecode: [929, 0.1], restore: [1, 12.7],
};
export const replayMetrics = {
  elapsed: { unit: 's', baseline: 14.5 },
  ...Object.fromEntries(Object.entries(phases).map(([name, [, baseline]]) => [name + 'P50', { unit: 'ms', baseline }])),
};

export function replaySamples(data, count) {
  assert.equal(data.sha256, corpus, 'Recorded match changed');
  assert.deepEqual([data.decisions, data.draws, data.records, data.outcomes, data.keyframes, data.score],
    [932, 284, 929, 2640, 30, [0, 1]], 'Different replay outcomes');
  assert.deepEqual(data.checkpoint, { event: 466, draw: 155, revision: 465 });
  assert.equal(data.warmup, 0);
  assert.equal(data.trials.length, count);
  return data.trials.map(trial => {
    const values = { elapsed: trial.elapsedNs / 1e9 };
    for (const [name, [samples]] of Object.entries(phases)) {
      const phase = trial.phases[name];
      assert.equal(phase.samples, samples, name + ' phase count changed');
      assert.ok(Number.isSafeInteger(phase.p50Ns) && Number.isSafeInteger(trial.elapsedNs));
      values[name + 'P50'] = phase.p50Ns / 1e6;
    }
    return { values, fingerprint: corpus };
  });
}

async function captureTrustedReplay(cwd, dir, run, count) {
  const trustedRoot = join(import.meta.dirname, '../..');
  const fixture = join(dir, 'corpus');
  const classes = join(dir, 'replay-classes');
  await mkdir(fixture);
  await mkdir(classes);
  for (const file of ['manifest.json', 'inputs.jsonl', 'expected.jsonl.gz']) {
    await copyFile(join(replayCorpus, file), join(fixture, file));
  }
  const summary = await readCorpus(fixture);
  assert.equal(summary.sha256, corpus, 'Trusted replay corpus changed');

  const sources = [];
  for (const source of replayJavaFiles) {
    const path = join(dir, basename(source));
    await copyFile(join(trustedRoot, source), path);
    sources.push(path);
  }
  const dependencies = (await readFile(join(cwd, '.tools/training-classpath.txt'), 'utf8')).trim();
  const agent = dependencies.split(delimiter).find(file => /byte-buddy-agent-[\d.]+\.jar$/.test(file));
  assert.ok(agent, 'Missing Byte Buddy agent on server test classpath');
  await run('javac', ['--release', '21', '-cp', dependencies, '-d', classes, ...sources],
    { cwd, log: join(dir, 'replay-compile.log') });
  const classpath = [classes, dependencies].join(delimiter);
  const output = await run('java', ['-Xmx1024m', '-XX:ActiveProcessorCount=1', '-javaagent:' + agent,
    '-Duser.timezone=UTC', '-Duser.language=en', '-Duser.country=US', '-cp', classpath,
    'com.fumbbl.ffb.server.match.RecordedMatch', 'replay', fixture, '0', String(count)],
  { cwd, log: join(dir, 'replay.log') });
  const replay = JSON.parse(output);
  assert.equal(replay.decisions, summary.decisions);
  assert.equal(replay.draws, summary.draws);
  const data = { ...summary, ...replay };
  await writeFile(join(dir, 'replay.json'), JSON.stringify(data) + '\n', { flag: 'wx' });
  return data;
}

export async function captureReplay({ cwd, dir, run, trustedReplay }, count = 1) {
  const data = trustedReplay ? await captureTrustedReplay(cwd, dir, run, count) :
    JSON.parse(await run(process.execPath, ['tools/validation/engine-replay.mjs', 'replay',
      'tools/fixtures/engine-replay-v1', '0', String(count)], { cwd, log: join(dir, 'replay.log') }));
  const samples = replaySamples(data, count);
  return count === 1 ? samples[0] : samples;
}

const decisions = [
  [601, '621e8e8f1d5fe51102952e733b9497d9e843580ddcff6e0cc60356f6e8b23944'],
  [710, '8cfc64f9b505059bb408d7382ce3ee201a3fd2b8db9d2e6dc83acb7b56ad03d5'],
];
export const trainingMetrics = Object.fromEntries([['1/1/1', 6], ['1/2/50', 7.6], ['2/1/50', 9.7]]
  .map(([name, baseline]) => [name, { baseline, unit: 'matches/min', lower: true }]));

export function trainingSample(summaries, revision) {
  const values = {};
  let fingerprint;
  for (const { config, records, completed, durationMs } of summaries) {
    const key = [config.workers, config.matchesPerJvm, config.recycle].join('/');
    assert.ok(Object.hasOwn(trainingMetrics, key) && !Object.hasOwn(values, key), 'Unexpected training configuration');
    assert.deepEqual([config.engineCommit, config.sourceDirty, config.investigation.trace, config.investigation.jvmArguments,
      config.maxDecisions, config.timeoutMs, config.budgetSeconds, config.heapMiB, config.trajectories, config.recklessness],
    [revision, false, false, [], 4000, 180000, 120, 768, 'off', 'off']);
    assert.ok(completed === 2 && records.length === 2 && Number.isSafeInteger(durationMs) && durationMs > 0);
    const jobs = records.map((r, i) => {
      assert.deepEqual([r.id, r.seed, r.rosters, r.coaches], ['match-' + i, 42,
        i ? ['Orc', 'Human'] : ['Human', 'Orc'], ['gobbo', 'gobbo']]);
      assert.ok(r.completed && !r.failureCode && r.engineCommit === revision && !r.sourceDirty);
      assert.deepEqual([r.decisions, r.decisionHash], decisions[i], 'Decision sequence changed');
      assert.deepEqual([r.score, r.result], [[0, 0], 'draw']);
      assert.ok(r.turns?.length === 2 && r.casualties?.length === 2 && r.parameterHashes?.length === 2);
      return [r.decisionHash, r.turns, r.casualties, r.parameterHashes];
    });
    const identity = createHash('sha256').update(JSON.stringify(jobs)).digest('hex');
    fingerprint ??= identity;
    assert.equal(identity, fingerprint, 'Outcomes changed across worker configurations');
    values[key] = 120000 / durationMs;
  }
  assert.equal(Object.keys(values).length, 3, 'Incomplete training matrix');
  return { values, fingerprint };
}

export async function captureTraining({ cwd, dir, run, revision }) {
  const output = join(dir, 'matrix');
  await run(process.execPath, ['tools/validation/training-determinism.mjs', 'matrix', '--trace', 'off', '--output', output],
    { cwd, log: join(dir, 'training.log') });
  const summaries = [];
  for (const child of await readdir(output)) {
    summaries.push(JSON.parse(await readFile(join(output, child, 'summary.json'), 'utf8')));
  }
  return trainingSample(summaries, revision);
}
