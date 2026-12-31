import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { createWriteStream } from 'node:fs';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { availableParallelism, cpus, homedir, loadavg, release, totalmem } from 'node:os';
import { join, delimiter, dirname } from 'node:path';
import { finished } from 'node:stream/promises';
import { checkRevision } from './revisions.mjs';

export function commandRunner(home, work) {
  // No inherited GitHub tokens, Git config, SSH agent, cloud or provider settings.
  const env = { HOME: home, LANG: 'C.UTF-8', PATH: process.env.PATH, GIT_CONFIG_NOSYSTEM: '1',
    GIT_TERMINAL_PROMPT: '0', GIT_CONFIG_GLOBAL: '/dev/null', MAVEN_OPTS: '-Duser.home=' + home,
    PLAYWRIGHT_BROWSERS_PATH: process.env.PLAYWRIGHT_BROWSERS_PATH ?? join(homedir(), '.cache/ms-playwright') };
  if (process.env.JAVA_HOME) env.JAVA_HOME = process.env.JAVA_HOME;
  return async (file, args, { cwd, log, allowFailure, env: overrides } = {}) => {
    const sink = log && createWriteStream(log, { flags: 'wx' });
    const written = sink && finished(sink);
    const isolated = work && file !== 'git';
    const command = isolated ? ['bash', join(import.meta.dirname, 'isolate.sh'), work, dirname(log), file, ...args] : [file, ...args];
    const child = spawn(command[0], command.slice(1), { cwd, env: { ...env, ...overrides }, stdio: ['ignore', 'pipe', 'pipe'] });
    let output = '', diagnostic = '';
    const done = new Promise((resolve, reject) => {
      child.once('error', reject);
      child.once('close', (code, signal) => {
        if (code === 0 || (allowFailure && !signal)) resolve();
        else reject(Error(file + ' exited ' + (signal ?? code) + (log ? ' (see ' + log + ')' : ' ' + diagnostic.trim())));
      });
    });
    child.stdout.setEncoding('utf8');
    child.stdout.on('data', part => { output += part; });
    if (sink) {
      child.stdout.pipe(sink, { end: false });
      child.stderr.pipe(sink, { end: false });
      written.catch(() => child.kill());
    } else child.stderr.on('data', part => { diagnostic = (diagnostic + part).slice(-500); });
    try { await done; } finally {
      sink?.end();
      await written;
    }
    return output;
  };
}

export const desktop = {
  cpu: 'AMD Ryzen 7 5700X 8-Core Processor', cores: 16, memoryMiB: 30988,
  os: 'Ubuntu 26.04.1 LTS', kernel: '7.0.0-56-generic', filesystem: 'ext4',
  node: '26.7.0', maven: 'Apache Maven 3.9.9', java: 'Temurin-21.0.11+10',
  mavenJava: 'Java version: 21.0.11, vendor: Eclipse Adoptium', compose: '5.8.1',
};
export const storageRuntime = {
  chromium: '151.0.7922.34', database: '11.8.9',
  image: 'mariadb:11.8.9@sha256:2439dcd7d14010ecd1ff7a4e1c5abe8e208c34fe35290744deeeaac3569043c3',
};

export function validateHost(host) {
  const differences = Object.entries(desktop).filter(([key, value]) => host[key] !== value)
    .map(([key, value]) => key + ' (expected ' + value + ')');
  if (!Array.isArray(host.loadAverage) || host.loadAverage.length !== 3 || !host.loadAverage.every(Number.isFinite)) {
    differences.push('loadAverage unavailable');
  }
  if (!host.databaseDrive) differences.push('databaseDrive unavailable');
  if (host.runningContainers !== 0) differences.push('runningContainers (expected idle Docker)');
  assert.ok(!differences.length, 'Outside the qualified desktop environment: ' + differences.join(', '));
}

