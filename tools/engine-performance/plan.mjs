import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFile, stat, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { builtInPlan, isShort } from './baseline.mjs';

function fields(object, keys) {
  assert.ok(object && typeof object === 'object' && !Array.isArray(object) &&
    Object.keys(object).length === keys.length && keys.every(key => Object.hasOwn(object, key)),
  'Expected plan fields ' + keys.join(', '));
}

// The plan is data, never executable comparison code or an approval switch.
export function validatePlan(plan) {
  fields(plan, ['pairs', 'rule', 'falseAlarmRate', 'delaysMs']);
  const { pairs, rule, falseAlarmRate, delaysMs } = plan;
  assert.ok(Number.isSafeInteger(pairs) && pairs > 0, 'Expected a positive number of pairs');
  fields(rule, ['percent', 'requiredPairs']);
  assert.ok(Number.isFinite(rule.percent) && rule.percent >= 0, 'Invalid paired slowdown percent');
  assert.ok(Number.isSafeInteger(rule.requiredPairs) && rule.requiredPairs > 0 && rule.requiredPairs <= pairs,
    'Invalid number of requiredPairs');
  assert.ok(Number.isFinite(falseAlarmRate) && falseAlarmRate >= 0 && falseAlarmRate <= 1, 'Invalid comparison falseAlarmRate');
  fields(delaysMs, ['storage', 'restore', 'replay', 'training']);
  for (const [name, ms] of Object.entries(delaysMs)) {
    assert.ok(Number.isSafeInteger(ms * 1e6) && ms > 0 && typeof ms === 'number', 'Invalid delay for ' + name);
  }
  return plan;
}

export function runOrder({ pairs }, controls = false) {
  const sides = controls ? ['control', 'delayed'] : ['base', 'candidate'];
  return Array.from({ length: pairs }, (_, i) => sides.map(side => side + '-' + (i + 1))).flat();
}

export async function recordedPlan(path, root, { short, followUp } = {}) {
  assert.ok([path, short, followUp].filter(Boolean).length <= 1, 'Choose one of --plan, --short or --follow-up');
  assert.ok(short || followUp || path, 'Missing recorded plan. Supply --plan FILE, --short or --follow-up NAME');
  const metadata = async () => {
    const { ino, ctimeNs } = await stat(path, { bigint: true });
    return [ino, ctimeNs];
  };
  let original, bytes, input;
  try {
    if (path) original = await metadata();
    bytes = path ? await readFile(path) : Buffer.from(JSON.stringify(builtInPlan(followUp)) + '\n');
    input = JSON.parse(bytes);
  } catch {
    throw Error('Missing, unreadable or malformed recorded plan');
  }
  const settings = validatePlan(input);
  const sha256 = createHash('sha256').update(bytes).digest('hex');
  const copy = root && join(root, 'plan.json');
  if (copy) await writeFile(copy, bytes, { flag: 'wx' });
  async function check() {
    try {
      if (path) {
        assert.deepEqual(await metadata(), original);
        assert.ok(bytes.equals(await readFile(path)));
      }
      if (copy) assert.ok(bytes.equals(await readFile(copy)));
    } catch {
      throw Error('Recorded plan changed or disappeared during comparison');
    }
  }
  await check();
  const controlOrder = followUp || isShort(settings) ? [] : runOrder(settings, true);
  return { settings, sha256, order: runOrder(settings), controlOrder, followUp, check };
}
