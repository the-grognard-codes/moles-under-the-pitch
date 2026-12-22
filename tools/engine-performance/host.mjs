import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { createWriteStream } from 'node:fs';
import { mkdir, readFile, statfs, writeFile } from 'node:fs/promises';
import { availableParallelism, cpus, homedir, release, totalmem } from 'node:os';
import { join, delimiter, dirname } from 'node:path';
import { finished } from 'node:stream/promises';
import { checkRevision, checkout } from './revisions.mjs';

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

export function validateHost(host, storage) {
  const expected = {
    cpu: /\bRyzen 7 5700X\b/, kernel: /microsoft-standard-WSL2/i,
    os: /^Ubuntu 26\.04\.1\b/, node: /^26\.7\.0$/, filesystem: /^ext[24]$/,
    maven: /Apache Maven 3\.9\.9\b/, java: /Temurin-21\.0\.11\+10\b/,
    mavenJava: /^Java version: 21\.0\.11, vendor: Eclipse Adoptium/,
    ...(storage ? { compose: /^v?5\.8\.1$/ } : {}),
  };
  const differences = Object.entries(expected).filter(([key, regex]) => !regex.test(host[key])).map(([key]) => key);
  if (host.cores !== 16 || !Number.isFinite(host.memoryMiB) || Math.abs(host.memoryMiB - 20002) > 2) differences.push('CPU count or memory');
  assert.ok(!differences.length, 'Outside the qualified desktop environment: ' + differences.join(', '));
}

export async function inspectHost(dir, storage, run) {
  const os = await readFile('/etc/os-release', 'utf8');
  const mvn = (await run('mvn', ['--version'], { cwd: dir })).replace(/\x1b\[[0-9;]*m/g, '');
  const java = (await run('java', ['--version'], { cwd: dir })).split('\n');
  return {
    cpu: cpus()[0]?.model, cores: availableParallelism(), memoryMiB: Math.floor(totalmem() / 1048576),
    kernel: release(), os: os.match(/^PRETTY_NAME="([^"]+)"/m)?.[1],
    filesystem: (await statfs(dir)).type === 0xef53 ? 'ext4' : 'other',
    node: process.versions.node, maven: mvn.split('\n')[0], java: java[1],
    mavenJava: mvn.split('\n').find(line => line.startsWith('Java version:'))?.split(', runtime:')[0],
    compose: storage ? (await run('docker', ['compose', 'version', '--short'])).trim() : undefined,
  };
}

export async function prepare(cwd, revision, dir, storage, run, cache) {
  await checkout(cwd, revision, run, cache);
  await mkdir(join(cwd, '.tools'), { recursive: true });
  await run('mvn', ['-B', '-ntp', '-pl', 'ffb-server', '-am', 'test-compile', 'dependency:build-classpath',
    '-DexcludeGroupIds=com.fumbbl.ffb', '-Dmdep.outputFile=target/comparison-dependencies.txt'],
  { cwd, log: join(dir, 'build.log') });
  const dependencies = (await readFile(join(cwd, 'ffb-server/target/comparison-dependencies.txt'), 'utf8')).trim();
  const modules = ['ffb-server/target/test-classes', 'ffb-server/target/classes', 'ffb-common/target/classes'];
  const pom = await readFile(join(cwd, 'pom.xml'), 'utf8');
  if (pom.includes('<module>ffb-match-worker</module>')) modules.push('ffb-match-worker/target/classes');
  await writeFile(join(cwd, '.tools/training-classpath.txt'),
    [...modules.map(path => join(cwd, path)), dependencies].join(delimiter) + '\n');
  if (storage) {
    await run('npm', ['ci', '--prefix', 'browser-client'], { cwd, log: join(dir, 'npm.log') });
    const compose = await readFile(join(cwd, 'tools/diagnostics/storage-gate/compose.yaml'), 'utf8');
    assert.ok(compose.includes('image: mariadb:11.8.9@sha256:2439dcd7d14010ecd1ff7a4e1c5abe8e208c34fe35290744deeeaac3569043c3'),
      'MariaDB image changed');
    const browser = await run(process.execPath, ['--input-type=module', '-e',
      "import {chromium} from 'playwright'; const b = await chromium.launch({executablePath:process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH}); console.log(b.version()); await b.close()"],
    { cwd: join(cwd, 'browser-client'), log: join(dir, 'chromium.log') });
    assert.equal(browser.trim(), '151.0.7922.34', 'Chromium version changed');
  }
  await checkRevision(cwd, revision, run);
}
