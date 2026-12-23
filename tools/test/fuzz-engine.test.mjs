import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { Engine } from '../../computer-player/training/engine.mjs';
import { batch, fuzzEngine, hostConfig, options } from '../validation/fuzz.mjs';
import { squads } from '../validation/fuzz-policy.mjs';

// Opt-in suite. Prepare the real test host first, as for the CLI.
const host = hostConfig();

test('host groups wrapped crashes by cause, separates rejections and retains long fatal traces', async t => {
  const out = mkdtempSync(join(tmpdir(), 'fuzz-failures-'));
  t.after(() => rmSync(out, { recursive: true, force: true }));
  const lines = [];
  const config = { ...options(['--matches', '4', '--seed', '1']), out };
  // Launch the probe first. Engine's usual classpath and main class become unused probe arguments.
  const spawn = () => fuzzEngine({ ...host, classpath: '.', jvmArguments: ['-cp', host.classpath,
    'com.fumbbl.ffb.server.match.FuzzFailureProbe'] });
  assert.equal(await batch(config, {}, spawn, line => lines.push(line)), 1);
  const groups = JSON.parse(lines.at(-1)).failures;
  const read = seed => JSON.parse(readFileSync(join(out, seed + '.json')));
  for (const [seed, cause] of [[1, 'NullPointerException: first'], [2, 'ClassCastException: second']]) {
    const record = read(seed);
    assert.equal(record.failureCode, 'harness_failure');
    assert.equal(record.message, 'HARNESS_FAILURE java.lang.' + cause);
    assert.equal(groups['harness_failure ' + record.stack.split('\n')[1].trim()], 1);
  }
  assert.equal(read(3).failureCode, 'rejected_offer');
  assert.match(read(3).message, /^INVALID_OPTION /);
  const fatal = read(4);
  assert.equal(fatal.failureCode, 'jvm_exit');
  assert.match(fatal.message, /java.lang.AssertionError: fatal: detail/);
  assert.ok(fatal.stack.length > 4096);
  assert.match(fatal.stack, /Caused by: java.lang.IllegalStateException: cause/);
  assert.doesNotMatch(fatal.stack, /JAVA_TOOL_OPTIONS|private-value/);
  assert.ok(Object.keys(groups).some(key => /^jvm_exit at .*FuzzFailureProbe\.overflow/.test(key)));
});

test('both generated squads pass TeamValidation across 1,000 seeds', () => {
  const samples = Array.from({ length: 1000 }, (_, seed) => JSON.stringify(squads(seed)));
  assert.notEqual(samples[0], samples[1]);
  const result = spawnSync(host.java, ['-cp', host.classpath, 'com.fumbbl.ffb.server.match.FuzzSquadCheck'],
    { input: samples.join('\n'), encoding: 'utf8', windowsHide: true });
  assert.equal(result.status, 0, result.stderr);
  assert.equal(result.stdout.trim(), '1000');
});

test('a killed JVM is replaced and a surviving seed replays alone with the same hash', async t => {
  const out = mkdtempSync(join(tmpdir(), 'fuzz-engine-'));
  t.after(() => rmSync(out, { recursive: true, force: true }));
  const lines = [], processes = [];
  const config = { ...options(['--matches', '3', '--seed', '1', '--workers', '2']), out };
  function spawn() {
    const engine = new Engine(host);
    processes.push(engine);
    if (processes.length === 1) engine.child.once('spawn', () => engine.child.kill());
    return engine;
  }
  const log = line => lines.push(line);
  assert.equal(await batch(config, {}, spawn, log), 1);
  assert.equal(processes.length, 3);
  assert.equal(JSON.parse(readFileSync(join(out, '1.json'))).failureCode, 'jvm_exit');
  assert.equal(JSON.parse(lines.at(-1)).completed, 2);
  const single = { ...config, seed: 3, matches: 1, workers: 1 };
  assert.equal(await batch(single, {}, spawn, log), 0);
  const results = lines.filter(line => line.startsWith('seed=3 '));
  assert.equal(results.length, 2);
  assert.match(results[0], /probes=[1-9].*completed/);
  assert.equal(results[0], results[1]);
});
