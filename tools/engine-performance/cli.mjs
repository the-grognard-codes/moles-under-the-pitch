import assert from 'node:assert/strict';
import { mkdir, mkdtemp, rm } from 'node:fs/promises';
import { homedir, loadavg } from 'node:os';
import { join } from 'node:path';
import { parseArgs } from 'node:util';
import { approvedPlan } from './baseline.mjs';
import { codes, compareWorkload } from './compare.mjs';
import { delayedCapture, targets } from './delay.mjs';
import { recordedPlan } from './plan.mjs';
import { captureReplay, captureTraining, replayMetrics, trainingMetrics } from './engine.mjs';
import { checkHarnesses, checkedStockSample, readHarness } from './harness.mjs';
import { commandRunner, inspectHost, prepare, validateHost } from './host.mjs';
import { comparisonDescription, followUpCommands, saveReport } from './report.mjs';
import { checkRevision, checkout, fetchRevisions, remeasurements, resolveNamed, resolvePlan, scopeComparison } from './revisions.mjs';
import { captureRestore, captureStorage, restoreMetrics, storageMetrics } from './storage.mjs';
import { captureTeams, prepareTeamProbes, teamMetrics } from './teams.mjs';
import { captureWorker } from './worker.mjs';

const workloads = {
  worker: [{}, captureWorker], teams: [teamMetrics, captureTeams], replay: [replayMetrics, captureReplay],
  storage: [storageMetrics, captureStorage], restore: [restoreMetrics, captureRestore],
  training: [trainingMetrics, captureTraining],
};

async function measure(root, plan, checkouts, name, harness, check) {
  const [metrics, capture] = workloads[name];
  let deadlines = plan.deadlineCasesRequired;
  const collect = async (side, label, control) => {
    await check();
    const dir = join(root, name, label);
    await mkdir(dir, { recursive: true });
    const { cwd, run } = checkouts[side];
    console.log('Measuring', name, side, label);
    await checkRevision(cwd, plan[side], run);
    const options = { cwd, dir, run, buildDir: checkouts[side].dir, revision: plan[side],
      deadlineCasesRequired: deadlines && side === 'head', trustedReplay: name === 'replay' && !!harness?.trusted };
    const loadAverage = loadavg();
    const sample = control ? await delayedCapture(name, control === 'delayed', plan.settings, capture, options)
      : await capture(options);
    if (sample.evidence) sample.evidence = join(name, label, 'stock');
    if (side === 'base' && sample.hasDeadlines) deadlines = true;
    await checkRevision(cwd, plan[side], run);
    const checked = name === 'storage' || name === 'restore' ? checkedStockSample(harness, side, sample) : sample;
    return { ...checked, loadAverage };
  };
  return compareWorkload(name, metrics, collect, plan.settings, plan.followUp);
}

export async function execute(plan, root, report, check) {
  const scratch = await mkdtemp(join(root, 'builds-'));
  try {
    const checkouts = {};
    const sides = ['base', 'head'];
    const cache = join(root, '../source.git');
    console.log('Fetching source snapshots');
    await fetchRevisions(cache, sides.map(side => plan[side]), commandRunner(scratch));
    for (const side of sides) {
      console.log('Preparing', side, plan[side]);
      const cwd = join(scratch, side);
      const home = join(scratch, side + '-home');
      const dir = join(root, 'build', side);
      await mkdir(home);
      await mkdir(dir, { recursive: true });
      const run = commandRunner(home, cwd);
      await checkout(cwd, plan[side], run, cache);
      checkouts[side] = { cwd, dir, run };
    }
    await checkHarnesses(report, checkouts.base.cwd, checkouts.head.cwd);
    const pending = plan.workloads.filter(name => !report.results[name]);
    if (!pending.length) return;
    for (const side of sides) {
      const { cwd, dir, run } = checkouts[side];
      await prepare(cwd, plan[side], dir, pending.includes('storage'), run);
    }
    if (pending.includes('teams')) {
      try {
        await prepareTeamProbes(checkouts);
      } catch (error) {
        report.results.teams = { verdict: 'INCONCLUSIVE', error: error.message };
      }
    }
    for (const name of pending) {
      if (report.results[name]) continue;
      await check();
      const result = await measure(root, plan, checkouts, name, report.harnesses[name], check);
      report.results[name] = result;
      console.log(name, result.verdict, result.error ?? '');
    }
  } finally {
    // Only this invocation's private build directory. Raw evidence lives outside it.
    await rm(scratch, { recursive: true, force: true });
  }
}

const repository = join(import.meta.dirname, '../..');
const git = (...args) => commandRunner(repository)('git', args, { cwd: repository });

