import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdirSync, mkdtempDisposableSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { inventory, resolveTargets } from './inventory.mjs';

const report = fileURLToPath(new URL('./report.mjs', import.meta.url));

function fixture(context) {
  const directory = mkdtempDisposableSync(join(tmpdir(), 'engine review '));
  context.after(() => directory.remove());
  const cwd = directory.path;
  const git = (...args) => execFileSync('git', args, { cwd, encoding: 'utf8' }).trim();
  git('init', '-q');
  git('config', 'user.name', 'Fixture');
  git('config', 'user.email', 'fixture@example.invalid');
  git('config', 'core.autocrlf', 'false');
  const commit = message => {
    git('add', '.');
    git('commit', '-qm', message);
    return git('rev-parse', 'HEAD');
  };
  const write = (path, text) => {
    mkdirSync(dirname(join(cwd, path)), { recursive: true });
    writeFileSync(join(cwd, path), text);
  };
  const run = (...args) => execFileSync(process.execPath, [report, ...args],
    { cwd, encoding: 'utf8', stdio: 'pipe' });
  return { cwd, git, commit, write, run };
}

const server = 'ffb-server/src/main/java/com/fumbbl/ffb/server';
const session = server + '/match/SetupSession.java';

test('measures committed sources, deduplicates history and separates references from import cycles', context => {
  const { cwd, git, commit, write, run } = fixture(context);
  write(server + '/GameState.java', 'package com.fumbbl.ffb.server;\nclass GameState {}\n');
  const start = commit('start');
  write(server + '/GameState.java', `package com.fumbbl.ffb.server;
import com.fumbbl.ffb.server.match.SetupSession;
class GameState { protected void observePlay() {} }
`);
  write(session, `package com.fumbbl.ffb.server.match;
import com.fumbbl.ffb.server.GameState;
import static com.fumbbl.ffb.server.local.BrowserRequestTiming.Phase.START;
/* import com.fumbbl.ffb.server.step.bb2025.StepFake; */
@RulesCollection(Rules.BB2025)
class SetupSession extends GameState {
  String label = "BB2025"; // Rules.BB2025
  String text = """
    import com.fumbbl.ffb.server.GameState;
    """;
  @Override protected void observePlay() {}
  com.fumbbl.ffb.server.step.bb2025.StepReal step;
}`.replaceAll('\n', '\r\n'));
  write(server + '/step/bb2025/StepReal.java',
    'package com.fumbbl.ffb.server.step.bb2025;\nclass StepReal {}\n');
  write(server + '/local/BrowserRequestTiming.java',
    'package com.fumbbl.ffb.server.local;\nclass BrowserRequestTiming { enum Phase { START } }\n');
  write('ffb-common/src/test/java/Test.java', 'package com.fumbbl.ffb;\nclass Test {}\n');
  write('ffb-statetest/src/main/java/Fixture.java', 'package com.fumbbl.ffb.test;\nclass Fixture {}\n');
  write('ffb-tools/src/main/java/Tool.java', 'package com.fumbbl.ffb.tools;\nclass Tool {}\n');
  write('.notes/snapshot/Old.java', 'invalid archived source');
  const end = commit('cycle');
  write(session, 'uncommitted change');
  const first = run(end, start, '--json');
  assert.equal(run('HEAD', start, '--json'), first);
  const { scopes, files, baseline } = JSON.parse(first);
  assert.equal(scopes.tests.files, 2);
  assert.equal(scopes.tooling.files, 1);
  assert.equal(scopes.production.files, 4);
  assert.equal(scopes.production.commits, 1);
  assert.deepEqual(scopes.production.areas.cycles, [['match application', 'shared engine']]);
  assert.equal(scopes.production.packages.cycles.length, 1);
  assert.deepEqual(scopes.production.counts, { imports: 3, qualified: 1, annotations: 1, selectors: 1 });
  const measured = files.find(file => file.path === session);
  assert.equal(measured.lines, 13);
  assert.equal(measured.imports[1].area, 'transport');
  assert.equal(measured.qualified[0].line, 12);
  assert.equal(measured.selectors[0].literal, true);
  assert.deepEqual(baseline.steps, ['StepReal']);
  assert.deepEqual(baseline.overrides, ['observePlay']);
  assert.equal(baseline.shared, 1);
  assert.equal(baseline.timing, 1);
  assert.match(run(end, start), /SetupSession: 13 lines, commits: 1/);
  assert.equal(readFileSync(join(cwd, session), 'utf8'), 'uncommitted change');
  assert.equal(git('status', '--porcelain'), 'M ' + session);
});

