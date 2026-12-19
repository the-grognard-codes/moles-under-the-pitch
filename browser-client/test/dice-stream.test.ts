import { test } from 'node:test';
import assert from 'node:assert/strict';

import { DiceStream } from '../src/dice-stream.ts';
import { diceRollGroups, reportedDice } from '../src/dice-presentation.ts';
import type { DiceMoment } from '../src/dice-presentation.ts';

const roll = (face: string, label = 'Dodge'): DiceMoment => ({ label, faces: [face], subjectId: 'runner',
  selected: null, rollKey: `native:${face}`, rolls: [{ kind: 'd6', face, label }] });

test('only contiguous native groups are simultaneous, including mixed casualty dice', () => {
  const moment: DiceMoment = { label: 'Armour; Injury; Casualty', faces: ['6', '5', '4', '3', '2', '1'],
    subjectId: 'victim', selected: null, rolls: [
      { label: 'Armour', kind: 'd6', face: '6' }, { label: 'Armour', kind: 'd6', face: '5' },
      { label: 'Injury', kind: 'd6', face: '4' }, { label: 'Injury', kind: 'd6', face: '3' },
      { label: 'Casualty', kind: 'd16', face: '2' }, { label: 'Casualty', kind: 'd6', face: '1' }
    ] };
  assert.deepEqual(diceRollGroups(moment).map(group => [group.label, group.faces]), [
    ['Armour', ['6', '5']], ['Injury', ['4', '3']], ['Casualty', ['2', '1']]
  ]);
  assert.equal(moment.faces.length, 6, 'Grouping does not mutate the native report');
  const block = { ...roll('POW'), rolls: undefined };
  assert.deepEqual(diceRollGroups(block), [block]);
});

test('adjacent native reports stream and expire independently with stable identity', context => {
  context.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 10000 });
  let shown: DiceMoment | null = null;
  const stream = new DiceStream(moment => { shown = moment; });
  const current = () => shown as DiceMoment | null;
  stream.enqueue(roll('5'), 'action');
  const firstKey = current()!.groups![0].key;
  context.mock.timers.tick(100);
  stream.enqueue(roll('4'), 'action');
  stream.enqueue(roll('3', 'Rush'), 'action');
  assert.deepEqual(current()?.faces, ['5']);
  context.mock.timers.tick(900);
  assert.deepEqual(current()?.faces, ['5', '4']);
  assert.equal(current()?.groups?.[0].key, firstKey);
  const second = current()!.groups![1];
  context.mock.timers.tick(1000);
  assert.deepEqual(current()?.faces, ['5', '4', '3']);
  assert.deepEqual(current()?.groups?.map(group => group.rollKey), ['native:5', 'native:4', 'native:3']);
  context.mock.timers.tick(600);
  assert.equal(current()?.groups?.[0].exiting, true, 'Exit starts after entrance plus the full hold');
  context.mock.timers.tick(200);
  assert.deepEqual(current()?.faces, ['4', '3']);
  assert.equal(current()?.groups?.[0], second);
  context.mock.timers.tick(1000);
  assert.deepEqual(current()?.faces, ['3']);
  context.mock.timers.tick(1000);
  assert.equal(current(), null);
});

test('a pinned mandatory roll replaces the backlog and survives until cleared', context => {
  context.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 10000 });
  let shown: DiceMoment | null = null;
  const stream = new DiceStream(moment => { shown = moment; });
  const current = () => shown as DiceMoment | null;
  stream.enqueue(roll('5'), 'action'); stream.enqueue(roll('4'), 'action');
  stream.enqueue(roll('1'), 'action', true);
  context.mock.timers.tick(10000);
  assert.deepEqual(current()?.faces, ['1']);
  stream.clear();
  context.mock.timers.tick(10000);
  assert.equal(current(), null);
});

test('a different sequence and a reconnect snapshot cancel pending and expiry timers', context => {
  context.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 10000 });
  let shown: DiceMoment | null = null;
  const stream = new DiceStream(moment => { shown = moment; });
  const current = () => shown as DiceMoment | null;
  stream.enqueue(roll('5'), 'old'); stream.enqueue(roll('4'), 'old');
  context.mock.timers.tick(200);
  stream.enqueue(roll('3'), 'new');
  context.mock.timers.tick(1000);
  assert.deepEqual(current()?.faces, ['3']);
  stream.enqueue(roll('2'), 'new', false, true);
  context.mock.timers.tick(200);
  assert.deepEqual(current()?.faces, ['2']);
  stream.clear();
  context.mock.timers.tick(3000);
  assert.equal(current(), null);
});

