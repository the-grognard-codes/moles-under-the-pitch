import { writeFile } from 'node:fs/promises';
import { join } from 'node:path';

export function verdictOf({ plan, results, error }) {
  if (error || !plan) return 'INCONCLUSIVE';
  const status = plan.workloads.map(name => results[name]?.verdict);
  if (status.includes('FAIL')) return 'FAIL';
  return status.length && status.every(value => value === 'PASS') ? 'PASS' : 'INCONCLUSIVE';
}

const number = n => n == null ? '—' : Number(n.toFixed(5));
const series = values => values.map(number).join(' / ');

export function markdown({ pr, plan, host, results, verdict, started, error }) {
  const lines = ['# Desktop comparison for PR #' + pr + ' · ' + verdict, '', started, ''];
  if (error) lines.push('**Blocked** ' + error, '');
  if (plan) {
    lines.push('Profile **' + plan.profile + '** covers ' + plan.workloads.join(', ') + '.', '',
      '| Revision | Commit |', '| --- | --- |');
    for (const key of ['head', 'target', 'base', 'reference']) {
      lines.push('| ' + key + ' | `' + plan[key] + '` |');
    }
    lines.push('', 'Base is the common ancestor. The reference is the accepted desktop baseline.', '');
  }
  if (host) lines.push(...Object.entries(host).map(([key, value]) => '- **' + key + '** ' + value), '');
  for (const name of plan?.workloads ?? []) {
    const result = results[name];
    lines.push('## ' + name + ' · ' + (result?.verdict ?? 'not measured'), '');
    if (!result) continue;
    if (result.error) lines.push(result.error, '');
    if (result.warnings?.length) lines.push('Warnings included ' + result.warnings.join(', ') + '.', '');
    for (const reason of [...(result.failures ?? []), ...(result.uncertain ?? [])]) lines.push('- ' + reason);
    if (name === 'teams') lines.push('', 'The provisional reference requires two holdouts and two slowdown controls on the pinned build. Synthetic storage excludes JDBC and network latency.');
    if (name === 'worker') lines.push('', 'Failed-request limit 2,000 ms. The loopback stall and queue tests include cleanup. See the retained JUnit reports.');
    if (result.rows?.length) {
      lines.push('', '| Operation | Rule | Desktop | Base (3 trials) | Base limit | PR / repeat | Fresh base |',
        '| --- | --- | ---: | ---: | ---: | ---: | ---: |');
      for (const r of result.rows) {
        lines.push('| ' + [r.key, r.direction + ' ' + r.unit, r.baseline, series(r.base), r.limit,
          series(r.candidate), number(r.freshBase)].join(' | ') + ' |');
      }
    }
    lines.push('', 'Evidence in `' + name + '/` and `result.json`.', '');
  }
  return lines.join('\n') + '\n';
}

export async function saveReport(root, report) {
  report.verdict = verdictOf(report);
  await writeFile(join(root, 'result.json'), JSON.stringify(report, null, 2) + '\n', { flag: 'wx' });
  await writeFile(join(root, 'report.md'), markdown(report), { flag: 'wx' });
}
