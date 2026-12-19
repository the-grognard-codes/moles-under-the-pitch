// Local synthetic diagnostics only. No product replay or recovery code consumes this file format.
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { createHash, createHmac } from 'node:crypto';
import { createReadStream } from 'node:fs';
import { open, readFile } from 'node:fs/promises';
import { delimiter, join } from 'node:path';
import { createInterface } from 'node:readline';
import { isDeepStrictEqual } from 'node:util';

import { Engine } from '../../computer-player/training/engine.mjs';
import toolchain from '../target-build-toolchain.json' with { type: 'json' };
import { games, parityJob, playParityGame } from './format-4-games.mjs';
import { createFormat4ParityVerifier } from './format-4-parity-verifier.mjs';

const oldBuild = '48047183b1809cee44637cd1d71ec4ec2d2ac4f1';
const newBuild = 'c8aa8a009b3c13dba7524ef5514615f5beef2c22';
const matchId = '00000000-0000-0000-0000-000000000021';
const clock = index => 1_700_000_000_000 + index * 100;

export function observation(response, revision, otherRevision) {
  const { trainingResources, format4, draws, offers, ...reply } = response;
  if (!format4) return draws === undefined && offers === undefined ? { reply } : { draws, reply, offers };
  const { workerNanos, record, keyframe, snapshot, ...capture } = format4;
  return normalize({ draws, ...capture, record: JSON.parse(record), keyframe: JSON.parse(keyframe), reply, offers, snapshot },
    revision, otherRevision);
}

function normalize(row, revision, otherRevision) {
  const save = row.snapshot?.saveResume;
  if (revision === oldBuild && otherRevision === newBuild && Array.isArray(save?.history) && !save.history.length)
    return { ...row, snapshot: { ...row.snapshot, saveResume: Object.fromEntries(
      Object.entries(save).filter(([key]) => key !== 'history')) } };
  return row;
}

// Keep array positions and object membership. Descend only into the first mismatching branch.
export function compare(expected, actual, path) {
  if (isDeepStrictEqual(expected, actual)) return;
  if (expected && actual && typeof expected === 'object' && typeof actual === 'object'
      && Array.isArray(expected) === Array.isArray(actual)) {
    for (const key of new Set([...Object.keys(expected), ...Object.keys(actual)]))
      compare(expected[key], actual[key], path + (Array.isArray(expected) ? `[${key}]` : `.${key}`));
  }
  const show = value => JSON.stringify(value)?.slice(0, 160) ?? '<absent>';
  throw Error(`${path} expected ${show(expected)}, got ${show(actual)}`);
}

function diceKey(seed, opening = false) {
  const bytes = Buffer.alloc(32);
  bytes.writeBigInt64BE(BigInt(seed));
  if (opening) bytes[8] = 1;
  return bytes;
}

export function checkDraws(draws, counter, seed, opening = false) {
  const bytes = diceKey(seed, opening);
  for (const roll of draws) {
    assert.equal(roll.before, counter);
    assert.ok(Number.isInteger(roll.sides) && roll.sides > 0 && roll.sides <= 255);
    let value;
    do {
      const position = Buffer.alloc(8);
      position.writeBigInt64BE(BigInt(counter++));
      value = createHmac('sha256', bytes).update(position).digest()[0];
    } while (value >= 256 - 256 % roll.sides);
    assert.equal(roll.after, counter);
    assert.equal(roll.value, 1 + value % roll.sides);
  }
  return counter;
}

function checkSnapshotDice(dice, counter, seed) {
  assert.deepEqual(dice, { version: 1, seed: diceKey(seed).toString('base64'), counter });
}

async function driverProvenance() {
  const git = (...args) => execFileSync('git', args, { cwd: import.meta.dirname, encoding: 'utf8' }).trim();
  const hash = createHash('sha256');
  for (const file of ['engine-comparison.mjs', 'format-4-games.mjs', 'format-4-parity-verifier.mjs',
    '../../computer-player/training/engine.mjs', '../../computer-player/training/match.mjs',
    '../../computer-player/src/bogruk-policy.mjs', '../../computer-player/src/bogruk-board.mjs',
    '../../computer-player/src/bogruk-parameters.mjs', '../../computer-player/src/kickoff-choice.mjs']) {
    hash.update(file).update('\0').update(await readFile(new URL(file, import.meta.url)));
  }
  return { head: git('rev-parse', 'HEAD'), dirty: !!git('status', '--porcelain'), sha256: hash.digest('hex') };
}

