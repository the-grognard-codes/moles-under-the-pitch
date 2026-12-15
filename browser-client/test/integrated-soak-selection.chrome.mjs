// Run explicitly with node --test on the desktop soak host with Chrome installed.
import assert from 'node:assert/strict';
import { after, before, test } from 'node:test';
import { chromium } from 'playwright';
import { playSoakDecision } from './integrated-soak-coach.mjs';
import { prepareLobby } from './integrated-soak-match.mjs';

let browser;
before(async () => { browser = await chromium.launch({ channel: 'chrome' }); });
after(async () => { await browser?.close(); });

async function lobbyFixture(t, recover) {
  const teams = ['private-home', 'private-away'];
  const visits = [0, 0], failures = [];
  const pages = await Promise.all(teams.map(async (team, index) => {
    const page = await browser.newPage();
    t.after(() => page.close());
    await page.route('**/play', route => {
      visits[index]++;
      const connected = !index || (recover && visits[index] === 2);
      return route.fulfill({ contentType: 'text/html', body: `
        <script>window.__integratedSoak = { socket: {readyState: ${connected ? 1 : 3}}, authenticated: ${connected} };</script>
        <button>Human Opponent</button>
        <section aria-label="Match preparation">
          <label>Saved team <select><option value="">Choose</option>
            <option value="${team}">Private name</option></select></label>
          <button onclick="document.title='created'">Create game</button>
        </section>` });
    });
    return page;
  }));
  const run = () => prepareLobby(pages, teams, 'http://127.0.0.1:22235',
    async (event, row) => failures.push({ event, ...row }), 1000);
  return { run, visits, failures, pages, teams };
}

test('a disconnected coach with a stale team option recovers before game creation', async t => {
  const { run, visits, failures, pages, teams } = await lobbyFixture(t, true);
  await run();
  assert.deepEqual(visits, [2, 2]);
  assert.deepEqual(await Promise.all(pages.map(page => page.locator('select').inputValue())), teams);
  assert.equal(await pages[0].title(), '');
  assert.equal(failures.find(row => row.recipient === 'away').authenticated, false);
  assert.doesNotMatch(JSON.stringify(failures), /private|127\.0\.0/i);
});

test('an unavailable lobby stops after one retry without creating a match', async t => {
  const { run, visits, failures, pages } = await lobbyFixture(t, false);
  await assert.rejects(run(), /after two attempts/);
  assert.deepEqual(visits, [2, 2]);
  assert.equal(failures.at(-1).stage, 'readiness');
  assert.equal(await pages[0].title(), '');
});

const view = { matchId: 'fixture', revision: 5, phase: 'PLAY', turnMode: 'REGULAR', callerRole: 'home' };
const action = { kind: 'select', id: 'private-player', label: 'Private label' };

async function fixture(t) {
  const page = await browser.newPage();
  t.after(() => page.close());
  await page.setContent(`
    <main data-revision="5" data-playback-active="true" data-request-pending="private-request">
      <button aria-expanded="false" onclick="this.setAttribute('aria-expanded','true'); panel.hidden=false">Debug</button>
      <section hidden id="panel">
        <button onclick="panel.hidden=true">Close debug panel</button>
        <select aria-label="Server action" onchange="window.selections++">
          <option value="">Select</option><option value="private-player">Private label</option>
        </select>
      </section>
      <button onclick="window.commits++; window.__integratedSoak.view.revision++">Confirmed!</button>
    </main>`);
  await page.evaluate(view => {
    window.__integratedSoak = { outgoing: 0, view };
    window.selections = window.commits = 0;
  }, view);
  return page;
}

test('waits through playback, retries the same draft once and confirms once', async t => {
  const page = await fixture(t);
  let choices = 0;
  const timeouts = [];
  const next = await playSoakDecision(page, view, () => { choices++; return action; }, async (event, row) => {
    if (event !== 'selection-timeout') return;
    timeouts.push(row);
    assert.equal(await page.evaluate(() => window.selections), 0);
    await page.evaluate(() => {
      const root = document.querySelector('main');
      root.dataset.playbackActive = 'false';
      root.dataset.requestPending = '';
    });
  }, 600);
  assert.equal(next.revision, 6);
  assert.equal(choices, 1);
  assert.equal(timeouts.length, 1);
  assert.equal(timeouts[0].playbackActive, true);
  assert.equal(timeouts[0].requestPending, true);
  assert.doesNotMatch(JSON.stringify(timeouts), /private/i);
  assert.deepEqual(await page.evaluate(() => [window.selections, window.commits]), [1, 1]);
});

test('a changed revision cancels the retry without confirming the old draft', async t => {
  const page = await fixture(t);
  const attempts = [];
  await assert.rejects(playSoakDecision(page, view, () => action, async (event, row) => {
    if (event !== 'selection-timeout') return;
    attempts.push(row.attempt);
    await page.evaluate(() => { window.__integratedSoak.view.revision++; });
  }, 600), /Decision changed before draft selection/);
  assert.deepEqual(attempts, [1]);
  assert.deepEqual(await page.evaluate(() => [window.selections, window.commits]), [0, 0]);
});

test('missing option stops after two attempts without a commit or private diagnostics', async t => {
  const page = await fixture(t);
  await page.evaluate(() => {
    const root = document.querySelector('main');
    root.dataset.playbackActive = 'false';
    root.dataset.requestPending = '';
    document.querySelector('select').remove(1);
  });
  const timeouts = [];
  await assert.rejects(playSoakDecision(page, view, () => action, async (event, row) => {
    if (event === 'selection-timeout') timeouts.push(row);
  }, 600), { name: 'TimeoutError' });
  assert.deepEqual(timeouts.map(row => [row.attempt, row.dropdownPresent, row.optionPresent]),
    [[1, true, false], [2, true, false]]);
  assert.doesNotMatch(JSON.stringify(timeouts), /private/i);
  assert.equal(await page.evaluate(() => window.commits), 0);
});
