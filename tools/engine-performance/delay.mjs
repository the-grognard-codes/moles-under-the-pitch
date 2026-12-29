import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { delimiter, join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { teamMetrics } from './teams.mjs';

// The targets are the timings whose windows contain the delay. Other metrics
// (including any incidental slowdowns) cannot qualify a missed injection.
export const targets = {
  replay: ['decisionP50'],
  training: ['1/1/1', '1/2/50', '2/1/50'],
  storage: ['earlyOrdinaryWriteP99', 'lateOrdinaryWriteP99'],
  restore: ['earlyNativeRestoreP99', 'lateNativeRestoreP99'],
  teams: Object.keys(teamMetrics),
};

export async function delayedCapture(name, delayed, settings, capture, options) {
  if (name === 'teams') return capture({ ...options, slowdown: delayed });
  const ms = delayed ? settings.delaysMs[name] : 0;
  const { cwd, dir, run } = options;
  const dependencies = await readFile(join(cwd, 'ffb-server/target/comparison-dependencies.txt'), 'utf8');
  const buddy = dependencies.trim().split(delimiter).find(file => /\/byte-buddy-[\d.]+\.jar$/.test(file));
  assert.ok(buddy, 'Missing Byte Buddy for delay control');
  const classes = join(dir, 'delay-classes');
  const jar = join(dir, 'delay.jar');
  const manifest = join(dir, 'delay.mf');
  const log = join(dir, 'calls.log');
  await mkdir(classes);
  await writeFile(manifest, 'Premain-Class: com.fumbbl.ffb.performance.DelayAgent\nClass-Path: ' + pathToFileURL(buddy).href + '\n');
  await run('javac', ['--release', '21', '-cp', buddy, '-d', classes, join(import.meta.dirname, 'fixtures/DelayAgent.java')],
    { cwd, log: join(dir, 'delay-compile.log') });
  await run('jar', ['--create', '--file', jar, '--manifest', manifest, '-C', classes, '.'],
    { cwd, log: join(dir, 'delay-package.log') });
  const env = { JAVA_TOOL_OPTIONS: '"-javaagent:' + jar + '=' + name + ',' + ms * 1e6 + '"', MUTP_DELAY_LOG: log };
  const sample = await capture({ ...options, run: (file, args, opts) => run(file, args, { ...opts, env }) });
  const calls = (await readFile(log, 'utf8').catch(() => '')).trim().split('\n').map(Number);
  assert.ok(calls.every(n => Number.isSafeInteger(n) && n > 0), 'No verified delay for ' + name);
  return { ...sample, delayCalls: calls };
}
