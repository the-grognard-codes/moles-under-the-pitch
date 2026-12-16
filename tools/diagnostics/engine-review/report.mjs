import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';

import { inventory, resolveTargets } from './inventory.mjs';
import { history, revisions, sources } from './sources.mjs';

function metrics(group, commits) {
  return {
    files: group.length,
    lines: group.reduce((sum, file) => sum + file.lines, 0),
    commits: new Set(group.flatMap(file => commits.get(file.path) ?? [])).size,
  };
}

// At this scale walking the graph from each node is cheap. Mutual reachability
// partitions the nodes into strongly connected components.
function cycles(edges) {
  const outgoing = Map.groupBy(edges, edge => edge.from);
  const reachable = new Map();
  for (const node of outgoing.keys()) {
    const seen = new Set([node]);
    for (const from of seen) {
      for (const { to } of outgoing.get(from) ?? []) seen.add(to);
    }
    reachable.set(node, seen);
  }
  const components = [];
  for (const [node, seen] of reachable) {
    const component = [...seen].filter(other => reachable.get(other)?.has(node));
    for (const other of component) reachable.delete(other);
    if (component.length > 1) components.push(component.sort());
  }
  return components;
}

function graph(files, field, commits) {
  const groups = Map.groupBy(files, file => file[field]);
  const sizes = [];
  const edges = [];
  let unresolved = 0;
  for (const from of [...groups.keys()].sort()) {
    const group = groups.get(from);
    sizes.push({ name: from, ...metrics(group, commits) });
    const targets = new Map();
    for (const file of group) {
      for (const ref of file.imports) {
        const to = ref[field];
        if (!to) unresolved++;
        else if (from !== to) targets.set(to, (targets.get(to) ?? 0) + 1);
      }
    }
    for (const to of [...targets.keys()].sort()) edges.push({ from, to, imports: targets.get(to) });
  }
  return { sizes, edges, cycles: cycles(edges), unresolved };
}

function summary(files, commits) {
  const counts = {};
  for (const key of ['imports', 'qualified', 'annotations', 'selectors']) {
    counts[key] = files.reduce((sum, file) => sum + file[key].length, 0);
  }
  return { ...metrics(files, commits), counts,
    areas: graph(files, 'area', commits), packages: graph(files, 'package', commits) };
}

function baseline(files) {
  const server = 'com.fumbbl.ffb.server';
  const shared = files.filter(file => file.scope === 'production' && !file.package.split('.').includes('bb2025'));
  const match = shared.filter(file => file.package === server + '.match');
  const references = file => [...file.imports, ...file.qualified];
  const bb = shared.filter(file => references(file).some(ref => ref.target.includes('.bb2025.')));
  const steps = new Set();
  for (const file of match) {
    for (const { target } of references(file)) {
      const name = /^com\.fumbbl\.ffb\.server\.step\.bb2025\.(?:\w+\.)*?(Step\w+)\b/.exec(target);
      if (name) steps.add(name[1]);
    }
  }
  const local = match.filter(file => file.imports.some(ref => ref.target.startsWith(server + '.local.')));
  const timing = local.filter(file => file.imports.some(ref =>
    /^com\.fumbbl\.ffb\.server\.local\.BrowserRequestTiming(\.|$)/.test(ref.target)));
  const hooks = type => shared.find(file => file.type === server + '.' + type)?.observers ?? [];
  const declarations = new Set(hooks('GameState').map(ref => ref.symbol));
  const overrides = hooks('match.SetupSession').filter(ref => ref.override && declarations.has(ref.symbol));
  const hotspots = ['match.SetupSession', 'match.SetupApplication', 'local.BrowserV2Adapter',
    'step.bb2025.StepEndTurn', 'step.bb2025.kickoff.StepApplyKickoffResult'].map(name => {
    const type = server + '.' + name;
    const file = files.find(item => item.type === type && item.scope === 'production');
    return file ? { type, path: file.path, lines: file.lines, commits: file.commits } : { type, missing: true };
  });
  return {
    shared: bb.length, server: bb.filter(file => file.path.startsWith('ffb-server/')).length,
    match: bb.filter(file => match.includes(file)).length,
    common: bb.filter(file => file.path.startsWith('ffb-common/')).length,
    steps: [...steps].sort(), local: local.length, timing: timing.length,
    overrides: overrides.map(ref => ref.symbol), hotspots,
  };
}

function render({ metadata, scopes, baseline }) {
  const { start, end, git, node, areaMap } = metadata;
  const lines = [
    `Java engine review · ${git} · Node ${node}`,
    `node tools/diagnostics/engine-review/report.mjs ${end} ${start}`,
    'Append --json for source locations, import targets and the full package graph.',
    `Churn ${start}..${end} · areas.json SHA-256 ${areaMap}`,
    '',
    `Shared files referencing bb2025 packages: ${baseline.shared} (${baseline.server} server, ${baseline.match} in match, ${baseline.common} common)`,
    `Match Step types (${baseline.steps.length}): ${baseline.steps.join(', ')}`,
    `Match files importing local: ${baseline.local} (${baseline.timing} timing) · observer overrides: ${baseline.overrides.length}`,
  ];
  for (const { type, lines: size, commits, missing } of baseline.hotspots) {
    lines.push(`${type.split('.').at(-1)}: ` + (missing ? 'missing' : `${size} lines, commits: ${commits}`));
  }
  for (const [scope, report] of Object.entries(scopes)) {
    lines.push('', `${scope} · ${report.files} files, ${report.lines} lines, ${report.commits} distinct commits`,
      Object.entries(report.counts).map(([key, count]) => `${key} ${count}`).join(' · '));
    for (const [label, graph] of [['Areas', report.areas], ['Packages', report.packages]]) {
      lines.push(`${label} · files / lines / distinct commits · ${graph.unresolved} unresolved imports`);
      for (const { name, files, lines: size, commits } of graph.sizes) {
        lines.push(`  ${files} / ${size} / ${commits}  ${name}`);
      }
      lines.push(`Directed import edges: ${graph.edges.length} · cyclic groups: ${graph.cycles.length}`);
      if (label === 'Areas') {
        for (const { from, to, imports } of graph.edges) lines.push(`  ${from} -> ${to}  ${imports}`);
      }
      for (const group of graph.cycles) lines.push('  {' + group.join(', ') + '}');
    }
  }
  return lines.join('\n');
}

async function main([end, start, format, ...rest]) {
  if (!start || (format !== undefined && format !== '--json') || rest.length) {
    throw new Error('Usage: node tools/diagnostics/engine-review/report.mjs END START [--json]');
  }
  const metadata = revisions(end, start);
  const map = JSON.parse(readFileSync(new URL('./areas.json', import.meta.url), 'utf8'));
  metadata.areaMap = createHash('sha256').update(JSON.stringify(map)).digest('hex');
  const areas = map.map(({ area, pattern }) => ({ area, pattern: new RegExp(pattern) }));
  const files = sources(metadata.end).map(source => inventory(source, areas));
  resolveTargets(files);
  const commits = await history(metadata, files);
  for (const file of files) file.commits = commits.get(file.path)?.length ?? 0;
  const scopes = {};
  for (const scope of ['production', 'tests', 'tooling']) {
    scopes[scope] = summary(files.filter(file => file.scope === scope), commits);
  }
  const report = { metadata, scopes, baseline: baseline(files), files };
  console.log(format ? JSON.stringify(report) : render(report));
}

main(process.argv.slice(2)).catch(error => {
  console.error(error.message);
  process.exitCode = 1;
});