// MariaDB's anonymous volume lives under Docker's data root. Read the mount table
// without traversing root-only Docker directories or publishing paths or serials.
export async function databaseDrive(run) {
  const data = (await run('docker', ['info', '--format', '{{.DockerRootDir}}'])).trim();
  assert.ok(data.startsWith('/'));
  const volume = join(data, 'volumes') + '/';
  const mounts = JSON.parse(await run('findmnt', ['--json', '--list', '--output', 'TARGET,MAJ:MIN'])).filesystems;
  const mount = mounts.filter(row => row.target === '/' || volume.startsWith(row.target + '/'))
    .sort((a, b) => b.target.length - a.target.length)[0];
  const device = mount['maj:min'];
  assert.match(device, /^\d+:\d+$/);
  const disks = (await run('lsblk', ['-snro', 'KNAME,TYPE', '/dev/block/' + device])).trim().split('\n')
    .filter(line => /^[-\w]+ disk$/.test(line)).map(line => line.split(' ')[0]);
  assert.ok(disks.length);
  return disks.sort().join(', ');
}

export async function inspectHost(dir, run) {
  const os = await readFile('/etc/os-release', 'utf8');
  const query = (file, args) => run(file, args, { cwd: dir }).then(value => value.trim(), () => 'unavailable');
  const names = await query('docker', ['ps', '--format', '{{.Names}}']);
  if (names && names !== 'unavailable') console.error('Stop running containers:', names.split('\n').join(', '));
  const mvn = (await query('mvn', ['--version'])).replace(/\x1b\[[0-9;]*m/g, '');
  const java = await query('java', ['--version']);
  return {
    cpu: cpus()[0]?.model.trim() ?? 'unavailable', cores: availableParallelism(), memoryMiB: Math.floor(totalmem() / 1048576),
    kernel: release(), os: os.match(/^PRETTY_NAME="([^"]+)"/m)?.[1] ?? 'unavailable',
    filesystem: await query('findmnt', ['-nro', 'FSTYPE', '-T', dir]),
    node: process.versions.node, maven: mvn.split('\n')[0].split(' (')[0],
    java: java.split('\n')[1]?.split(' (')[0].replace(/^OpenJDK Runtime Environment /, '') ?? 'unavailable',
    mavenJava: mvn.split('\n').find(line => line.startsWith('Java version:'))?.split(', runtime:')[0] ?? 'unavailable',
    compose: (await query('docker', ['compose', 'version', '--short'])).replace(/^v/, ''),
    runningContainers: names === 'unavailable' ? null : names.split('\n').filter(Boolean).length,
    databaseDrive: await databaseDrive(run).catch(() => null), loadAverage: loadavg(),
  };
}

export async function prepare(cwd, revision, dir, storage, run) {
  await mkdir(join(cwd, '.tools'), { recursive: true });
  await run('mvn', ['-B', '-ntp', '-pl', 'ffb-server', '-am', 'test-compile', 'dependency:build-classpath',
    '-DexcludeGroupIds=com.fumbbl.ffb', '-Dmdep.outputFile=target/comparison-dependencies.txt'],
  { cwd, log: join(dir, 'build.log') });
  const dependencies = (await readFile(join(cwd, 'ffb-server/target/comparison-dependencies.txt'), 'utf8')).trim();
  const modules = ['ffb-server/target/test-classes', 'ffb-server/target/classes', 'ffb-common/target/classes'];
  const pom = await readFile(join(cwd, 'pom.xml'), 'utf8');
  if (pom.includes('<module>ffb-match-worker</module>')) modules.push('ffb-match-worker/target/classes');
  if (pom.includes('<module>ffb-teams</module>')) modules.push('ffb-teams/target/classes');
  if (pom.includes('<module>ffb-teams-bb2025</module>')) modules.push('ffb-teams-bb2025/target/classes');
  await writeFile(join(cwd, '.tools/training-classpath.txt'),
    [...modules.map(path => join(cwd, path)), dependencies].join(delimiter) + '\n');
  if (storage) {
    await run('npm', ['ci', '--prefix', 'browser-client'], { cwd, log: join(dir, 'npm.log') });
    const compose = await readFile(join(cwd, 'tools/diagnostics/storage-gate/compose.yaml'), 'utf8');
    assert.ok(compose.includes('image: ' + storageRuntime.image),
      'MariaDB image changed');
    const browser = await run(process.execPath, ['--input-type=module', '-e',
      "import {chromium} from 'playwright'; const b = await chromium.launch({executablePath:process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH}); console.log(b.version()); await b.close()"],
    { cwd: join(cwd, 'browser-client'), log: join(dir, 'chromium.log') });
    assert.equal(browser.trim(), storageRuntime.chromium, 'Chromium version changed');
  }
  await checkRevision(cwd, revision, run);
}
