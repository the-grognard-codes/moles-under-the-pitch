import { sameValue } from './transcript-history.ts';

/** A bounded, sparse cache of immutable entries keyed by their durable index. */
export class HistoryCache<T extends { index: number }> {
  private readonly entries = new Map<number, T>();
  private readonly capacity: number;
  private readonly validateOrder?: (items: T[]) => void;

  constructor(capacity: number, validateOrder?: (items: T[]) => void) {
    this.capacity = capacity;
    this.validateOrder = validateOrder;
  }

  accept(items: readonly T[]) {
    if (!items.length) return;
    const added = new Map<number, T>();
    for (const item of items) {
      const prior = this.entries.get(item.index) ?? added.get(item.index);
      if (prior && !sameValue(prior, item)) throw Error('Conflicting public history');
      if (!prior) added.set(item.index, item);
    }
    if (added.size && this.validateOrder)
      this.validateOrder([...this.entries.values(), ...added.values()].sort((left, right) => left.index - right.index));
    for (const item of items) {
      const prior = this.entries.get(item.index);
      this.entries.delete(item.index);
      this.entries.set(item.index, prior ?? item);
    }
    while (this.entries.size > this.capacity) this.entries.delete(this.entries.keys().next().value!);
  }

  get(index: number) { return this.entries.get(index); }

  /** Protect the requested window while its holes are filled. */
  retain(from: number, end: number) {
    for (let index = from; index < end; index++) {
      const item = this.entries.get(index);
      if (item) {
        this.entries.delete(index);
        this.entries.set(index, item);
      }
    }
  }

  missing(from: number, end: number, limit: number) {
    while (from < end && this.entries.has(from)) from++;
    let next = from;
    while (next < end && next - from < limit && !this.entries.has(next)) next++;
    return { from, next };
  }

  /** Fill only the holes in a window that fits in the cache. */
  async fill(from: number, end: number, pageSize: number, read: (from: number, limit: number) => Promise<readonly T[]>) {
    if (end - from > this.capacity) throw Error('History window exceeds the cache capacity');
    this.retain(from, end);
    let missing = this.missing(from, end, pageSize);
    while (missing.from < end) {
      const limit = missing.next - missing.from;
      const items = await read(missing.from, limit);
      if (!items.length || items.length > limit || items.some((item, offset) => item.index !== missing.from + offset))
        throw Error('Incomplete public history');
      this.retain(from, end);
      this.accept(items);
      missing = this.missing(from, end, pageSize);
    }
    return this.suffix(end, end - from);
  }

  /** Returns the contiguous suffix ending at end, without skipping a hole. */
  suffix(end: number, limit: number): T[] {
    const result: T[] = [];
    for (let index = end - 1; index >= 0 && result.length < limit; index--) {
      const item = this.entries.get(index);
      if (!item) break;
      result.push(item);
    }
    return result.reverse();
  }
}