test('a moved file starts fresh and a reversed churn range fails', context => {
  const { cwd, commit, write, run } = fixture(context);
  write(server + '/Other.java', 'package com.fumbbl.ffb.server;\nclass Other {}');
  const start = commit('start');
  const previous = server + '/match/Old.java';
  write(previous, 'package com.fumbbl.ffb.server.match;\nclass Old {}');
  commit('add');
  renameSync(join(cwd, previous), join(cwd, session));
  const end = commit('rename');
  const { files } = JSON.parse(run(end, start, '--json'));
  assert.equal(files.find(file => file.path === session).commits, 1);
  assert.equal(files.find(file => file.path.endsWith('/Other.java')).commits, 0);
  assert.throws(() => run(start, end), /merge-base/);
});

test('the review map separates native commands, mixed packages and external adapters', context => {
  const { write, commit, run } = fixture(context);
  write('README.md', 'fixture');
  const start = commit('start');
  const expected = {
    'net.commands.ClientCommandMove': 'shared engine',
    'server.GameState': 'shared engine',
    'server.FantasyFootballServer': 'transport',
    'server.net.ReceivedCommand': 'shared engine',
    'server.net.ServerCommunication': 'transport',
    'server.local.BrowserRequestTiming': 'transport',
    'server.match.worker.WorkerDeadline': 'match application',
    'server.match.worker.MatchPhases': 'match application',
    'server.match.worker.MatchTurnIndex': 'match application',
    'engine.PlayPhase': 'shared engine',
    'server.engine.PhaseRules': 'shared engine',
    'server.engine.bb2025.Bb2025Phases': 'rules',
    'server.match.FirebaseV2PrincipalAuthenticator': 'transport',
    'server.team.bb2025.TeamValidation': 'teams',
    'server.team.ObsoleteSavedTeamCleanup': 'teams',
    'server.team.JdbcObsoleteSavedTeamStore': 'persistence',
    'server.team.JdbcSavedTeamRepository': 'persistence',
    'server.skilluse.JdbcSkillUsePreferenceRepository': 'persistence',
    'server.skilluse.SkillUsePreferenceService': 'match application',
    'server.match.MatchRepository': 'match application',
    'server.engine.DecisionRules': 'shared engine',
    'server.engine.bb2025.Bb2025Decisions': 'rules',
    'server.engine.bb2025.PlannedBallTransfer': 'rules',
    'server.match.BlockPreviewPresentation': 'presentation',
    'server.match.MatchAnnouncementPresentation': 'presentation',
    'server.step.bb2025.start.StepBuyInducements': 'rules',
    'server.step.bb2025.StepEndTurn': 'rules',
    'server.step.bb2025.special.StepSpecialEffect': 'rules',
    'server.step.bb2025.shared.StepCatchScatterThrowIn': 'rules',
    'server.step.generator.bb2025.EndTurn': 'rules',
    'server.match.bb2025.DecisionPeriodEnd': 'rules',
    'server.match.bb2025.MatchSplashRules': 'presentation',
    'server.match.bb2025.SkillMarkerProjection': 'presentation',
    'server.match.CompactCoachTranscript': 'presentation',
    'server.match.CompactRetainedConcession': 'match application',
    'server.match.CompactMatchStore': 'persistence',
  };
  for (const type of Object.keys(expected)) {
    const pkg = type.slice(0, type.lastIndexOf('.'));
    const module = pkg === 'server.match.worker' ? 'ffb-match-worker' :
      pkg === 'server.team.bb2025' ? 'ffb-teams-bb2025' :
      type === 'server.team.ObsoleteSavedTeamCleanup' ? 'ffb-teams' :
      pkg.startsWith('server.') ? 'ffb-server' : 'ffb-common';
    write(`${module}/src/main/java/com/fumbbl/ffb/${type.replaceAll('.', '/')}.java`,
      `package com.fumbbl.ffb.${pkg};\n`);
  }
  const { files } = JSON.parse(run(commit('mixed packages'), start, '--json'));
  assert.deepEqual(Object.fromEntries(files.map(file => [file.type.slice('com.fumbbl.ffb.'.length), file.area])), expected);
});

test('a split package leaves a wildcard ambiguous while a named member has an owner', () => {
  const areas = [
    { pattern: /\.View$/, area: 'presentation' },
    { pattern: /\.match\./, area: 'match application' },
    { pattern: /.*/, area: 'transport' },
  ];
  const source = (path, text) => inventory({ scope: 'production', path, text }, areas);
  const adapter = source('Adapter.java', `package com.fumbbl.ffb.server.local;
    import com.fumbbl.ffb.server.match.*;
    import com.fumbbl.ffb.server.match.View.Field;`);
  resolveTargets([adapter, source('View.java', 'package com.fumbbl.ffb.server.match;'),
    source('Match.java', 'package com.fumbbl.ffb.server.match;')]);
  assert.equal(adapter.imports[0].package, 'com.fumbbl.ffb.server.match');
  assert.equal(adapter.imports[0].area, undefined);
  assert.equal(adapter.imports[1].area, 'presentation');
});
