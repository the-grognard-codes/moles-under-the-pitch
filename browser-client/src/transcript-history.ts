import type { TranscriptPage, TranscriptRecord } from './transcript-protocol.ts';

export function sameValue(left: unknown, right: unknown): boolean {
  if (left === right) return true;
  if (!left || !right || typeof left !== 'object' || typeof right !== 'object') return false;
  if (Array.isArray(left) !== Array.isArray(right)) return false;
  const a = left as Record<string, unknown>, b = right as Record<string, unknown>;
  const keys = Object.keys(a);
  return keys.length === Object.keys(b).length
    && keys.every(key => Object.hasOwn(b, key) && sameValue(a[key], b[key]));
}

/** Pages validate their own native commands. Check order between retained records, including across holes. */
export function validateTranscriptOrder(records: readonly Pick<TranscriptRecord, 'at' | 'native'>[]) {
  let time = 0, command = 0;
  for (const record of records) {
    if (record.at < time) throw Error('Public history time moved backward');
    time = record.at;
    if (!record.native.length) continue;
    if (Number(record.native[0].commandNr) <= command) throw Error('Public history commands moved backward');
    command = Number(record.native.at(-1)!.commandNr);
  }
}

/** A contiguous immutable window of public history, starting at any revision. */
export class TranscriptHistory {
  private entries: TranscriptRecord[] = [];
  private lastCommand = 0;

  private readonly from: number;

  constructor(from = 0) { this.from = from; }

  get records(): TranscriptRecord[] { return this.entries; }

  /** A future page requires a catch-up read; duplicate/overlapping pages are safe. */
  accept(page: TranscriptPage): boolean {
    const offset = page.from - this.from;
    if (offset < 0 || offset > this.entries.length) return false;
    const overlap = Math.min(page.records.length, this.entries.length - offset);
    for (let index = 0; index < overlap; index++) {
      if (!sameValue(this.entries[offset + index], page.records[index])) throw Error('Conflicting public history');
    }
    const appended = page.records.slice(overlap);
    let time = this.entries.at(-1)?.at ?? 0, command = this.lastCommand;
    for (const record of appended) {
      if (record.at < time) throw Error('Public history time moved backward');
      time = record.at;
      for (const native of record.native) {
        if (!Number.isSafeInteger(native.commandNr) || Number(native.commandNr) <= command)
          throw Error('Public history commands moved backward');
        command = Number(native.commandNr);
      }
    }
    if (appended.length) this.entries = [...this.entries, ...appended];
    this.lastCommand = command;
    return true;
  }
}
