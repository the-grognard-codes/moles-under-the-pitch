// Run capture in each isolated server test build, then compare the two synthetic observations.
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { readFile } from 'node:fs/promises';

import { compare } from './engine-comparison.mjs';
import { javaHost } from './engine-replay.mjs';

async function capture(file) {
  const { java, classpath, jvmArguments } = await javaHost();
  execFileSync(java, ['-Xmx1024m', '-XX:ActiveProcessorCount=1', ...jvmArguments, '-cp', classpath,
    'com.fumbbl.ffb.server.match.DecisionComparison', file], { stdio: 'inherit' });
}

async function read(file) {
  return JSON.parse(await readFile(file, 'utf8'));
}

function check(base, candidate) {
  compare(base, candidate, 'decision');
  const { block, pending, restored, reaction, expired, resumed } = candidate;
  compare(pending, restored, 'restored');
  compare(expired, resumed, 'resumed');
  assert.equal(reaction.actor, 'away');
  assert.equal(reaction.normalHome, true);
  assert.equal(reaction.paused, true);
  assert.equal(reaction.allowanceMs, 30_000);
  assert.equal(pending.home.actor, reaction.actor);
  assert.equal(expired.home.actor, 'home');
  for (const view of [block.offered, block.pair0, block.pair1, pending, expired]) {
    const actor = view.home.actor;
    assert.equal(view.away.actor, actor);
    assert.equal(view.spectator.actor, actor);
    assert.deepEqual(view.spectator.actions, []);
    assert.equal(view.spectator.prompt, null);
    assert.deepEqual(view[actor === 'home' ? 'away' : 'home'].actions, []);
    assert.ok(view[actor].actions.length > 0);
  }
  for (const view of [block.pair0, block.pair1, expired]) assert.ok(view.outcomes.length > 0);
  const targets = block.choices.map(choice => choice.context.blocks.map(hit => hit.targetPlayerId));
  assert.equal(new Set(targets[0]).size, 2);
  assert.deepEqual(targets[1], targets[0].toReversed());
  const wrongOwner = structuredClone(candidate);
  wrongOwner.reaction.actor = 'home';
  const reversed = structuredClone(candidate);
  reversed.block.choices.reverse();
  assert.throws(() => compare(base, wrongOwner, 'decision'), /^Error: decision\.reaction\.actor expected "away", got "home"$/);
  assert.throws(() => compare(base, reversed, 'decision'), /^Error: decision\.block\.choices\[0\]\.actionId expected /);
  console.log('Decisions match. Controls detected decision.reaction.actor and decision.block.choices[0].actionId.');
}

const [mode, first, second, ...extra] = process.argv.slice(2);
if (mode === 'capture' && first && !second) await capture(first);
else if (mode === 'compare' && first && second && !extra.length) check(await read(first), await read(second));
else throw Error('Expected capture NEW_FILE | compare BASE CANDIDATE');
