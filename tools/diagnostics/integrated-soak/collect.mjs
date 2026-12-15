import { closeSync, openSync, readFileSync, readSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

// Attempt every cleanup step. Retain only step names in the local metadata
// because subprocess errors can include credentials or invitation URLs.
export async function withCleanup(metadata, work, steps) {
  let failure;
  try {
    await work();
  } catch (error) {
    failure = error;
  }
  for (const [name, step] of Object.entries(steps)) {
    try {
      await step();
    } catch (error) {
      (metadata.cleanupFailures ??= []).push(name);
      console.error('Soak cleanup failed:', name);
      failure ??= error;
    }
  }
  if (failure) throw failure;
}

export function histogram(text) {
  const rows = text.split(/\r?\n/).filter(line => /^\s*\d+:\s+\d+\s+\d+\s+/.test(line)).slice(0, 50);
  if (rows.length !== 50) throw Error('Incomplete heap census');
  return rows;
}

export function readEvents(dir) {
  return readFileSync(join(dir, 'browser.jsonl'), 'utf8').trim().split(/\r?\n/).filter(Boolean).map(JSON.parse);
}

export function parseTimings(text) {
  return text.split(/\r?\n/).filter(line => line.startsWith('FFB_BROWSER_TIMING '))
    .map(line => JSON.parse(line.slice('FFB_BROWSER_TIMING '.length)));
}

// A sustained trace can exceed Node's maximum string size. Discard the detailed
// phase traces as we read and retain only the bounded worker records.
export function readTimings(dir, { live = false } = {}) {
  const fd = openSync(join(dir, 'server.log'), 'r');
  const buffer = Buffer.alloc(1024 * 1024);
  const decoder = new TextDecoder();
  const result = [];
  let carry = '';
  try {
    for (;;) {
      const bytes = readSync(fd, buffer);
      if (!bytes) break;
      const chunk = carry + decoder.decode(buffer.subarray(0, bytes), { stream: true });
      const boundary = chunk.lastIndexOf('\n') + 1;
      result.push(...parseTimings(chunk.slice(0, boundary)));
      carry = chunk.slice(boundary);
    }
    // A live writer may still be appending the last JSON line. Final reads stay strict.
    if (!live) result.push(...parseTimings(carry + decoder.decode()));
    return result;
  } finally {
    closeSync(fd);
  }
}

export function checkContainer(container, project, service) {
  const labels = container.Config.Labels;
  if (labels['com.docker.compose.project'] !== project || labels['com.docker.compose.service'] !== service
    || container.State.Health?.Status !== 'healthy' || container.RestartCount || container.State.OOMKilled)
    throw Error('Dedicated stack identity or health mismatch');
  return container.Image;
}

export function save(dir, name, data) {
  writeFileSync(join(dir, name), JSON.stringify(data, null, 2) + '\n', { mode: 0o600 });
}
