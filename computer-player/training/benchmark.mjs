// Compare full matches with the same seeds and decision limit in each configuration.
import { run } from './run.mjs';
import { argumentsOf } from './config.mjs';
import { atomicJson } from './records.mjs';

export const configurations = [
  { workers: 1, matchesPerJvm: 1, recycle: 1 },
  { workers: 1, matchesPerJvm: 2, recycle: 50 },
  { workers: 2, matchesPerJvm: 1, recycle: 50 },
];

export async function benchmark(input, runPair = run, now = Date.now) {
  const total = Number(input.budgetSeconds ?? 180);
  if (!Number.isSafeInteger(total) || total < 1) throw Error('Invalid budgetSeconds');
  const deadline = now() + total * 1000;
  const results = [];
  for (const [index, config] of configurations.entries()) {
    const remaining = Math.floor((deadline - now()) / 1000);
    if (remaining < 1) {
      results.push({ ...config, budgetSeconds: 0, status: 'budget_exhausted', skipped: true });
      continue;
    }
    const budgetSeconds = Math.max(1, Math.floor(remaining / (configurations.length - index)));
    try {
      const summary = await runPair({ ...input, games: 2, home: 'gobbo', away: 'gobbo', ...config, budgetSeconds });
      const sample = summary.samples.at(-1);
      const status = sample?.completed === 2 ? 'complete' : summary.failures.budget_exhausted ? 'budget_exhausted' : 'failed';
      results.push({ ...config, budgetSeconds, status, durationMs: summary.durationMs, sample,
        failures: summary.failures, contended: summary.machine.contended });
    } catch (error) {
      results.push({ ...config, budgetSeconds, status: 'unavailable', unavailable: error.message });
    }
  }
  return results;
}

async function main() {
  let input, results;
  try {
    input = argumentsOf();
    results = await benchmark(input);
  } catch (error) {
    console.error(error.message);
    process.exitCode = 2;
    return;
  }
  await atomicJson(`${input.output ?? '.tools/training'}/benchmark.json`, results);
  console.log(JSON.stringify(results, null, 2));
  if (results.some(result => result.status !== 'complete')) process.exitCode = 1;
}

if (import.meta.main) await main();
