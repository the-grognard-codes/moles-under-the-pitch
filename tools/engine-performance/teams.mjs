import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { delimiter, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const fixtures = fileURLToPath(new URL('./fixtures/teams/', import.meta.url));
const operations = ['list', 'load', 'edit', 'validate', 'catalog', 'prepare', 'join'];
const sampleCount = 240;
const slowdownNanos = 1_000_000;
const metric = operation => `teams.${operation}.p50`;

export const teamMetrics = Object.fromEntries(operations.map(operation => [metric(operation), { unit: 'ms', baseline: null }]));

export function readTeamMeasurement(stdout, slowdown = false) {
  const prefix = 'TEAM_PROBE ';
  const rows = stdout.split(/\r?\n/u).filter(line => line.startsWith(prefix));
  assert.equal(rows.length, 1, 'Expected one team probe result');
  const result = JSON.parse(rows[0].slice(prefix.length));
  assert.equal(result.warmup, 800, 'Unexpected team probe warmup count');
  assert.equal(result.delayNanos, slowdown ? slowdownNanos : 0, 'Unexpected team probe delay');
  assert.deepEqual(result.observations.map(row => row.scenario), [0, 1, 2, 3], 'Missing team probe scenarios');
  for (const row of result.observations) {
    for (const field of ['list', 'load', 'edit', 'savedBytes', 'validation', 'catalog', 'preparation',
      'preparationBytes', 'join', 'joinedBytes']) {
      assert.ok(row[field], `Missing ${field} in team probe scenario ${row.scenario}`);
    }
  }
  assert.deepEqual(Object.keys(result.nanos).sort(), [...operations].sort(), 'Unexpected team operation set');
  const values = {};
  for (const operation of operations) {
    const samples = result.nanos[operation];
    assert.ok(Array.isArray(samples) && samples.length === sampleCount &&
      samples.every(value => Number.isSafeInteger(value) && value > 0), `Invalid samples for team ${operation}`);
    const sorted = [...samples].sort((a, b) => a - b);
    values[metric(operation)] = sorted[Math.ceil(samples.length / 2) - 1] / 1e6;
  }
  const fingerprint = createHash('sha256').update(JSON.stringify(result.observations)).digest('hex');
  return { values, fingerprint, result };
}

export async function captureTeams({ cwd, dir, run, slowdown = false }) {
  const dependencies = (await readFile(join(cwd, 'ffb-server/target/comparison-dependencies.txt'), 'utf8')).trim();
  assert.ok(dependencies, 'Missing dependencies for the compiled server');
  const classes = join(dir, 'team-classes');
  await mkdir(classes, { recursive: true });
  const moduleClasses = ['ffb-server', 'ffb-common', 'ffb-match-worker']
    .map(module => join(cwd, module, 'target/classes'));
  const classpath = [classes, ...moduleClasses, dependencies].join(delimiter);
  const jdk = name => {
    const command = process.platform === 'win32' ? name + '.exe' : name;
    return process.env.JAVA_HOME ? join(process.env.JAVA_HOME, 'bin', command) : command;
  };
  await run(jdk('javac'), ['--release', '21', '-cp', classpath, '-d', classes,
    join(fixtures, 'TeamPerformanceProbe.java')], { cwd, log: join(dir, 'teams-compile.log') });
  const stdout = await run(jdk('java'), ['-Xbatch', '-Xms768m', '-Xmx768m', '-XX:+UseG1GC',
    '-Duser.timezone=UTC', '-Duser.language=en', '-Duser.country=US', '-cp', classpath,
    'com.fumbbl.ffb.server.match.TeamPerformanceProbe', fixtures, slowdown ? String(slowdownNanos) : '0'],
  { cwd, log: join(dir, 'teams-run.log') });
  const { values, fingerprint, result } = readTeamMeasurement(stdout, slowdown);
  await writeFile(join(dir, 'teams.json'), JSON.stringify({
    ...result, values, fingerprint,
    scope: 'In-process browser/catalog adapters and V2 preparation service with synthetic in-memory storage',
  }, null, 2) + '\n', { flag: 'wx' });
  return { values, fingerprint };
}