test('replay scales cadence, entrance, visibility and evaporation together', context => {
  context.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 10000 });
  let shown: DiceMoment | null = null;
  const stream = new DiceStream(moment => { shown = moment; });
  const current = () => shown as DiceMoment | null;
  stream.enqueue(roll('5'), 'replay', false, false, 4);
  stream.enqueue(roll('4'), 'replay', false, false, 4);
  context.mock.timers.tick(249);
  assert.deepEqual(current()?.faces, ['5']);
  context.mock.timers.tick(1);
  assert.deepEqual(current()?.faces, ['5', '4']);
  context.mock.timers.tick(400);
  assert.equal(current()?.groups?.[0].exiting, true);
  context.mock.timers.tick(50);
  assert.deepEqual(current()?.faces, ['4']);
  context.mock.timers.tick(250);
  assert.equal(current(), null);
});

test('important rolls double only the hold and retain independent entrance and exit phases', context => {
  context.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 0 });
  let shown: DiceMoment | null = null;
  const stream = new DiceStream(moment => { shown = moment; });
  const current = () => shown as DiceMoment | null;
  stream.enqueue({ ...roll('6', 'Armor'), emphasized: true, outcome: 'armor' }, 'action');
  context.mock.timers.tick(4999);
  assert.equal(current()?.groups?.[0].exiting, undefined);
  context.mock.timers.tick(1);
  assert.equal(current()?.groups?.[0].exiting, true);
  context.mock.timers.tick(199);
  assert.equal(current()?.outcome, 'armor');
  context.mock.timers.tick(1);
  assert.equal(current(), null);
});

test('snapshots remain static for inspection and are replaced without old timers or history', context => {
  context.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 0 });
  let shown: DiceMoment | null = null;
  const stream = new DiceStream(moment => { shown = moment; });
  const current = () => shown as DiceMoment | null;
  stream.enqueue(roll('5'), 'action'); stream.enqueue(roll('6'), 'action');
  stream.enqueue(roll('2'), 'action', false, true);
  context.mock.timers.tick(30000);
  assert.deepEqual(current()?.faces, ['2']);
  assert.equal(current()?.static, true);
  assert.equal(current()?.rollKey, undefined);
  stream.enqueue(roll('4'), 'action');
  assert.deepEqual(current()?.faces, ['4']);
  context.mock.timers.tick(2800);
  assert.equal(current(), null);
});

test('a resolved pinned choice evaporates without keeping a backlog alive', context => {
  context.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 0 });
  let shown: DiceMoment | null = null;
  const stream = new DiceStream(moment => { shown = moment; });
  const current = () => shown as DiceMoment | null;
  stream.enqueue(roll('5'), 'action', true);
  stream.release();
  assert.equal(current()?.groups?.[0].exiting, true);
  context.mock.timers.tick(200);
  assert.equal(current(), null);
});

test('reduced motion uses static symbols and no entrance or exit delay', context => {
  context.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 0 });
  let shown: DiceMoment | null = null;
  const stream = new DiceStream(moment => { shown = moment; });
  const current = () => shown as DiceMoment | null;
  stream.enqueue(roll('5'), 'action', false, false, 1, true);
  assert.equal(current()?.static, true);
  context.mock.timers.tick(2400);
  assert.equal(current(), null);
});

test('kick-off 2D6 expire together after one settled second, and fixed events have no roll', context => {
  context.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 10000 });
  assert.equal(reportedDice({ reportId: 'kickoffResult', kickoffRoll: [] }), null);
  const dice = reportedDice({ reportId: 'kickoffResult', kickoffRoll: [2, 6], kickoffResult: 'Brilliant Coaching' })!;
  assert.deepEqual(diceRollGroups(dice).map(group => [group.label, group.faces]), [['Kick-off', ['2', '6']]]);
  assert.equal(dice.presentation?.result, undefined);
  for (const rate of [1, 2, 4]) {
    const shown: (DiceMoment | null)[] = [];
    const stream = new DiceStream(moment => shown.push(moment));
    let done = false;
    stream.enqueue({ ...dice, kickoffRoll: true }, 'kick', false, false, rate);
    stream.whenEmpty(() => { done = true; });
    context.mock.timers.tick(1620 / rate - 1);
    assert.ok(!shown.at(-1)?.exiting);
    context.mock.timers.tick(1);
    assert.ok(shown.at(-1)?.exiting);
    assert.equal(done, false);
    context.mock.timers.tick(200 / rate);
    assert.equal(shown.at(-1), null);
    assert.equal(done, true);
  }
});
