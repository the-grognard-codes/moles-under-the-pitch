import assert from 'node:assert/strict';
import { mkdir, mkdtemp, rm } from 'node:fs/promises';
import { homedir } from 'node:os';
import { join } from 'node:path';
import { codes, compareWorkload } from './compare.mjs';
import { captureReplay, captureTraining, replayMetrics, trainingMetrics } from './engine.mjs';
import { checkHarnesses } from './harness.mjs';
import { commandRunner, inspectHost, prepare, validateHost } from './host.mjs';
import { saveReport } from './report.mjs';
import { checkRevision, checkout, fetchRevisions, resolvePlan } from './revisions.mjs';
import { captureRestore, captureStorage, restoreMetrics, storageMetrics } from './storage.mjs';
import { captureTeams, prepareTeamProbes, teamMetrics } from './teams.mjs';
import { captureWorker } from './worker.mjs';

const workloads = {
  worker: [{}, captureWorker], teams: [teamMetrics, captureTeams], replay: [replayMetrics, captureReplay],
  storage: [storageMetrics, captureStorage], restore: [restoreMetrics, captureRestore],
  training: [trainingMetrics, captureTraining],
};

async function measure(root, plan, checkouts, name, harness) {
  const [metrics, capture] = workloads[name];
  let deadlines = plan.deadlineCasesRequired;
  const collect = async (side, label, slowdown = false, count = 1) => {
    const dir = join(root, name, label);
    await mkdir(dir, { recursive: true });
    const { cwd, run } = checkouts[side];
    console.log('Measuring', name, side, label);
    await checkRevision(cwd, plan[side], run);
    const sample = await capture({ cwd, dir, run, buildDir: checkouts[side].dir, revision: plan[side], slowdown,
      deadlineCasesRequired: deadlines && side === 'head', trustedReplay: name === 'replay' && !!harness?.trusted }, count);
    if (side === 'base' && sample.hasDeadlines) deadlines = true;
    await checkRevision(cwd, plan[side], run);
    return sample;
  };
  // Reproduce #811's three calibration trials in a single JVM after the two integrity passes.
  const batch = name === 'replay' ? () => collect('base', 'control-batch', false, 3) : undefined;
  return compareWorkload(metrics, collect, batch);
}

export async function execute(plan, root, report) {
  const storage = plan.workloads.includes('storage');
  const scratch = await mkdtemp(join(root, 'builds-'));
  try {
    report.host = await inspectHost(scratch, storage, commandRunner(scratch));
    validateHost(report.host, storage);
    const checkouts = {};
    const sides = plan.workloads.includes('teams') ? ['reference', 'base', 'head'] : ['base', 'head'];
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
      await prepare(cwd, plan[side], dir, storage && side !== 'reference', run);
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
      const result = await measure(root, plan, checkouts, name, report.harnesses[name]);
      report.results[name] = result;
      console.log(name, result.verdict, result.error ?? '');
    }
  } finally {
    // Only this invocation's private build directory. Raw evidence lives outside it.
    await rm(scratch, { recursive: true, force: true });
  }
}

export async function comparePR(pr, profile, root, resolve = resolvePlan, measurePlan = execute, runner) {
  const report = { schema: 1, pr, runner, started: new Date().toISOString(), results: {} };
  try {
    report.plan = await resolve(pr, profile);
    await measurePlan(report.plan, root, report);
    assert.deepEqual(await resolve(pr, profile), report.plan, 'PR head or target changed during measurement');
  } catch (error) {
    report.error = error.message;
  }
  await saveReport(root, report);
  return report;
}

async function main([number, selection = 'auto', flag, ...extra]) {
  assert.ok(/^\d+$/.test(number) && !extra.length && (flag === '--plan' || /^[a-f0-9]{40}$/.test(flag)),
    'Expected PR_NUMBER PROFILE --plan|RUNNER_REVISION');
  const pr = Number(number);
  if (flag === '--plan') {
    console.log('PLAN ONLY. No measurements or merge verdict.');
    console.log(JSON.stringify(await resolvePlan(pr, selection), null, 2));
    return 0;
  }
  assert.equal(process.platform, 'linux', 'Run desktop measurements through WSL2');
  process.umask(0o077);
  const history = join(homedir(), '.local/state/mutp/engine-performance');
  await mkdir(history, { recursive: true });
  const root = await mkdtemp(join(history, new Date().toISOString().replaceAll(':', '-') + '-pr' + pr + '-'));
  console.log('Local evidence:', root);
  const report = await comparePR(pr, selection, root, resolvePlan, execute, flag);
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
