// Opt-in destructive-process checks restricted to the isolated acceptance stack.
// No volumes or database records are removed; only a synthetic match row is locked.
import assert from 'node:assert/strict';
import { execFile, spawn } from 'node:child_process';
import { promisify } from 'node:util';
import { writeFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import { createHash } from 'node:crypto';

const run = promisify(execFile);
const project = 'ffb-v2-acceptance';
const server = `${project}-server-1`, database = `${project}-database-1`;
const delay = ms => new Promise(done => setTimeout(done, ms));

export function validateRecoveryTarget(container, service) {
  assert.equal(container?.Name, `/${project}-${service}-1`);
  assert.equal(container.Config?.Labels?.['com.docker.compose.project'], project);
  assert.equal(container.Config.Labels['com.docker.compose.service'], service);
  if (service === 'database') {
    const mounts = container.Mounts.filter(mount => mount.Destination === '/var/lib/mysql');
    assert.equal(mounts.length, 1);
    assert.equal(mounts[0].Type, 'volume');
    assert.equal(mounts[0].Name, `${project}_database`);
  } else {
    const ports = container.HostConfig?.PortBindings?.['22227/tcp'];
    assert.deepEqual(ports, [{ HostIp: '127.0.0.1', HostPort: '22235' }]);
  }
}

export function recoveryComparable(view) {
  // Recipient-specific forecasts and sampled clocks do not alter persisted play.
  const { clock, threats, blockPreview, ...fields } = view;
  if (fields.reaction) { const { serverNow, ...reaction } = fields.reaction; fields.reaction = reaction; }
  return fields;
}

export function retainedRecoveryResults(results, matchId) {
  assert.match(matchId, /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/);
  assert.ok(Array.isArray(results) && results.length > 0);
  const points = new Set();
  for (const result of results) {
    assert.equal(result.formatVersion, 4);
    assert.equal(result.matchId, matchId);
    assert.ok(['pending-decision', 'terminal-pending', 'terminal-committed'].includes(result.point));
    assert.ok(!points.has(result.point)); points.add(result.point);
    assert.equal(result.exitCode, 137); assert.equal(result.exactRetry, true);
    assert.equal(result.participantsRestored, 2); assert.equal(result.storageUnchanged, true);
    assert.match(result.storageFingerprint, /^[a-f0-9]{64}$/);
  }
  return structuredClone(results);
}

export function v2ProcessRecovery({ pages, output, matchId, state, wire, origin, previousResults = [] }) {
  const results = [...previousResults], done = new Set(results.map(result => result.point));
  let pending, release;
  async function inspect(service) {
    const name = service === 'server' ? server : database;
    const { stdout } = await run('docker', ['inspect', '--type', 'container', name], { windowsHide: true });
    const [container] = JSON.parse(stdout); validateRecoveryTarget(container, service); return container;
  }
  function id() { const value = matchId(); assert.match(value, /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/); return value; }
  function sql(query) {
    return new Promise((doneQuery, reject) => {
      const child = spawn('docker', ['exec', '-i', database, 'sh', '-c',
        'exec mariadb -uroot -p"$(cat /run/secrets/db_root_password)" --batch --raw --skip-column-names ffb_local'], { windowsHide: true });
      const chunks = []; child.stdout.on('data', chunk => chunks.push(chunk)); child.stderr.on('data', () => {});
      child.once('error', reject);
      child.once('close', code => code === 0 ? doneQuery(Buffer.concat(chunks).toString().trim()) : reject(Error(`Recovery SQL failed: ${code}`)));
      child.stdin.end(query);
    });
  }
  async function fingerprint() {
    const value = id();
    const rows = await sql(`
      START TRANSACTION WITH CONSISTENT SNAPSHOT;
      SELECT 'snapshot', storage_version, generation, revision, checksum, digest, SHA2(snapshot,256),
        SHA2(summary,256), computer_work_until, terminal, playable_until
        FROM compact_state WHERE match_id='${value}';
      SELECT 'record', revision, generation, SHA2(record_json,256), SHA2(keyframe,256)
        FROM compact_record WHERE match_id='${value}' ORDER BY revision;
      SELECT 'receipt', actor, request_id, fingerprint, revision, code, SHA2(errors,256)
        FROM compact_receipt WHERE match_id='${value}' ORDER BY actor, request_id;
      COMMIT;
    `);
    assert.ok(rows.startsWith('snapshot\t') && rows.includes('\nrecord\t'), 'Match has a durable snapshot and records');
    return rows;
  }
  async function restart(point, views, beforeStorage, outstanding) {
    await inspect('database'); const before = await inspect('server');
    assert.equal(before.State.Running, true);
    beforeStorage ??= await fingerprint();
    let last = outstanding;
    if (!last) {
      const receipts = new Set(beforeStorage.split('\n').filter(row => row.startsWith('receipt\t')).map(row => {
        const [, , request, , revision, code] = row.split('\t');
        return code === 'ACCEPTED' ? `${request}/${revision}` : null;
      }));
      const requests = await Promise.all(pages.slice(0, 2).map(page => page.evaluate(() => window.__acceptance.outgoing)));
      const candidates = requests.flatMap((frames, index) => frames.filter(request => request.type === 'setup'
        && receipts.has(`${request.requestId}/${views[index].revision}`)).map(request => ({ request, index })));
      last = candidates.at(-1);
    }
    assert.ok(last, `${point}: request available for exact retry`);
    assert.match(before.Id, /^[a-f0-9]{64}$/);
    await run('docker', ['kill', '--signal', 'KILL', before.Id], { windowsHide: true });
    let killed;
    try {
      killed = await inspect('server'); assert.equal(killed.Id, before.Id);
      assert.equal(killed.State.ExitCode, 137); assert.equal(killed.State.OOMKilled, false);
    } finally {
      // Restore the verified container even when post-kill inspection fails.
      try { await release?.(); release = undefined; }
      finally { await run('docker', ['start', before.Id], { windowsHide: true }); }
    }
    let after;
    for (let attempt = 0; attempt < 90; attempt++) {
      after = await inspect('server'); if (after.State.Health?.Status === 'healthy') break; await delay(1000);
    }
    assert.equal(after.State.Health?.Status, 'healthy'); assert.equal(after.Image, before.Image);
    assert.notEqual(after.State.StartedAt, before.State.StartedAt);
    // Completed matches reject new live spectators; coaches still load the final snapshot.
    const participants = pages.slice(0, 2);
    if (views[0].phase === 'FULL_TIME' && pages.length > 2) {
      for (const spectator of pages.splice(2)) await spectator.close();
    }
    await Promise.all(pages.map((page, index) => page.goto(`${origin}/play/match?matchId=${id()}${index > 1 ? '&watch=1' : ''}`)));
    await Promise.all(pages.map(page => page.getByLabel('Live match pitch').waitFor()));
    for (let index = 0; index < participants.length; index++) {
      await participants[index].waitForFunction(revision => window.__acceptance.incoming.some(message => message.state?.revision === revision), views[index].revision);
      assert.deepEqual(recoveryComparable(await state(participants[index])), recoveryComparable(views[index]), `${point}: participant ${index}`);
    }
    assert.equal(await fingerprint(), beforeStorage, 'Restart preserves the committed snapshot, records and receipts');
    const requester = participants[last.index];
    const revision = views[last.index].revision + (outstanding ? 1 : 0);
    let response;
    if (outstanding) {
      // The request is retained by the production client across reload. Observe
      // its reply without sending a frame that bypasses client correlation.
      await requester.getByRole('button', { name: 'Repeat retained request', exact: true }).click();
      const reply = await requester.waitForFunction(requestId => window.__acceptance.incoming
        .find(message => message.type === 'coachOffer' && message.requestId === requestId), last.request.requestId);
      response = await reply.jsonValue();
    } else {
      response = await wire(requester, last.request);
    }
    assert.equal(response.code, 'ACCEPTED');
    assert.equal(response.duplicate, !outstanding);
    assert.equal(response.type, 'coachOffer');
    assert.equal(response.revision, revision);
    let committed = beforeStorage;
    if (outstanding) {
      await Promise.all(participants.map(page => page.waitForFunction(revision => window.__acceptance.incoming
        .some(message => message.type === 'setupState' && message.state?.revision === revision
          && message.state.phase === 'FULL_TIME'), revision)));
      committed = await fingerprint();
      assert.notEqual(committed, beforeStorage, 'Retry commits the previously uncommitted terminal request');
      const repeat = await wire(requester, last.request);
      assert.equal(repeat.code, 'ACCEPTED'); assert.equal(repeat.duplicate, true); assert.equal(repeat.revision, revision);
    } else {
      assert.deepEqual(recoveryComparable(await state(requester)), recoveryComparable(views[last.index]));
    }
    assert.equal(await fingerprint(), committed, 'Exact duplicate preserves snapshot, records and receipts');
    results.push({ formatVersion: 4, point, matchId: id(), revision: views[0].revision, phase: views[0].phase, exitCode: killed.State.ExitCode,
      image: after.Image, exactRetry: true, participantsRestored: 2, storageUnchanged: true,
      storageFingerprint: createHash('sha256').update(beforeStorage).digest('hex') });
    await writeFile(resolve(output, 'process-recovery.json'), JSON.stringify(results, null, 2));
    console.log(`V2 process recovery passed: ${point}`);
  }
  return {
    get pending() { return pending; },
    async inspect(view) {
      const point = view.prompt && view.revision > 0 ? 'pending-decision' : view.phase === 'FULL_TIME' ? 'terminal-committed' : null;
      if (!point || done.has(point)) return;
      await restart(point, await Promise.all(pages.slice(0, 2).map(state))); done.add(point);
    },
    async beforeAction(view, action) {
      if (view.half !== 2 || view.homeTurn !== 8 || view.awayTurn !== 8 || action?.kind !== 'endTurn' || done.has('terminal-pending')) return;
      await inspect('server'); await inspect('database'); const value = id();
      const beforeStorage = await fingerprint();
      const views = await Promise.all(pages.slice(0, 2).map(state));
      const index = action.actor === 'home' ? 0 : 1;
      const sent = await pages[index].evaluate(() => window.__acceptance.outgoing.length);
      const child = spawn('docker', ['exec', '-i', database, 'sh', '-c',
        'exec mariadb -uroot -p"$(cat /run/secrets/db_root_password)" --batch --raw --skip-column-names --unbuffered ffb_local'], { windowsHide: true });
      const connectionId = await new Promise((locked, reject) => {
        let text = ''; const timer = setTimeout(() => { child.kill(); reject(Error('Terminal row lock timed out')); }, 15000);
        child.stdout.on('data', chunk => { text += chunk; const match = /V2_LOCK:(\d+)/.exec(text); if (match) { clearTimeout(timer); locked(Number(match[1])); } });
        child.stderr.on('data', () => {}); child.once('error', error => { clearTimeout(timer); reject(error); });
        child.once('close', () => { clearTimeout(timer); reject(Error('Terminal row lock exited')); });
        child.stdin.end(`START TRANSACTION; SELECT match_id FROM ffb_prepared_matches WHERE match_id='${value}' FOR UPDATE; SELECT CONCAT('V2_LOCK:',CONNECTION_ID()); DO SLEEP(90); ROLLBACK;`);
      });
      release = () => sql(`KILL ${connectionId};`).catch(() => {});
      pending = (async () => {
        try {
          const deadline = Date.now() + 15000;
          while (Date.now() < deadline) {
            const locked = await sql(`SELECT COUNT(*) FROM information_schema.INNODB_LOCK_WAITS w
              JOIN information_schema.INNODB_TRX t ON t.trx_id=w.blocking_trx_id
              WHERE t.trx_mysql_thread_id=${connectionId};`);
            if (Number(locked) > 0) {
              const request = await pages[index].evaluate(({ sent, revision, actionId }) =>
                window.__acceptance.outgoing.slice(sent).find(request => request.type === 'setup'
                  && request.operation === 'action' && request.expectedRevision === revision && request.actionId === actionId),
                { sent, revision: view.revision, actionId: action.id });
              assert.ok(request, 'Terminal request reached the seal lock');
              await restart('terminal-pending', views, beforeStorage, { request, index });
              done.add('terminal-pending');
              return;
            }
            await delay(100);
          }
          throw Error('Terminal transaction did not reach the locked seal boundary');
        } finally { await release?.(); release = undefined; }
      })();
      pending.catch(() => {});
    },
    async finishPending() { if (pending) { const current = pending; try { await current; } finally { pending = undefined; } } },
    async close() { await release?.(); await pending?.catch(() => {}); },
    assertComplete() { for (const point of ['pending-decision', 'terminal-pending', 'terminal-committed']) assert.ok(done.has(point), `Missing process recovery point: ${point}`); },
  };
}
