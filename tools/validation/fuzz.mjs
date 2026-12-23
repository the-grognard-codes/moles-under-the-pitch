import { execFileSync } from 'node:child_process';
import { randomInt } from 'node:crypto';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { createInterface } from 'node:readline';
import { parseArgs } from 'node:util';
import { Engine } from '../../computer-player/training/engine.mjs';
import { trainingBuildHash } from '../../computer-player/training/seed-trace.mjs';
import { play } from './fuzz-match.mjs';

export function options(args) {
  const names = ['matches', 'workers', 'seed', 'time-budget-seconds', 'max-decisions', 'match-timeout-ms', 'out'];
  const { values } = parseArgs({ args, options: Object.fromEntries(names.map(name => [name, { type: 'string' }])) });
  function number(name, fallback, max = 0x7fffffff) {
    if (values[name] === undefined) return fallback;
    const value = Number(values[name]);
    if (!Number.isInteger(value) || value < (name === 'seed' ? 0 : 1) || value > max)
      throw Error('Invalid --' + name);
    return value;
  }
  const budget = number('time-budget-seconds', Infinity);
  const seed = number('seed', randomInt(0x80000000), 0xffffffff);
  const matches = number('matches', Number.isFinite(budget) ? 2 ** 32 - seed : 1);
  if (seed + matches > 2 ** 32) throw Error('Match seeds exceed uint32');
  return { seed, matches, budget, workers: number('workers', 1, 64), out: values.out ?? '.tools/fuzz',
    timeout: number('match-timeout-ms', 120000), maxDecisions: number('max-decisions', 4000) };
}

export function hostConfig() {
  return { java: 'java', heapMiB: 512, matchesPerJvm: 1, priority: 'normal',
    classpath: readFileSync('.tools/training-classpath.txt', 'utf8').trim(),
    jvmArguments: ['-Dffb.training.clock=true'] };
}

export function fuzzEngine(host) {
  const engine = new Engine(host);
  // Training retains only the tail of stderr. Keep the start of an uncaught Java
  // exception separately so long traces cannot displace the failing frame.
  const limit = 65536;
  const lines = createInterface({ input: engine.child.stderr, crlfDelay: Infinity });
  lines.on('line', line => {
    if (/^Exception in thread "[^"]+" /.test(line)) engine.fatalTrace = line.slice(0, limit);
    else if (engine.fatalTrace && engine.fatalTrace.length < limit &&
        /^(?:Caused by: |\s+at [\w.$/<>-]+\(|\s+\.\.\. \d+ more$)/.test(line))
      engine.fatalTrace = (engine.fatalTrace + '\n' + line).slice(0, limit);
  });
  return engine;
}

export async function batch(config, build, spawn, log = console.log) {
  const start = performance.now(), deadline = start + config.budget * 1000;
  const coverage = { offered: new Set(), chosen: new Set() };
  const summary = { started: 0, completed: 0, failed: 0, interrupted: 0, failures: {}, decisions: 0 };
  log(`First seed ${config.seed}`);
  async function worker() {
    let engine;
    try {
      while (summary.started < config.matches && performance.now() < deadline) {
        const seed = config.seed + summary.started++;
        engine ??= spawn();
        const record = await play(engine, seed, config, coverage, deadline);
        const { failureCode, decisions, decisionHash, probes } = record;
        summary.decisions += decisions.length;
        log(`seed=${seed} decisions=${decisions.length} probes=${probes} hash=${decisionHash} ${failureCode ?? 'completed'}`);
        if (!failureCode) { summary.completed++; continue; }
        if (failureCode === 'budget') { summary.interrupted++; break; }
        summary.failed++;
        const frame = record.stack.split('\n').find(line => /^\s*at /.test(line))?.trim();
        const group = failureCode + ' ' + (frame ?? record.message);
        summary.failures[group] = (summary.failures[group] ?? 0) + 1;
        const replay = `node tools/validation/fuzz.mjs --matches 1 --seed ${seed} --max-decisions ${config.maxDecisions} --match-timeout-ms ${config.timeout}`;
        mkdirSync(config.out, { recursive: true });
        writeFileSync(join(config.out, seed + '.json'), JSON.stringify({ ...build, ...record, replay }, null, 2) + '\n');
        log(`${record.message}\nReplay with ${replay}`);
        await engine.close();
        engine = null;
      }
    } finally {
      if (engine) await engine.close();
    }
  }
  await Promise.all(Array.from({ length: Math.min(config.matches, config.workers) }, worker));
  summary.elapsedMs = Math.round(performance.now() - start);
  summary.decisionsPerMatch = summary.decisions / (summary.started || 1);
  summary.neverChosen = [...coverage.offered.difference(coverage.chosen)].sort();
  log(JSON.stringify(summary));
  return summary.failed ? 1 : 0;
}

if (import.meta.main) {
  const config = options(process.argv.slice(2)), host = hostConfig();
  const git = (...args) => execFileSync('git', args, { encoding: 'utf8' }).trim();
  const build = { engineCommit: git('rev-parse', 'HEAD'), sourceDirty: !!git('status', '--porcelain'),
    buildHash: trainingBuildHash(host.classpath) };
  process.exitCode = await batch(config, build, () => fuzzEngine(host));
}
