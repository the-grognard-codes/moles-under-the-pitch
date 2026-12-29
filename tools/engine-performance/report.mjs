import { writeFile } from 'node:fs/promises';
import { join } from 'node:path';

export function verdictOf({ plan, results, error }) {
  if (error || !plan) return 'INCONCLUSIVE';
  const status = plan.workloads.map(name => results[name]?.verdict);
  if (status.includes('FAIL')) return 'FAIL';
  return status.length && status.every(value => value === 'PASS') ? 'PASS' : 'INCONCLUSIVE';
}

const number = n => n == null ? '—' : Number(n.toFixed(6));
const series = values => values.map(number).join(' / ');

export function markdown({ pr, plan, host, results, verdict, started, error, harnesses, runner }) {
  const lines = ['# Desktop comparison for PR #' + pr + ' · ' + verdict, '', started, ''];
  lines.push('**WSL2 relative results are advisory under ADR 0015.** The exit code reports the historical screen. ' +
    'Absolute budgets still apply. A base-only miss does not establish a candidate regression.', '',
    'This runner groups three base controls before the candidate. Alternating runs and final merge rules follow in #878.', '');
  if (error) lines.push('**Blocked** ' + error, '');
  if (plan) {
    lines.push('Profile **' + plan.profile + '** covers ' + plan.workloads.join(', ') + '.', '',
      '| Revision | Commit |', '| --- | --- |');
    if (runner) lines.push('| runner | `' + runner + '` |');
    for (const key of ['head', 'target', 'base', 'reference']) {
      lines.push('| ' + key + ' | `' + plan[key] + '` |');
    }
    lines.push('', 'Base is the common ancestor. The reference is the accepted desktop baseline.', '');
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
    for (const reason of result.advisory ?? []) lines.push('- **Advisory (WSL2)** ' + reason);
    for (const { budget, base, candidate, baseTrials, candidateTrials } of result.budgetMisses ?? []) {
      const label = !candidate ? 'Base only' : !base ? 'Candidate only' : 'Base and candidate';
      lines.push(`- **${label}** ${budget} (base ${base}/${baseTrials}, candidate ${candidate}/${candidateTrials})`);
    }
    if (result.budgetMisses?.some(miss => miss.base && miss.candidate)) {
      lines.push('', 'For shared intermittent latency misses, verify no higher frequency or severity under a rule set in advance. ' +
        'An exception requires a tracking issue with rate and owner, and maintainer acceptance on the PR with evidence. ' +
        'Insufficient runs are inconclusive. No exception applies to wrong outcomes, failed recovery or the 2,000 ms failure ceiling.', '');
    }
    for (const reason of result.uncertain ?? []) lines.push('- ' + reason);
    if (name === 'teams') {
      lines.push('', 'Synthetic storage excludes JDBC and network latency.');
      if (!result.rows) lines.push('**Provisional limits require maintainer approval.**');
      if (result.referenceRows?.length) {
        lines.push('', 'Pinned controls in ms. The first detectable increase is measured from the median calibration trial. Each delay adds one operation duration.', '',
          '| Operation | Calibration | Provisional limit | First increase (ns) | Holdouts | Confirmation | Delayed |',
          '| --- | ---: | ---: | ---: | ---: | ---: | ---: |');
        for (const row of result.referenceRows) {
          lines.push('| ' + [row.key, series(row.calibration), row.limit, row.firstIncreaseNs, series(row.holdouts),
            number(row.confirmation), series(row.slowed)].join(' | ') + ' |');
        }
      }
    }
    if (name === 'worker') lines.push('', 'Failed-request limit 2,000 ms. The loopback stall and queue tests include cleanup. See the retained JUnit reports.');
    if (result.rows?.length) {
      lines.push('', '| Operation | Rule | Desktop | Base (3 trials) | Base limit | PR / repeat | Fresh base |',
        '| --- | --- | ---: | ---: | ---: | ---: | ---: |');
      for (const r of result.rows) {
        lines.push('| ' + [r.key, r.direction + ' ' + r.unit, r.provisional ? r.baseline + ' (provisional)' : r.baseline, series(r.base), r.limit,
          series(r.candidate), number(r.freshBase)].join(' | ') + ' |');
      }
    }
    lines.push('', result.samples ? 'Evidence in `' + name + '/` and `result.json`.' : 'See `result.json`.', '');
  }
  return lines.join('\n') + '\n';
}

export async function saveReport(root, report) {
  report.verdict = verdictOf(report);
  await writeFile(join(root, 'result.json'), JSON.stringify(report, null, 2) + '\n', { flag: 'wx' });
  await writeFile(join(root, 'report.md'), markdown(report), { flag: 'wx' });
}
