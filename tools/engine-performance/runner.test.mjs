import assert from 'node:assert/strict';
import { copyFile, mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import test from 'node:test';

import { compare, preview } from './cli.mjs';
import { delayedCapture } from './delay.mjs';
import { checkHarnesses, checkedStockSample, reviewedStock } from './harness.mjs';
import { commandRunner, databaseDrive, desktop, inspectHost, validateHost } from './host.mjs';
import { checkRevision, checkout, fetchRevisions, remeasurements, resolveNamed, resolvePlan } from './revisions.mjs';
import { followUpCommands, markdown, verdictOf } from './report.mjs';
import { stockFingerprints, storageFingerprint } from './storage.mjs';

const repo = { full_name: 'the-grognard-codes/moles-under-the-pitch' };
const base = { sha: 'b'.repeat(40), repo, ref: 'release' };
const head = { sha: 'a'.repeat(40), repo };
const ancestor = 'c'.repeat(40);
const request = async path => {
  if (path.startsWith('/pulls/')) return { state: 'open', base, head };
  assert.equal(path, '/compare/' + base.sha + '...' + head.sha + '?per_page=1');
  return { merge_base_commit: { sha: ancestor } };
};

async function temporary(t) {
  const root = await mkdtemp(join(tmpdir(), 'runner-test-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  return root;
}

const host = { cpu: 'AMD Ryzen 7 5700X 8-Core Processor', cores: 16, memoryMiB: 30988, kernel: '7.0.0-56-generic',
  os: 'Ubuntu 26.04.1 LTS', node: '26.7.0', filesystem: 'ext4', maven: 'Apache Maven 3.9.9',
  mavenJava: 'Java version: 21.0.11, vendor: Eclipse Adoptium', java: 'Temurin-21.0.11+10',
  compose: '5.8.1', databaseDrive: 'nvme0n1', loadAverage: [0.1, 0.2, 0.3], runningContainers: 0 };
const settings = { pairs: 2, rule: { percent: 10, requiredPairs: 2 }, falseAlarmRate: .05,
  delaysMs: { training: 5000, restore: 10, storage: 10, replay: 1 } };

async function comparison(root, resolve, measurePlan) {
  const path = join(root, 'input.json');
  await writeFile(path, JSON.stringify(settings));
  return compare({ root, resolve, measurePlan, path, inspect: async () => host });
}

test('plans both acceptance profiles with the merge base, not a moving branch tip', async () => {
  for (const [pr, profile, required] of [[862, 'teams', 'teams'], [863, 'worker', 'training'], [901, 'full', 'teams']]) {
    const plan = await resolvePlan(pr, 'auto', request);
    assert.equal(plan.base, ancestor);
    assert.equal(plan.target, base.sha);
    assert.equal(plan.targetBranch, 'release');
    assert.equal(plan.head, head.sha);
    assert.equal(plan.profile, profile);
    assert.equal(plan.deadlineCasesRequired, pr === 863);
    for (const check of ['replay', 'worker', 'storage', 'restore', required]) assert.ok(plan.workloads.includes(check));
  }
  assert.equal((await resolvePlan(862, 'full', request)).workloads.length, 6);
  assert.equal((await resolvePlan(863, 'full', request)).deadlineCasesRequired, true);
  assert.equal((await resolvePlan(863, 'replay', request)).deadlineCasesRequired, false);
  await assert.rejects(resolvePlan(862, 'auto', async () => ({ state: 'open', base, head: { repo: {} } })), /same-repository/);
  await assert.rejects(resolvePlan(863, 'auto', async () => ({ state: 'closed' })), /open PR/);
});

test('changed measurements block only affected workloads and changed worker suites are visible', async t => {
  const root = await temporary(t);
  const repo = join(import.meta.dirname, '../..');
  const plan = await resolvePlan(863, 'full', request);
  const clean = { plan, results: {} };
  await checkHarnesses(clean, repo, repo);
  assert.deepEqual(clean.results, {});
  const paths = new Set(Object.values(clean.harnesses).flatMap(h => Object.keys(h.hashes)));
  for (const path of paths) {
    await mkdir(dirname(join(root, path)), { recursive: true });
    await copyFile(join(repo, path), join(root, path));
  }
  const edit = file => writeFile(join(root, [...paths].find(path => path.endsWith('/' + file))), 'changed');
  const seed = [...paths].find(path => /\/(MatchTurnFixture|SetupSessionMovementTest)\.java$/.test(path));
  assert.ok(seed, 'Storage and restore must hash the active match seed fixture');
  await writeFile(join(root, seed), 'changed');
  for (const other of [repo, root]) {
    const altered = { plan, results: {} };
    await checkHarnesses(altered, other, root);
    for (const name of ['storage', 'restore']) {
      assert.equal(altered.results[name].verdict, 'INCONCLUSIVE');
      if (other === repo) assert.deepEqual(altered.harnesses[name].changed, [seed]);
    }
  }
  await copyFile(join(repo, seed), join(root, seed));
  for (const file of ['RecordedMatch.java', 'engine-replay.mjs']) await edit(file);
  const matched = { plan, results: {} };
  await checkHarnesses(matched, repo, root);
  assert.deepEqual(matched.results, {});
  assert.equal(matched.harnesses.replay.changed.length, 2);
  for (const path of matched.harnesses.replay.changed) {
    assert.equal(matched.harnesses.replay.trusted[path], matched.harnesses.replay.hashes[path].base);
  }
  const reversed = { plan, results: {} };
  await checkHarnesses(reversed, root, repo);
  assert.ok(reversed.harnesses.replay.trusted, 'the trusted driver can also match the newer side of #863');
  await edit('CompactSessionFixture.java');
  const isolated = { plan, results: {} };
  await checkHarnesses(isolated, repo, root);
  assert.deepEqual(Object.keys(isolated.results), ['replay']);
  assert.match(isolated.results.replay.error, /CompactSessionFixture.java/);
  for (const name of plan.workloads) isolated.results[name] ??= { verdict: 'PASS' };
  assert.equal(verdictOf(isolated), 'INCONCLUSIVE');
  for (const file of ['RecordedMatch.java', 'engine-replay.mjs', 'run.mjs', 'OperatingEnvelopeTest.java',
    'BrowserEngineQueueTest.java']) await edit(file);
  await comparison(root, async () => plan, async (plan, dir, report) => checkHarnesses(report, repo, dir));
  const saved = JSON.parse(await readFile(join(root, 'result.json')));
  const text = await readFile(join(root, 'report.md'), 'utf8');
  assert.equal(saved.verdict, 'INCONCLUSIVE');
  for (const name of ['replay', 'training', 'storage', 'restore']) {
    assert.equal(saved.results[name].verdict, 'INCONCLUSIVE');
    for (const path of saved.harnesses[name].changed) assert.ok(text.includes(path));
  }
  assert.equal(saved.harnesses.replay.changed.length, 3);
  assert.equal(saved.results.worker, undefined);
  assert.match(saved.harnesses.worker.changed[0], /BrowserEngineQueueTest.java/);
  assert.match(text, /Review changed worker assertions[\s\S]*BrowserEngineQueueTest.java/);
  await copyFile(join(repo, [...paths].find(path => path.endsWith('/OperatingEnvelopeTest.java'))),
    join(root, [...paths].find(path => path.endsWith('/OperatingEnvelopeTest.java'))));
  await edit('run.sh');
  const controller = { plan, results: {} };
  await checkHarnesses(controller, repo, repo, root);
  for (const name of ['storage', 'restore']) assert.match(controller.results[name].error, /controller/);
  await rm(join(root, saved.harnesses.worker.changed[0]));
  const missing = { plan, results: {} };
  await checkHarnesses(missing, repo, root);
  assert.equal(missing.results.worker.verdict, 'INCONCLUSIVE');
  assert.match(missing.results.worker.error, /Missing harness files .*BrowserEngineQueueTest.java/);
});

// Recreate the three pre-#828 sources in shallow CI checkouts. Only the mock
// setup and transcript constructor changed, including their imports.
function previousSetup(source, indent, afterPlayer, matcher) {
  const setup = [
    'FactoryManager manager = new FactoryManager();',
    'when(server.getFactoryManager()).thenReturn(manager);',
    'when(server.getFactorySource()).thenReturn(server);',
    'when(server.forContext(any())).thenReturn(server);',
    'Map<FactoryType.Factory, INamedObjectFactory> factories = manager.getFactoriesForContext(FactoryType.FactoryContext.APPLICATION, server);',
    'when(server.getFactory(any())).thenAnswer(invocation -> factories.get(invocation.getArgument(0)));',
  ];
  return source.replace('import com.fumbbl.ffb.FieldCoordinate',
    'import com.fumbbl.ffb.FactoryManager;\nimport com.fumbbl.ffb.FactoryType;\n$&')
    .replace(afterPlayer, 'import com.fumbbl.ffb.factory.INamedObjectFactory;\n$&')
    .replace('import com.fumbbl.ffb.server.startup.StartupFixture;\n', '')
    .replace(matcher, 'import static org.mockito.ArgumentMatchers.any;\n$&')
    .replace('new StartupFixture().install(server);', setup.join('\n' + indent));
}

test('only the complete #828 startup adaptation compares with the previous fixtures', async () => {
  const repo = join(import.meta.dirname, '../..');
  const plan = await resolvePlan(892, 'full', request);
  const inspect = async (base, head) => {
    const report = { plan, results: {} };
    await checkHarnesses(report, base, head);
    return report;
  };
  const clean = await inspect(repo, repo);
  const paths = new Set(Object.values(clean.harnesses).flatMap(h => Object.keys(h.hashes)));
  const current = new Map(await Promise.all([...paths].map(async path =>
    [path, (await readFile(join(repo, path), 'utf8')).replaceAll('\r\n', '\n')])));
  const match = 'ffb-server/src/test/java/com/fumbbl/ffb/server/match/';
  const startup = 'ffb-server/src/test/java/com/fumbbl/ffb/server/startup/StartupFixture.java';
  const turn = match + 'MatchTurnFixture.java', bogruk = match + 'BogrukEngineFixture.java';
  const compact = match + 'CompactSessionFixture.java';
  const previous = new Map(current);
  previous.delete(startup);
  previous.set(turn, previousSetup(current.get(turn), '        ', 'import com.fumbbl.ffb.kickoff.',
    'import static org.mockito.Mockito.mock;'));
  previous.set(bogruk, previousSetup(current.get(bogruk), '\t\t', 'import com.fumbbl.ffb.model.Game;',
    'import static org.mockito.ArgumentMatchers.anyInt;'));
  previous.set(compact, current.get(compact)
    .replace('            var presenters = server.presentation().bind(server.rulesResolver().selection(document));\n', '')
    .replace('CompactCoachTranscript(document, presenters.splash())', 'CompactCoachTranscript(document)'));
  for (const name of ['storage', 'restore']) {
    assert.equal(await storageFingerprint(previous, name), stockFingerprints[1][name]);
  }
  // The #863 pair predates StartupFixture on both sides. The controller
  // supplies only the reviewed replay driver, never the new mock setup.
  const earlier = new Map(previous).set(match + 'RecordedMatch.java', 'earlier driver');
  const historical = await inspect(earlier, previous);
  assert.deepEqual(historical.results, {});
  assert.ok(historical.harnesses.replay.trusted);
  const missing = new Map(current);
  missing.delete(startup);
  for (const broken of [missing, new Map(current).set(startup, 'edited')]) {
    assert.deepEqual(Object.keys((await inspect(broken, broken)).results), ['replay', 'storage', 'restore', 'training']);
  }
  for (const [base, head] of [[previous, repo], [current, previous]]) {
    const report = await inspect(base, head);
    assert.deepEqual(report.results, {});
    for (const name of ['replay', 'training', 'storage', 'restore']) {
      assert.ok(report.harnesses[name].changed.includes(startup));
      assert.ok(report.harnesses[name].startupTransition);
    }
    for (const name of ['storage', 'restore']) {
      const harness = report.harnesses[name];
      const fingerprint = await storageFingerprint(head, name);
      const sample = checkedStockSample(harness, 'head', { fingerprint });
      assert.equal(sample.sourceFingerprint, fingerprint);
      assert.equal(sample.fingerprint, await storageFingerprint(base, name));
      assert.throws(() => checkedStockSample(harness, 'base', { fingerprint }), /changed after inspection/);
    }
    assert.match(markdown(report), /#828/);
  }
  for (const [path, affected] of [[startup, ['replay', 'storage', 'restore', 'training']],
    [bogruk, ['replay', 'training']], [compact, ['replay']], [turn, ['storage', 'restore']],
    [match + 'RecordedMatch.java', ['replay']], [match + 'TrainingEngineHost.java', ['training']],
    ['tools/diagnostics/storage-gate/run.sh', ['storage', 'restore']]]) {
    const replacements = new Set(['edited', undefined]);
    if (current.get(path) !== previous.get(path)) replacements.add(previous.get(path));
    for (const replacement of replacements) {
      const altered = new Map(current);
      if (replacement === undefined) altered.delete(path);
      else altered.set(path, replacement);
      const report = await inspect(previous, altered);
      assert.deepEqual(Object.keys(report.results), affected, path);
      for (const name of affected) assert.equal(report.results[name].verdict, 'INCONCLUSIVE');
    }
  }
});

test('Stage 0 measurements accept newer controllers but neither mixed nor unknown harnesses', async () => {
  const [stage0, extracted, sealed] = stockFingerprints;
  for (const name of ['storage', 'restore']) {
    assert.equal(reviewedStock(name, stage0[name], stage0[name], extracted[name]), stage0.revision);
    assert.equal(reviewedStock(name, extracted[name], extracted[name], stage0[name]), extracted.revision);
    assert.equal(reviewedStock(name, stage0[name], extracted[name], extracted[name]), undefined);
    assert.equal(reviewedStock(name, stage0[name], stage0[name], sealed[name]), stage0.revision);
    assert.equal(reviewedStock(name, stage0[name], sealed[name], sealed[name]), undefined);
    assert.equal(reviewedStock(name, extracted[name], sealed[name], 'changed analyzer'), undefined);
    assert.equal(reviewedStock(name, 'unknown', 'unknown', extracted[name]), undefined);
    assert.equal(reviewedStock(name, stage0[name], stage0[name], 'changed analyzer'), undefined);
  }
});

test('the #878 preview resolves four full SHAs and exposes unavailable harnesses without building', async () => {
  const git = async (command, main, sha) => command === 'for-each-ref' ? ancestor : sha;
  const plans = [];
  for (const pair of remeasurements) {
    const plan = await resolveNamed(pair, git);
    const output = await preview(plan, async () => new Map());
    assert.ok(output.gaps.some(gap => gap.startsWith('storage: Missing harness')));
    plans.push(output);
  }
  assert.equal(plans[0].base, plans[0].head);
  assert.equal(plans[1].deadlineCasesRequired, true);
  assert.equal(new Set(plans.flatMap(plan => [plan.base, plan.head])).size, 4);
});

test('local Git snapshots isolate exact clean revisions, preserve a dirty source and reuse public objects', async t => {
  const root = await temporary(t);
  const origin = join(root, 'origin');
  // The fixture must not inherit the caller's Git directory, work tree or index.
  const run = commandRunner(root);
  const git = (...args) => run('git', args, { cwd: origin });
  await run('git', ['init', '-q', origin], { cwd: root });
  const revisions = [];
  for (const value of ['reference', 'base', 'head']) {
    await writeFile(join(origin, 'file'), value);
    await git('add', 'file');
    await git('-c', 'user.name=Test', '-c', 'user.email=test@example.invalid', '-c', 'commit.gpgsign=false', 'commit', '-qm', value);
    revisions.push((await git('rev-parse', 'HEAD')).trim());
  }
  await git('update-ref', 'refs/remotes/origin/main', revisions[1]);
  const pair = { base: revisions[0], head: revisions[1], deadlines: true };
  assert.equal((await resolveNamed(pair, git)).deadlineCasesRequired, true);
  assert.equal((await resolveNamed({ ...pair, head: pair.base }, git)).head, pair.base);
  for (const side of ['base', 'head']) {
    await assert.rejects(resolveNamed({ ...pair, [side]: revisions[2] }, git), /not on main/);
    await assert.rejects(resolveNamed({ ...pair, [side]: revisions[1].slice(0, 9) }, git), /full commit/);
  }
  await writeFile(join(origin, 'file'), 'unrelated');
  const cache = join(root, 'cache');
  // Git for Windows uses an MSYS shell for local directory transports. Bundles
  // exercise native Git in restricted Windows jobs. Linux uses the desktop path.
  async function transport(directory) {
    if (process.platform !== 'win32') return directory;
    const file = directory + '.bundle';
    await run('git', ['bundle', 'create', file, '--all'], { cwd: directory });
    return file;
  }
  if (process.platform === 'win32') {
    for (const revision of revisions) await git('branch', 'source-' + revision, revision);
  }
  const remote = await transport(origin);
  await fetchRevisions(cache, revisions.slice(0, 2), run, remote);
  await fetchRevisions(cache, revisions, run, remote);
  const snapshots = await transport(cache);
  for (const [index, revision] of revisions.entries()) {
    const cwd = join(root, 'isolated ' + index);
    await checkout(cwd, revision, run, snapshots);
    assert.equal(await readFile(join(cwd, 'file'), 'utf8'), ['reference', 'base', 'head'][index]);
    await writeFile(join(cwd, 'file'), 'different');
    await assert.rejects(checkRevision(cwd, revision, run), /changed/);
  }
  assert.equal(await readFile(join(origin, 'file'), 'utf8'), 'unrelated');
});

test('each native desktop mismatch is named and WSL is rejected', () => {
  validateHost(host);
  for (const key of Object.keys(desktop)) {
    assert.throws(() => validateHost({ ...host, [key]: null }), new RegExp(key));
  }
  assert.throws(() => validateHost({ ...host, memoryMiB: 30987, kernel: '6.18.58.1-microsoft-standard-WSL2' }),
    /memoryMiB.*kernel/);
});

test('a running dispatcher prevents startup and is named locally without publishing container identifiers', async t => {
  const root = await temporary(t);
  const messages = [];
  t.mock.method(console, 'error', (...parts) => messages.push(parts.join(' ')));
  const run = async (file, args) => {
    if (file === 'docker' && args[0] === 'ps') return 'dispatcher-one\nother-two\n';
    if (file === 'docker' && args[0] === 'info') return '/private/docker';
    if (file === 'findmnt') return JSON.stringify({ filesystems: [
      { target: '/', 'maj:min': '8:0' }, { target: '/private/docker/volumes', 'maj:min': '8:1' }] });
    if (file === 'lsblk' && args.at(-1) === '/dev/block/8:1') return 'sdb1 part\nsdb disk';
    return '';
  };
  assert.equal(await databaseDrive(run), 'sdb');
  const actual = await inspectHost(root, run);
  let started = false;
  const result = await compare({ root, inspect: async () => ({ ...host, runningContainers: actual.runningContainers }),
    resolve: async () => { started = true; } });
  assert.equal(started, false);
  assert.match(messages.join(), /dispatcher-one, other-two/);
  assert.match(result.error, /runningContainers/);
  assert.doesNotMatch(JSON.stringify(result), /dispatcher-one|other-two|private/);
});

test('missing or edited plans are reported and edits cannot erase a budget failure', async t => {
  const resolve = () => resolvePlan(862, 'auto', request);
  const root = await temporary(t);
  const missing = await compare({ root, resolve, inspect: async () => host });
  assert.equal(missing.verdict, 'INCONCLUSIVE');
  assert.match(missing.error, /Missing recorded plan/);
  const dir = await temporary(t);
  const changed = await comparison(dir, resolve, async (plan, root, report, check) => {
    assert.deepEqual(plan.order, ['base-1', 'candidate-1', 'base-2', 'candidate-2']);
    assert.deepEqual(plan.settings, settings);
    assert.match(plan.sha256, /^[a-f0-9]{64}$/);
    assert.equal(await readFile(join(root, 'plan.json'), 'utf8'), JSON.stringify(settings));
    report.results.worker = { verdict: 'FAIL' };
    await writeFile(join(root, 'input.json'), JSON.stringify({ ...settings, pairs: 3 }));
    await assert.rejects(check(), /plan changed/);
  });
  assert.match(changed.error, /plan changed/);
  assert.equal(changed.verdict, 'FAIL');
  const text = await readFile(join(dir, 'report.md'), 'utf8');
  assert.match(text, /requiredPairs/);
  assert.match(text, /databaseDrive.*nvme0n1/);
  assert.match(text, /loadAverage/);
});

test('named comparisons retain a budget failure when main advances but recheck ancestry', async t => {
  for (const removed of [false, true]) {
    let main = ancestor;
    const git = async (command, tip, revision) => {
      if (command === 'for-each-ref') return main;
      return removed && tip !== ancestor && revision === head.sha ? base.sha : revision;
    };
    const resolve = () => resolveNamed({ base: base.sha, head: head.sha }, git);
    const report = await comparison(await temporary(t), resolve, async (plan, dir, report) => {
      report.results.worker = { verdict: 'FAIL' };
      main = 'd'.repeat(40);
    });
    assert.equal(report.plan.main, ancestor);
    assert.equal(report.verdict, 'FAIL');
    if (removed) assert.match(report.error, /not on main/);
    else assert.equal(report.error, undefined);
  }
});

test('changed PR invalidates otherwise passing results and retains both reports', async t => {
  const root = await temporary(t);
  const plan = await resolvePlan(862, 'auto', request);
  let calls = 0;
  const resolve = async () => calls++ ? { ...plan, head: 'd'.repeat(40) } : plan;
  const report = await comparison(root, resolve, async (plan, dir, report) => {
    for (const name of plan.workloads) report.results[name] = { verdict: 'PASS' };
  });
  assert.equal(report.verdict, 'INCONCLUSIVE');
  assert.match(await readFile(join(root, 'report.md'), 'utf8'), /PR head or target changed/);
  const saved = JSON.parse(await readFile(join(root, 'result.json'), 'utf8'));
  assert.equal(saved.plan.head, head.sha);
  assert.equal(saved.verdict, 'INCONCLUSIVE');
  await assert.rejects(comparison(root, resolve, async () => {}), /EEXIST/);
});

test('changed PR head requires a new short comparison even with a replay finding', async t => {
  const root = await temporary(t);
  const revisions = await resolvePlan(862, 'full', request);
  let current = revisions;
  const report = await compare({ root, short: true, resolve: async () => current, inspect: async () => host,
    measurePlan: async (plan, dir, report) => {
      for (const name of plan.workloads) report.results[name] = { verdict: 'PASS' };
      report.results.replay = { verdict: 'INCONCLUSIVE', repeat: true };
      current = { ...revisions, head: 'd'.repeat(40) };
    } });
  assert.equal(report.verdict, 'INCONCLUSIVE');
  assert.match(report.error, /PR head or target changed/);
  assert.deepEqual(followUpCommands(report), []);
  const text = await readFile(join(root, 'report.md'), 'utf8');
  assert.match(text, /Start a new short comparison/);
  assert.doesNotMatch(text, /--follow-up/);
});

test('incomplete evidence cannot pass and a confirmed failure is retained', () => {
  const report = { plan: { workloads: ['worker', 'restore'] }, results: { worker: { verdict: 'PASS' } } };
  assert.equal(verdictOf(report), 'INCONCLUSIVE');
  report.results.restore = { verdict: 'FAIL' };
  assert.equal(verdictOf(report), 'FAIL');
  report.results.restore.verdict = 'PASS';
  assert.equal(verdictOf(report), 'INCONCLUSIVE');
});

test('positive controls load the agent on both sides and reject a missing hook', async t => {
  const cwd = await temporary(t);
  const target = join(cwd, 'ffb-server/target');
  await mkdir(target, { recursive: true });
  await writeFile(join(target, 'comparison-dependencies.txt'), '/fixture/byte-buddy-1.17.7.jar');
  for (const name of ['storage', 'restore', 'training', 'replay']) {
    for (const delayed of [false, true]) {
      const dir = await temporary(t);
      const run = async (command, args, { env }) => {
        if (command === 'java') {
          const nanos = delayed ? settings.delaysMs[name] * 1e6 : 0;
          assert.ok(env.JAVA_TOOL_OPTIONS.endsWith('delay.jar=' + name + ',' + nanos + '"'));
          await writeFile(env.MUTP_DELAY_LOG, '12\n');
        } else {
          assert.ok(['javac', 'jar'].includes(command));
          assert.equal(env, undefined);
        }
      };
      const capture = async ({ run }) => {
        await run('java', [], {});
        return { fingerprint: 'same' };
      };
      const result = await delayedCapture(name, delayed, settings, capture, { cwd, dir, run });
      assert.deepEqual(result.delayCalls, [12]);
      assert.equal(result.fingerprint, 'same');
    }
  }
  await assert.rejects(delayedCapture('training', true, settings, async () => ({}),
    { cwd, dir: await temporary(t), run: async () => {} }), /No verified delay/);
  for (const delayed of [false, true]) {
    assert.equal(await delayedCapture('teams', delayed, settings, async options => options.slowdown, {}), delayed);
  }
});

test('built-in sessions record the schedule, preserve worker deadlines and recheck the evidence', async t => {
  const resolve = () => resolvePlan(863, 'full', request);
  for (const options of [{ short: true }, { followUp: 'worker' }, { followUp: 'restore' }]) {
    const root = await temporary(t);
    const report = await compare({ root, resolve, ...options, inspect: async () => host,
      measurePlan: async (plan, dir, report) => {
        for (const name of plan.workloads) report.results[name] = { verdict: 'PASS' };
        if (options.followUp === 'restore') await writeFile(join(dir, 'plan.json'), '{}');
      } });
    assert.equal(report.plan.deadlineCasesRequired, options.followUp !== 'restore');
    assert.deepEqual(report.plan.workloads, options.short ? (await resolve()).workloads : [options.followUp]);
    assert.deepEqual(report.plan.controlOrder, []);
    assert.equal(report.plan.order.length, options.short ? 6 : 20);
    if (options.followUp === 'restore') {
      assert.match(report.error, /plan changed/);
      assert.equal(report.verdict, 'INCONCLUSIVE');
    } else {
      assert.equal(report.verdict, 'PASS');
      assert.deepEqual(JSON.parse(await readFile(join(root, 'plan.json'), 'utf8')), report.plan.settings);
    }
  }
});
