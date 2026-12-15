import { execFileSync, spawn } from 'node:child_process';
import { createHash, randomBytes, randomUUID } from 'node:crypto';
import { closeSync, copyFileSync, mkdirSync, mkdtempSync, openSync, readFileSync, rmSync, statSync, unlinkSync, writeFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { verifiedAcceptanceAdc } from '../../acceptance-local-server.mjs';
import { checkContainer, histogram, readTimings, readEvents, save, withCleanup } from './collect.mjs';
import { origin, startProxy } from './proxy.mjs';
import { report, preflight, preflightLoad } from './report.mjs';

const [mode, duration] = process.argv.slice(2);
const minutes = mode === 'sustained' ? Number(duration) : 15;
if (!['preflight', 'smoke', 'sustained'].includes(mode) || !Number.isSafeInteger(minutes) || minutes < 15 || minutes > 1440)
  throw Error('Usage from repository root: node tools/diagnostics/integrated-soak/run.mjs preflight | smoke | sustained MINUTES (>=15)');
process.umask(0o077);
mkdirSync('.tools', { recursive: true });
const dir = mkdtempSync(resolve('.tools/soak-'));
console.log('Local evidence', dir);
const project = 'ffb-soak-' + randomBytes(8).toString('hex');
const credentials = join(dir, 'credentials');
const control = join(dir, 'control');
const serverLog = join(dir, 'server.log');
writeFileSync(serverLog, '', { flag: 'wx' });
for (const sub of [credentials, control, join(dir, 'heap'), join(dir, 'backup'), join(dir, 'preflight')]) mkdirSync(sub);
const env = { ...process.env, SOAK_DIR: dir, COMPOSE_PROJECT_NAME: project,
  M6_ADC_FILE: await verifiedAcceptanceAdc(), M6_DB_PASSWORD_FILE: join(credentials, 'db'),
  M6_DB_ROOT_PASSWORD_FILE: join(credentials, 'root') };
const command = (file, args, options = {}) => execFileSync(file, args, {
  encoding: 'utf8', windowsHide: true, maxBuffer: 64 * 1024 * 1024, ...options })?.trim();
const docker = (...args) => command('docker', args);
const compose = (...args) => command('docker', ['compose', '-p', project, '-f',
  'tools/diagnostics/integrated-soak/compose.yaml', ...args], { env, stdio: 'inherit' });
const name = service => project + '-' + service + '-1';
const inspect = service => JSON.parse(docker('inspect', name(service)))[0];
const java = (...args) => docker('exec', name('server'), 'jcmd', '1', ...args);
const sql = query => docker('exec', name('database'), 'sh', '-ec',
  'MYSQL_PWD=$(cat /run/secrets/db_password) exec mariadb -u ffb_m6_runtime -NB ffb_local -e "$1"', 'sql', query);
const json = path => JSON.parse(readFileSync(path, 'utf8'));
const metadata = { mode, minutes, project, node: process.version, heapMiB: 768, coaches: 2, spectators: 3,
  revision: command('git', ['rev-parse', 'HEAD']), dirty: !!command('git', ['status', '--porcelain']),
  compose: docker('compose', 'version', '--short'), docker: docker('version', '--format', '{{.Server.Version}}') };
const persist = () => save(dir, 'run.json', metadata);
let proxy;
function mint() {
  const uid = role => 'acceptance-' + role + '-' + randomUUID();
  const batch = (file, first, second) => {
    compose('--profile', 'tokens', 'run', '--rm', '--no-deps', 'token-mint',
      '/output/' + file, uid(first), uid(second), uid('spectator'));
    const path = join(credentials, file);
    const value = json(path);
    unlinkSync(path);
    return value;
  };
  const players = batch('players.json', 'home', 'away');
  const extra = batch('viewers.json', 'spectator', 'spectator');
  save(credentials, 'tokens.json', { ...players, spectator2: extra.home, spectator3: extra.away });
}

async function play(out, check) {
  const tokens = join(credentials, 'tokens.json');
  let fd;
  await withCleanup(metadata, async () => {
    mint();
    fd = openSync(join(out, 'driver.log'), 'w');
    const child = spawn(process.execPath, ['browser-client/test/integrated-soak.mjs', '--origin', origin,
      '--proxy', proxy.url, '--output', out, '--control', control, '--tokens', tokens, '--minutes', String(minutes),
      ...(check ? ['--preflight'] : [])], { stdio: check ? ['ignore', fd, fd, 'ipc'] : ['ignore', fd, fd], windowsHide: true,
        timeout: (check ? 5 : minutes + 5) * 60_000 });
    await new Promise((ok, fail) => {
      // The reply may precede the worker's timing line on the shared mount.
      if (check) child.on('message', async attempt => {
        try {
          let verdict;
          for (let read = 0; read < 3; read++) {
            if (read) await sleep(250);
            verdict = preflightLoad(attempt, readTimings(dir, { live: true }));
            if (verdict !== 'missing') break;
          }
          if (child.connected) child.send({ requestId: attempt.requestId, verdict });
        } catch {
          child.kill();
          fail(Error('Unable to verify preflight load telemetry'));
        }
      });
      child.on('error', fail);
      child.on('close', code => code === 0 ? ok() : fail(Error('Browser workload failed. See local driver.log')));
    });
  }, {
    driverLog: () => { if (fd !== undefined) closeSync(fd); },
    tokens: () => rmSync(tokens, { force: true }),
    serverLog: () => { if (check) copyFileSync(serverLog, join(out, 'server.log')); },
  });
}

function census(out, dump) {
  const started = Date.now();
  const rows = histogram(java('GC.class_histogram'));
  const ended = Date.now();
  const timings = readTimings(out);
  const last = timings.reduce((max, t) => t.fullTime || t.recoveryRestoreMs > 0 ? Math.max(max, t.serverEndUtcMs) : max, 0);
  save(out, 'census.json', { started, ended, lastCompletionOrRestore: last, rows });
  if (started - last < 10_000) throw Error('Heap census too close to completion or restore');
  if (!dump) return;
  java('GC.heap_dump', '/heap/end.hprof');
  metadata.dumpBytes = statSync(join(dir, 'heap/end.hprof')).size;
}

await withCleanup(metadata, async () => {
  for (const file of [env.M6_DB_PASSWORD_FILE, env.M6_DB_ROOT_PASSWORD_FILE])
    writeFileSync(file, randomBytes(24).toString('hex'), { flag: 'wx' });
  command(process.execPath, ['deployment/firebase/scripts/assemble.mjs', '--environment', 'local-dev'], { stdio: 'inherit' });
  const root = resolve('deployment/firebase/hosting');
  metadata.browserBuild = createHash('sha256').update(readFileSync(join(root, 'assets/game/game.js'))).digest('hex');
  compose('build', 'server');
  compose('up', '-d', '--wait', 'database');
  checkContainer(inspect('database'), project, 'database');
  compose('--profile', 'bootstrap', 'run', '--rm', 'schema-bootstrap');
  compose('up', '-d', '--wait', '--no-build', 'server');
  metadata.serverBuild = checkContainer(inspect('server'), project, 'server');
  metadata.database = sql('SELECT VERSION()');
  metadata.schemaMarker = Number(sql('SELECT version FROM ffb_local_schema'));
  metadata.runtime = json(join(control, 'ready.json'));
  if (metadata.schemaMarker !== 14 || metadata.runtime.schemaMarker !== 14 ||
    metadata.runtime.maxHeapBytes !== 768 * 1024 ** 2) throw Error('Wrong schema or JVM');
  java('VM.version');
  persist();
  proxy = await startProxy(root);
  const check = join(dir, 'preflight');
  await play(check, true);
  const format = () => sql('SELECT DISTINCT storage_version FROM compact_state');
  if (format() !== '4' || !preflight(readEvents(check), readTimings(check)))
    throw Error('Missing format-4 gameplay, abandonment or server telemetry');
  metadata.preflight = true;
  persist();
  console.log('Preflight passed');
  if (mode !== 'preflight') {
    await sleep(11_000);
    copyFileSync(serverLog, join(check, 'server.log'));
    census(check, false);
    await withCleanup(metadata, async () => {
      await play(dir, false);
      metadata.exited = true;
      const build = readEvents(dir).find(e => e.event === 'browser-build');
      metadata.browserVersion = build.browserVersion;
      metadata.restoreEvery = build.restoreEvery;
    }, {
      quiet: () => sleep(11_000),
      format: () => { metadata.format = Number(format()); },
      records: () => writeFileSync(join(dir, 'records.tsv'),
        sql('SELECT match_id, revision, keyframe IS NOT NULL FROM compact_record ORDER BY match_id,revision')),
      census: () => census(dir, true),
    });
  }
}, {
  proxy: () => proxy?.close(),
  health: () => {
    if (metadata.serverBuild) {
      const state = inspect('server');
      metadata.restarts = state.RestartCount;
      // ExitOnOutOfMemoryError also covers JVM exhaustion below Docker's memory limit.
      metadata.oom = state.State.OOMKilled || state.State.ExitCode === 3;
      metadata.healthy = checkContainer(state, project, 'server') === metadata.serverBuild
        && !!checkContainer(inspect('database'), project, 'database');
    }
  },
  teardown: () => compose('down', '--volumes', '--rmi', 'local'),
  dbPassword: () => rmSync(env.M6_DB_PASSWORD_FILE, { force: true }),
  rootPassword: () => rmSync(env.M6_DB_ROOT_PASSWORD_FILE, { force: true }),
  // A failed token-mint can leave either intermediate file behind.
  players: () => rmSync(join(credentials, 'players.json'), { force: true }),
  viewers: () => rmSync(join(credentials, 'viewers.json'), { force: true }),
  persist,
  report: () => { if (mode !== 'preflight' && !report(dir)) process.exitCode = 1; },
});
