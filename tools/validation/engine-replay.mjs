// Local, opt-in format-4 comparison. Only capture starts a policy.
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { delimiter, join } from 'node:path';
import { fileURLToPath } from 'node:url';

import { readCorpus } from './engine-replay-reader.mjs';

export const corpus = fileURLToPath(new URL('../fixtures/engine-replay-v1/', import.meta.url));

export async function javaHost() {
  const dependencies = (await readFile('ffb-server/target/comparison-dependencies.txt', 'utf8')).trim();
  const agent = dependencies.split(delimiter).find(file => /byte-buddy-agent-[\d.]+\.jar$/.test(file));
  assert.ok(agent, 'Missing Byte Buddy agent on server test classpath');
  const java = process.env.JAVA_HOME ? join(process.env.JAVA_HOME, 'bin', process.platform === 'win32' ? 'java.exe' : 'java') : 'java';
  const classpath = ['ffb-server/target/test-classes', 'ffb-server/target/classes', 'ffb-common/target/classes',
    'ffb-match-worker/target/classes', 'ffb-teams/target/classes', 'ffb-teams-bb2025/target/classes',
    dependencies].join(delimiter);
  const jvmArguments = ['-javaagent:' + agent, '-Duser.timezone=UTC', '-Duser.language=en', '-Duser.country=US'];
  return { java, classpath, jvmArguments };
}

export async function adapter(args, input) {
  const { java, classpath, jvmArguments } = await javaHost();
  return execFileSync(java, ['-Xmx1024m', '-XX:ActiveProcessorCount=1', ...jvmArguments, '-cp', classpath,
    'com.fumbbl.ffb.server.match.RecordedMatch', ...args], { encoding: 'utf8', input, windowsHide: true, stdio: 'pipe' });
}

async function capture(directory) {
  const { Engine } = await import('../../computer-player/training/engine.mjs');
  const { playParityGame } = await import('./format-4-games.mjs');
  const { checkDraws } = await import('./engine-comparison.mjs');
  const host = await javaHost();
  await mkdir(directory); // Never overwrite an existing corpus.
  host.jvmArguments.push('-Dffb.format4.parity=true', '-Dffb.engine.comparison=true');
  const engine = new Engine({ ...host, heapMiB: 768, matchesPerJvm: 1, priority: 'normal' });
  const events = [], original = [], seed = 44;
  let clock = 1_700_000_000_000, counter = 0;
  try {
    const result = await playParityGame({
      get error() { return engine.error; },
      async command(body, timeout) {
        const clockMs = clock;
        clock += 100;
        const response = await engine.command({ ...body, clockMs }, timeout);
        const { operation, role, request } = body;
        if (operation === 'apply' || operation === 'create') {
          assert.equal(response.code, 'ACCEPTED', response.error);
          if (operation === 'create') checkDraws(response.draws, 0, seed, true);
          else counter = checkDraws(response.draws, counter, seed);
          events.push({ clockMs, actor: role ?? null, request: request ?? null });
          const { record, keyframe } = response.format4 ?? {};
          original.push({ record: record && JSON.parse(record), keyframe: keyframe && JSON.parse(keyframe),
            values: response.draws.map(draw => draw.value) });
        } else if (operation === 'load') assert.deepEqual(response.draws, []);
        return response;
      },
    }, seed);
    assert.ok(result.completed, result.error ?? result.failureCode);
    await engine.finish();
  } finally {
    if (!engine.finishing) await engine.close();
  }
  // Annotate the policy run in an isolated instrumented JVM. Check every face and public record
  // against the original before sealing either file.
  await adapter(['capture', directory], JSON.stringify(events));
  const { sha256 } = await readCorpus(directory, original);
  await writeFile(join(directory, 'manifest.json'), JSON.stringify({ schema: 1, seed, sha256 }) + '\n', { flag: 'wx' });
}

async function run([mode, path, warmup = '0', trials = '0', ...extra]) {
  assert.ok(['capture', 'read', 'replay'].includes(mode) && !extra.length
    && [warmup, trials].every(value => /^(0|[1-9]\d?)$/.test(value)),
  'Expected read [DIR] | capture NEW_DIR | replay [DIR [WARMUP TRIALS]]');
  const directory = path ?? corpus;
  if (mode === 'capture') {
    assert.ok(path, 'Specify a new output directory');
    await capture(directory);
  }
  const summary = await readCorpus(directory);
  if (mode !== 'read') {
    const replay = JSON.parse(await adapter(['replay', directory, warmup, trials]));
    assert.equal(replay.decisions, summary.decisions);
    assert.equal(replay.draws, summary.draws);
    Object.assign(summary, replay);
  }
  console.log(JSON.stringify(summary));
}

if (import.meta.main) {
  try {
    await run(process.argv.slice(2));
  } catch (error) {
    console.error(error.stderr || error.message);
    process.exitCode = 1;
  }
}
