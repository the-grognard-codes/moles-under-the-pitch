import { writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { homedir } from 'node:os';

export function verdictOf({ plan, results, error }) {
  if (error || !plan) return 'INCONCLUSIVE';
  const status = plan.workloads.map(name => results[name]?.verdict);
  if (status.includes('FAIL')) return 'FAIL';
  return 'INCONCLUSIVE'; // No approved Ubuntu limits, even for a clean self-comparison.
}

const number = n => n == null ? '—' : Number(n.toFixed(6));
const series = values => values.map(number).join(' / ');

export function markdown({ plan, host, results, verdict, started, error, harnesses, runner }) {
  const subject = plan?.pr ? 'PR #' + plan.pr : 'named revisions';
  const lines = ['# Native Ubuntu comparison for ' + subject + ' · ' + verdict, '', started, '',
    '**No approved native limits.** Relative signals are diagnostic. Absolute budgets still apply. ' +
    'A base-only miss does not establish a candidate regression.', ''];
  if (error) lines.push('**Blocked** ' + error, '');
  if (plan) {
    lines.push('Profile **' + plan.profile + '** covers ' + plan.workloads.join(', ') + '.', '',
      '| Revision | Commit |', '| --- | --- |');
    if (runner) lines.push('| runner | `' + runner + '` |');
    for (const key of ['base', 'head', 'target', 'main']) {
      if (plan[key]) lines.push('| ' + key + ' | `' + plan[key] + '` |');
    }
    if (plan.settings) lines.push('', 'Recorded plan `' + plan.sha256 + '`', '',
      '```json', JSON.stringify(plan.settings, null, 2), '```', '',
      'Planned order per workload — ' + plan.order.join(' → '), '',
      'Separate controls for relative workloads — ' + plan.controlOrder.join(' → '), '',
      'Candidate deadline cases required — ' + plan.deadlineCasesRequired, '');
  }
  if (host) lines.push(...Object.entries(host).map(([key, value]) => '- **' + key + '** ' + value), '');
  for (const name of plan?.workloads ?? []) {
    const result = results[name];
    lines.push('## ' + name + ' · ' + (result?.verdict ?? 'not measured'), '');
    if (name === 'worker' && harnesses?.worker?.changed.length) {
      lines.push('**Review changed worker assertions before relying on these results.**', '',
        ...harnesses.worker.changed.map(path => '- `' + path + '`'), '');
    }
    if (name === 'replay' && harnesses?.replay?.trusted) {
      lines.push('Both revisions used the same trusted replay reader and Java sources.', '',
        'Changed checkout files whose execution was replaced by the controller', '',
        ...harnesses.replay.changed.map(path => '- `' + path + '`'), '');
    }
    if (!result) continue;
    if (result.error) lines.push(result.error, '');
    if (result.warnings?.length) lines.push('Warnings included ' + result.warnings.join(', ') + '.', '');
    for (const reason of result.failures ?? []) lines.push('- **Failed** ' + reason);
    for (const { budget, base, candidate, baseTrials, candidateTrials } of result.budgetMisses ?? []) {
      const label = !candidate ? 'Base only' : !base ? 'Candidate only' : 'Base and candidate';
      lines.push(`- **${label}** ${budget} (base ${base}/${baseTrials}, candidate ${candidate}/${candidateTrials})`);
    }
    if (result.budgetMisses?.some(miss => miss.base && miss.candidate)) {
      lines.push('', 'For shared intermittent latency misses, verify no higher frequency or severity under a rule set in advance. ' +
        'An exception requires a tracking issue with rate and owner, and maintainer acceptance on the PR with evidence. ' +
        'Insufficient runs are inconclusive. No exception applies to wrong outcomes, failed recovery or the 2,000 ms failure ceiling.', '');
    }
    if (name === 'teams') lines.push('', 'Synthetic storage excludes JDBC and network latency.');
    if (name === 'worker') lines.push('', 'Failed-request limit 2,000 ms. See the retained JUnit reports.');
    const runs = [...(result.samples ?? []), ...(result.controls ?? [])];
    if (runs.length) {
      if (runs[0].database) lines.push('', 'MariaDB ' + runs[0].database + (runs[0].chromium ? ', Chromium ' + runs[0].chromium : ''));
      lines.push('', '| Run | Load (1 / 5 / 15 min) | Budget misses |', '| --- | --- | --- |');
      for (const run of runs) lines.push('| ' + [run.label, series(run.loadAverage ?? []),
        run.breaches?.join(', ') || '—'].join(' | ') + ' |');
    }
    if (result.slowdown) lines.push('', '**Injected slowdown ' + (result.slowdown.detected ? 'detected' : 'missed') + '**');
    for (const [rows, sides] of [[result.rows, 'Base | Candidate'], [result.controlRows, 'Control | Delayed base']]) {
      if (!rows?.length) continue;
      lines.push('', '| Operation | ' + sides + ' | Slowdown % by pair | Pairs over threshold | Signal |',
        '| --- | ---: | ---: | ---: | ---: | --- |');
      for (const r of rows) {
        lines.push('| ' + [r.key + ' (' + r.unit + ')', series(r.base), series(r.candidate), series(r.changes),
          r.hits, r.warningOnly ? 'warning only' : r.signal ? 'yes' : 'no'].join(' | ') + ' |');
      }
    }
    lines.push('', result.samples ? 'Evidence in `' + name + '/` and `result.json`.' : 'See `result.json`.', '');
  }
  return lines.join('\n') + '\n';
}

export async function saveReport(root, report) {
  report.verdict = verdictOf(report);
  for (const item of [report, ...Object.values(report.results)]) {
    if (item.error) item.error = item.error.replaceAll(root, '<evidence>').replaceAll(homedir(), '<home>');
  }
  await writeFile(join(root, 'result.json'), JSON.stringify(report, null, 2) + '\n', { flag: 'wx' });
  await writeFile(join(root, 'report.md'), markdown(report), { flag: 'wx' });
}