async function run(mode, build, seed, file, option) {
  assert.ok(['capture', 'compare', 'replay'].includes(mode) && games.has(seed) && file,
    'Expected capture|compare|replay BUILD_DIRECTORY 43|44|45 TRACE.ndjson [--constant-hash]');
  assert.ok(option === undefined || option === '--constant-hash');
  const revision = (await readFile(join(build, 'revision.txt'), 'utf8')).trim();
  const preparation = JSON.parse(await readFile(join(build, 'provenance.json'), 'utf8'));
  const classpath = (await readFile(join(build, 'classpath.txt'), 'utf8')).trim();
  const agent = classpath.split(delimiter).find(path => path.endsWith(`byte-buddy-agent-${preparation.byteBuddy}.jar`));
  assert.ok(agent, `Missing Byte Buddy test agent ${preparation.byteBuddy}`);
  const java = join(process.env.JAVA_HOME, 'bin', process.platform === 'win32' ? 'java.exe' : 'java');
  const jvmArguments = [`-javaagent:${agent}`, '-Duser.timezone=UTC', '-Duser.language=en', '-Duser.country=US',
    '-Dffb.format4.parity=true', '-Dffb.engine.comparison=true', `-Dffb.engine.revision=${revision}`];
  const job = parityJob(seed);
  // Optional collision stress control. Keep the stock-JVM run separate and never reorder a report.
  if (option) jvmArguments.push('-XX:+UnlockExperimentalVMOptions', '-XX:hashCode=2');
  const { runtimeVersion, vendor } = toolchain.java;
  const header = { schema: 2, revision, preparation, driver: await driverProvenance(),
    node: process.version, java: { runtimeVersion, vendor }, identityHash: option ? 'constant' : 'default', job };
  const output = mode === 'capture' ? await open(file, 'wx') : null;
  const input = output ? null : createInterface({ input: createReadStream(file), crlfDelay: Infinity });
  const lines = input?.[Symbol.asyncIterator]();
  const next = async () => {
    const line = await lines.next();
    assert.ok(!line.done, 'Incomplete comparison trace');
    const row = JSON.parse(line.value);
    assert.ok(row && typeof row === 'object' && !Array.isArray(row), 'Invalid comparison trace row');
    return row;
  };
  const write = row => output.writeFile(JSON.stringify(row) + '\n');
  const verifier = createFormat4ParityVerifier(`seed ${seed}`);
  const digest = createHash('sha256');
  let index = 0, counter = 0, openingCounter = 0, rolls = 0, lastRevision = -1, closed = false, failure;
  const overrides = [];
  let engine, reference;
  try {
    if (output) await write(header);
    else {
      reference = await next();
      compare({ ...reference, revision }, header, 'configuration');
    }
    engine = new Engine({ java, classpath, heapMiB: 768, matchesPerJvm: 1, priority: 'normal', jvmArguments });

    async function step(command, timeout, expected) {
      assert.ok(!closed, 'Unexpected request after close');
      const label = `seed ${seed} request ${index} after revision ${lastRevision}`;
      if (expected) compare(expected.command, command, label + ' input');
      const { request, proposed } = command;
      assert.equal(request.clockMs, clock(index++));
      if (proposed) overrides.push([request.request.expectedRevision, request.request.actionId]);
      const response = await engine.command(request, timeout);
      if (response.code === 'HARNESS_FAILURE') throw Error(`${label} harness failed with ${response.error}\n${engine.diagnostic}`);
      const actual = observation(response, revision, reference?.revision);
      if (expected) compare(normalize(expected.observation, reference.revision, revision), actual, label);
      closed = request.operation === 'close';
      if (!closed) {
        assert.equal(actual.offers.home.callerRole, 'home');
        assert.equal(actual.offers.away.callerRole, 'away');
        if (request.operation === 'create') openingCounter = checkDraws(actual.draws, 0, seed, true);
        else counter = checkDraws(actual.draws, counter, seed);
        rolls += actual.draws.length;
      }
      if (response.format4) {
        const { record, snapshot } = actual;
        checkSnapshotDice(snapshot.dice, counter, seed);
        assert.equal(record.at, request.clockMs);
        assert.equal(record.matchId, matchId);
        assert.equal(snapshot.revision, ++lastRevision);
        if (!lastRevision) {
          assert.ok(openingCounter > 0, 'Missing opening draws');
          assert.deepEqual([response.java, response.vendor], [runtimeVersion, vendor],
            `Engine comparison requires ${vendor} ${runtimeVersion} from tools/target-build-toolchain.json`);
          for (const [i, role] of ['home', 'away'].entries()) {
            const team = snapshot.frozen[role];
            assert.deepEqual([team.rosterId, team.catalogVersion, team.presetId, team.ruleset],
              [job.rosters[i].toLowerCase(), 'bb2025-exhibition-2026-09-25.1', 'exhibition-1150', 'BB2025']);
          }
        }
        verifier.accept(response.format4);
      }
      const row = { command, observation: actual };
      digest.update(JSON.stringify(row) + '\n');
      if (output) await write(row);
      return response;
    }

    if (mode === 'replay') {
      while (!closed) {
        const expected = await next();
        await step(expected.command, 30_000, expected);
      }
    } else {
      const result = await playParityGame({
        get error() { return failure ?? engine.error; },
        async command(body, timeout, proposed) {
          try {
            const command = { request: { ...body, clockMs: clock(index) } };
            if (body !== proposed) command.proposed = proposed;
            return await step(command, timeout, input ? await next() : null);
          } catch (error) {
            failure = error;
            throw error;
          }
        },
      }, seed);
      if (failure) throw failure;
      assert.ok(result.completed, result.error ?? result.failureCode);
    }
    assert.ok(closed && counter > 0 && (seed !== 43 || overrides.length > 0));
    const { records, outcomes, keyframes, view } = verifier.finish();
    assert.equal(lastRevision, view.revision);
    const summary = { requests: index, records, outcomes, keyframes, rolls, openingCounter, counter, overrides,
      score: [view.homeScore, view.awayScore] };
    if (output) await write({ summary });
    else {
      compare(await next(), { summary }, 'completion');
      assert.ok((await lines.next()).done, 'Unexpected trailing evidence');
    }
    await engine.finish();
    engine = null;
    console.log(JSON.stringify({ mode, revision, seed, identityHash: header.identityHash, ...summary, sha256: digest.digest('hex') }));
  } finally {
    if (engine) await engine.close();
    input?.close();
    await output?.close();
  }
}

if (import.meta.main) {
  const [mode, build, seed, file, option] = process.argv.slice(2);
  await run(mode, build, Number(seed), file, option);
}