export async function compare({ resolve, path, root, runner, short, followUp, measurePlan = execute, inspect = inspectHost }) {
  const report = { schema: 2, runner, started: new Date().toISOString(), results: {} };
  try {
    report.host = await inspect(root, commandRunner(root));
    validateHost(report.host);
    const { check, ...record } = await recordedPlan(path, root, { short, followUp });
    const revisions = await resolve();
    report.plan = scopeComparison(revisions, record);
    await measurePlan(report.plan, root, report, check);
    const current = await resolve();
    // resolveNamed has rechecked both commits against the latest main tip.
    if (revisions.pr) assert.deepEqual(current, revisions, 'PR head or target changed during measurement');
    else assert.deepEqual(current, { ...revisions, main: current.main }, 'Named revisions changed during measurement');
    await check();
  } catch (error) {
    report.error = error.message;
  }
  await saveReport(root, report);
  return report;
}

export async function preview(plan, read = readHarness) {
  const report = { plan, results: {} };
  const gaps = approvedPlan(plan.settings) ? [] : ['Only the approved #878 full or #889 short plan can pass.'];
  try {
    await checkHarnesses(report, await read(plan.base, git), await read(plan.head, git));
  } catch {
    gaps.push('Cannot inspect harnesses. Fetch the exact revisions into the trusted checkout.');
  }
  for (const [name, result] of Object.entries(report.results)) gaps.push(name + ': ' + result.error);
  for (const name of plan.workloads) {
    if (plan.controlOrder?.length && Object.keys(workloads[name][0]).length && !Object.hasOwn(targets, name)) {
      gaps.push(name + ': no delay control');
    }
  }
  return { ...plan, comparison: comparisonDescription(plan, true), baseline: 'Native Ubuntu #878', gaps,
    harnesses: Object.fromEntries(Object.entries(report.harnesses ?? {}).map(([name, h]) =>
      [name, { changed: h.changed, reference: h.reference, startupTransition: h.startupTransition, trustedReplay: !!h.trusted }])) };
}

async function main(args) {
  const { values } = parseArgs({ args, options: {
    short: { type: 'boolean' }, 'follow-up': { type: 'string' },
    pr: { type: 'string' }, base: { type: 'string' }, candidate: { type: 'string' }, profile: { type: 'string' },
    plan: { type: 'string' }, 'plan-only': { type: 'boolean' }, deadlines: { type: 'boolean' }, '878': { type: 'boolean' },
  } });
  const { pr, base, candidate: head, profile, deadlines, plan: path } = values;
  const { short, 'follow-up': followUp } = values;
  const batch = values['878'];
  assert.ok([!!pr, !!(base || head), !!batch].filter(Boolean).length === 1 &&
    (!batch || (values['plan-only'] && !profile)) && (!deadlines || base),
  'Choose --pr NUMBER, --base SHA --candidate SHA [--deadlines], or --plan-only --878');
  if (short || followUp !== undefined) {
    assert.ok(!profile && !batch && !path && followUp !== '' && !(short && followUp),
      'Use --short or --follow-up NAME without a profile, plan file or batch');
    assert.ok(!deadlines || !followUp || followUp === 'worker', 'Deadline cases require worker');
  }
  const resolve = pr ? () => resolvePlan(Number(pr), short || followUp ? 'full' : profile ?? 'auto') :
    () => resolveNamed({ base, head, profile, deadlines }, git);
  if (values['plan-only']) {
    const { check, ...record } = await recordedPlan(path, undefined, { short, followUp });
    const plans = batch ? await Promise.all(remeasurements.map(pair => resolveNamed(pair, git))) : [await resolve()];
    console.log('PLAN ONLY. No builds, measurements or merge verdict.');
    for (const plan of plans) console.log(JSON.stringify(await preview(scopeComparison(plan, record)), null, 2));
    await check();
    return 0;
  }
  assert.equal(process.platform, 'linux', 'Run desktop measurements on native Ubuntu');
  process.umask(0o077);
  const runner = (await git('rev-parse', 'HEAD')).trim();
  await checkRevision(repository, runner, commandRunner(repository));
  const history = join(homedir(), '.local/state/mutp/engine-performance');
  await mkdir(history, { recursive: true });
  const root = await mkdtemp(join(history, new Date().toISOString().replaceAll(':', '-') + '-'));
  console.log('Local evidence:', root);
  const report = await compare({ resolve, path, root, runner, short, followUp });
  for (const command of followUpCommands(report)) console.log(command);
  console.log(report.verdict, report.error ?? '', join(root, 'report.md'));
  return codes[report.verdict];
}

if (import.meta.main) {
  try { process.exitCode = await main(process.argv.slice(2)); }
  catch (error) {
    console.error('INCONCLUSIVE', error.message);
    process.exitCode = codes.INCONCLUSIVE;
  }
}
