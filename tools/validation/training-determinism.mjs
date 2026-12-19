// Local synthetic Gobbo matches. Keep the normal runner, worker scheduling and play dice.
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { gunzipSync } from 'node:zlib';
import { validateParameters } from '../../computer-player/src/bogruk-parameters.mjs';
import { configurations } from '../../computer-player/training/benchmark.mjs';
import { argumentsOf } from '../../computer-player/training/config.mjs';
import { hash } from '../../computer-player/training/records.mjs';
import { run } from '../../computer-player/training/run.mjs';
import { compare } from './engine-comparison.mjs';

const json = async path => JSON.parse(await readFile(path, 'utf8'));

export async function readEvents(directory, record) {
  assert.match(record.id, /^match-[01]$/);
  const prefix = `events-${record.id}`;
  const index = await json(join(directory, `${prefix}-index.json`));
  assert.equal(index.droppedRows, 0, 'Incomplete training trace');
  const events = [];
  for (const [i, shard] of index.shards.entries()) {
    assert.equal(shard.file, `${prefix}-${String(i).padStart(5, '0')}.jsonl.gz`);
    const bytes = await readFile(join(directory, shard.file));
    assert.equal(hash(bytes), shard.sha256, 'Damaged training trace');
    const rows = gunzipSync(bytes).toString('utf8').trimEnd().split('\n').map(line => JSON.parse(line));
    assert.equal(rows.length, shard.rows);
    events.push(...rows);
  }
  assert.equal(events[0]?.command.operation, 'create');
  assert.equal(events.at(-1).phase, 'FULL_TIME');
  assert.equal(events.filter(row => row.command.operation === 'apply').length, record.decisions);
  assert.ok(events.every(event => event.command.match === record.id && Array.isArray(event.rolls)
    && event.stateHash && (event.command.operation !== 'apply' || Array.isArray(event.policy?.draws))));
  return events;
}

function identity({ engineCommit, hostBuildHash, id, pair, swap, seed, rosters, coaches, parameterHashes }) {
  return { engineCommit, hostBuildHash, id, pair, swap, seed, rosters, coaches, parameterHashes };
}

function result({ decisionHash, decisions, score, turns, casualties, result }) {
  return { decisionHash, decisions, score, turns, casualties, result };
}

export function compareGames(expected, actual) {
  const id = expected.record.id;
  compare(identity(expected.record), identity(actual.record), `${id}.input`);
  for (const { record } of [expected, actual]) {
    assert.ok(record.completed && !record.failureCode && record.decisionHash, `${id} incomplete: ${record.failureCode}`);
  }
  if (expected.events && actual.events) {
    const comparable = ({ time, ...event }) => event;
    for (let i = 0; i < Math.min(expected.events.length, actual.events.length); i++) {
      const prior = expected.events[i - 1];
      const previous = prior ? `revision ${prior.revision}/${prior.stageSeq} ${prior.stateHash}` : 'job submission';
      compare(comparable(expected.events[i]), comparable(actual.events[i]), `${id} after ${previous}, event[${i}]`);
    }
    compare(expected.events.length, actual.events.length, `${id}.events.length`);
  }
  compare(result(expected.record), result(actual.record), `${id}.result`);
}

async function check(summary, directory, references) {
  const { maxDecisions, timeoutMs, budgetSeconds, trajectories, recklessness } = summary.config;
  const limits = { maxDecisions, timeoutMs, budgetSeconds, trajectories, recklessness };
  if (!references.has('limits')) references.set('limits', limits);
  compare(references.get('limits'), limits, 'configuration');
  const ids = summary.records.map(record => record.id);
  assert.ok(ids.length > 0 && new Set(ids).size === ids.length, 'Missing or duplicate match');
  let passed = true;
  for (const record of summary.records) {
    const { id, decisionHash, decisions, score, failureCode } = record;
    console.log(JSON.stringify({ directory, id, decisions, decisionHash, score, failureCode }));
    try {
      assert.match(id, /^match-[01]$/);
      assert.ok(record.completed && !failureCode && decisionHash, record.error ?? failureCode ?? 'Incomplete result');
      const events = summary.config.investigation?.trace ? await readEvents(directory, record) : null;
      const game = { record, events };
      if (!references.has(id)) references.set(id, game);
      else compareGames(references.get(id), game);
    } catch (error) {
      console.error(`${directory}: ${error.message}`);
      passed = false;
    }
  }
  return passed;
}

async function main([suite = 'matrix', ...args]) {
  const references = new Map();
  if (suite === 'compare') {
    assert.equal(args.length, 2, 'Expected compare RUN_DIRECTORY RUN_DIRECTORY');
    let ids;
    for (const directory of args) {
      const summary = await json(join(directory, 'summary.json'));
      const matches = summary.records.map(record => record.id).sort();
      if (ids) compare(ids, matches, 'matches');
      ids = matches;
      if (!await check(summary, directory, references)) process.exitCode = 1;
    }
    return;
  }
  const { repeat = '1', trace = 'on', opening, ...input } = argumentsOf(args);
  assert.ok(['matrix', 'solo', 'controls', 'weather'].includes(suite), 'Expected matrix, solo, controls, weather or compare');
  assert.ok(Object.keys(input).every(key => ['output', 'classpathFile', 'java'].includes(key)), 'Unknown option');
  assert.match(repeat, /^[1-5]$/);
  assert.ok(['on', 'off'].includes(trace));
  assert.ok(opening === undefined || suite === 'matrix' && opening === 'legacy');
  const parameters = validateParameters({});
  const solo = [{ id: 'match-0', seed: 42, pair: 0, swap: 0, rosters: ['Human', 'Orc'],
    coaches: ['gobbo', 'gobbo'], parameters: [parameters, parameters], ports: [0, 0] }];
  const reverse = { ...solo[0], id: 'match-1', swap: 1, rosters: ['Orc', 'Human'] };
  const reuse = { ...configurations[0], recycle: 50 };
  const trials = {
    matrix: configurations.map(config => ({ config, opening })),
    solo: [{ jobs: solo }],
    controls: [{ jobs: solo }, { config: reuse }, { config: reuse, jobs: [reverse, ...solo] }, { jobs: solo, clock: true }],
    // Independent activation keys give [2,2,1,3] and [2,2,1,1]. Every play and policy seed stays 42.
    weather: [{ jobs: solo, opening: 62 }, { jobs: solo, opening: 666 }],
  };
  for (let n = 0; n < Number(repeat); n++) {
    for (const trial of trials[suite]) {
      const jvmArguments = [];
      if (trace === 'on') jvmArguments.push('-Dffb.training.trace=true');
      if (trial.opening !== undefined) jvmArguments.push(`-Dffb.training.opening=${trial.opening}`);
      if (trial.clock) jvmArguments.push('-Dffb.training.clock=true');
      const investigation = jvmArguments.length ? { trace: trace === 'on', jvmArguments } : null;
      const summary = await run({ ...input, ...(trial.config ?? configurations[0]), home: 'gobbo', away: 'gobbo' },
        trial.jobs, investigation);
      assert.equal(summary.records.length, trial.jobs?.length ?? 2);
      if (!await check(summary, summary.output, references)) process.exitCode = 1;
    }
  }
}

if (import.meta.main) await main(process.argv.slice(2));
