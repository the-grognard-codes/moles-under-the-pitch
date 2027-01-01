import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { cp, mkdir, readFile, stat, writeFile } from 'node:fs/promises';
import { delimiter, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { fingerprints } from './baseline.mjs';

const fixtures = fileURLToPath(new URL('./fixtures/teams/', import.meta.url));
const operations = ['list', 'load', 'edit', 'validate', 'catalog', 'prepare', 'join'];
const scenarios = [0, 1, 2, 3];
const sampleCount = scenarios.length * 60;
const metric = operation => `teams.${operation}.meanOfScenarioMedians`;

export const teamMetrics = Object.fromEntries(operations.map(operation =>
  [metric(operation), { unit: 'ms' }]));

// JSON.stringify visits nested objects too. Keep arrays and stored document strings exact.
function sortObjectFields(_key, value) {
  if (value === null || typeof value !== 'object' || Array.isArray(value)) return value;
  return Object.fromEntries(Object.keys(value).sort().map(key => [key, value[key]]));
}

export function readTeamMeasurement(stdout, slowdown = false) {
  const prefix = 'TEAM_PROBE ';
  const rows = stdout.split(/\r?\n/u).filter(line => line.startsWith(prefix));
  assert.equal(rows.length, 1, 'Expected one team probe result');
  const result = JSON.parse(rows[0].slice(prefix.length));
  assert.equal(result.warmup, 800, 'Unexpected team probe warmup count');
  assert.equal(result.slowdown, slowdown, 'Unexpected team probe delay');
  assert.deepEqual(result.observations.map(row => row.scenario), scenarios, 'Missing team probe scenarios');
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
    // The probe cycles through scenarios in order after 800 warmup iterations.
    const medians = scenarios.map(scenario => {
      const sorted = samples.filter((_, index) => index % scenarios.length === scenario).sort((a, b) => a - b);
      const middle = sorted.length / 2;
      return (sorted[middle - 1] + sorted[middle]) / 2;
    });
    values[metric(operation)] = medians.reduce((sum, value) => sum + value, 0) / medians.length / 1e6;
  }
  const fingerprint = createHash('sha256').update(JSON.stringify(result.observations, sortObjectFields)).digest('hex');
  return { values, fingerprint, result };
}

// #831 changes only the private format number and appends the fixed exhibition configuration.
// Pin the complete four-scenario observations, including the exact eight stored document strings.
const configuredTeams = 'e252f4aa3cc0927eef334774136529f6c99e916a532ad33f7d4fb3f656452002';

export function checkedTeamSample(configured, sample) {
  if (!configured && sample.fingerprint !== configuredTeams) return sample;
  assert.ok(configured && sample.fingerprint === configuredTeams, 'Unexpected match configuration in team probe');
  return { ...sample, sourceFingerprint: sample.fingerprint, fingerprint: fingerprints.teams };
}

function jdk(name) {
  const command = process.platform === 'win32' ? name + '.exe' : name;
  return process.env.JAVA_HOME ? join(process.env.JAVA_HOME, 'bin', command) : command;
}

async function teamClasspath(cwd, classes) {
  const dependencies = (await readFile(join(cwd, 'ffb-server/target/comparison-dependencies.txt'), 'utf8')).trim();
  assert.ok(dependencies, 'Missing dependencies for the compiled server');
  const moduleClasses = ['ffb-server', 'ffb-common', 'ffb-match-worker', 'ffb-teams', 'ffb-teams-bb2025']
    .map(module => join(cwd, module, 'target/classes'));
  return [classes, ...moduleClasses, dependencies].join(delimiter);
}

async function compileTeamProbe({ cwd, dir, run }) {
  const classes = join(dir, 'team-classes');
  await mkdir(classes);
  await run(jdk('javac'), ['--release', '21', '-cp', await teamClasspath(cwd, classes), '-d', classes,
    join(fixtures, 'TeamPerformanceProbe.java')], { cwd, log: join(dir, 'teams-compile.log') });
}

export async function prepareTeamProbes(checkouts) {
  for (const checkout of Object.values(checkouts)) await compileTeamProbe(checkout);
}

export async function captureTeams({ cwd, dir, run, buildDir, slowdown = false }) {
  const configured = await stat(join(cwd, 'ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchConfiguration.java'))
    .then(file => file.isFile(), error => {
      if (error.code === 'ENOENT') return false;
      throw error;
    });
  const classes = join(dir, 'team-classes');
  if (buildDir) {
    // The trial sandbox cannot access the build logs or change subsequent trials' classes.
    await cp(join(buildDir, 'team-classes'), classes, { recursive: true, force: false, errorOnExist: true });
  } else {
    // Standalone smoke checks have only one checkout and no comparison build directory.
    await compileTeamProbe({ cwd, dir, run });
  }
  const classpath = await teamClasspath(cwd, classes);
  const stdout = await run(jdk('java'), ['-Xbatch', '-Xms768m', '-Xmx768m', '-XX:+UseG1GC',
    '-Duser.timezone=UTC', '-Duser.language=en', '-Duser.country=US', '-cp', classpath,
    'com.fumbbl.ffb.server.match.TeamPerformanceProbe', fixtures, String(slowdown)],
  { cwd, log: join(dir, 'teams-run.log') });
  const { values, fingerprint, result } = readTeamMeasurement(stdout, slowdown);
  await writeFile(join(dir, 'teams.json'), JSON.stringify({
    ...result, values, fingerprint,
    scope: 'In-process browser/catalog adapters and V2 preparation service with synthetic in-memory storage',
  }, null, 2) + '\n', { flag: 'wx' });
  return checkedTeamSample(configured, { values, fingerprint });
}
