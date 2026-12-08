import assert from 'node:assert/strict';
import test from 'node:test';
import { HistoryCache } from '../src/history-cache.ts';
import { ChatHistory } from '../src/chat-history.ts';
import type { ChatMessage } from '../src/chat-protocol.ts';
import { validateTranscriptOrder } from '../src/transcript-history.ts';
import type { TranscriptRecord } from '../src/transcript-protocol.ts';

test('a sparse history keeps original entries across overlap and evicts old entries', () => {
  const cache = new HistoryCache<{ index: number; value: number }>(4);
  const latest = { index: 80, value: 7 };
  cache.accept([latest, { index: 81, value: 8 }]);
  cache.accept([{ index: 0, value: 1 }, { index: 1, value: 2 }]);
  cache.accept([{ ...latest }]);
  assert.equal(cache.get(80), latest);
  assert.deepEqual(cache.suffix(82, 8).map(item => item.index), [80, 81]);
  assert.deepEqual(cache.missing(1, 82, 8), { from: 2, next: 10 });
  assert.throws(() => cache.accept([{ index: 79, value: 1 }, { index: 80, value: 0 }]), /Conflicting public history/);
  assert.equal(cache.get(79), undefined);
  cache.accept([{ index: 82, value: 9 }]);
  assert.equal(cache.get(81), undefined);
  assert.deepEqual(cache.suffix(83, 8).map(item => item.index), [82]);
});

test('replay finds the last chat at the chosen revision and loads only that window', async () => {
  const messages: ChatMessage[] = Array.from({ length: 512 }, (_, index) => ({
    index, at: 1000 + index, revision: Math.floor(index / 3), authorId: 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
    role: 'home', text: `Message ${index}`,
  }));
  const requests: [number, number][] = [];
  const read = async (from: number, limit: number) => {
    requests.push([from, limit]);
    const next = Math.min(messages.length, from + limit);
    return { formatVersion: 1 as const, from, next, total: messages.length, messages: messages.slice(from, next) };
  };
  const chat = new ChatHistory();
  const end = await chat.endAt(130, read);
  assert.equal(end, 393);
  assert.deepEqual(await chat.window(end - 32, end, read), messages.slice(361, 393));
  assert.ok(requests.reduce((count, [, limit]) => count + limit, 0) <= 44);
  const initialReads = requests.length;
  await chat.window(end - 32, end, read);
  assert.equal(requests.length, initialReads);
  chat.accept(await read(400, 1));
  assert.equal(await chat.endAt(0, read), 3);
});

test('filling a sparse range reads only its holes and continues after a short page', async () => {
  const cache = new HistoryCache<{ index: number }>(4);
  const retained = { index: 4 };
  cache.accept([retained]);
  const reads: number[][] = [];
  const window = await cache.fill(2, 6, 3, async (from, limit) => {
    reads.push([from, limit]);
    return [{ index: from }];
  });
  assert.deepEqual(reads, [[2, 2], [3, 1], [5, 1]]);
  assert.deepEqual(window.map(item => item.index), [2, 3, 4, 5]);
  assert.equal(window[2], retained);
  await assert.rejects(cache.fill(4, 7, 3, async () => []), /Incomplete public history/);
});

test('live transcript cache rejects backward time and commands across sparse out-of-order reads', () => {
  type RecordOrder = Pick<TranscriptRecord, 'index' | 'at' | 'native'>;
  const record = (index: number, at: number, commandNr?: number): RecordOrder =>
    ({ index, at, native: commandNr === undefined ? [] : [{ commandNr }] });
  const cache = new HistoryCache<RecordOrder>(8, validateTranscriptOrder);
  cache.accept([record(8, 14, 6)]);
  cache.accept([record(5, 10, 3), record(6, 11)]);
  assert.throws(() => cache.accept([record(7, 15, 4)]), /time moved backward/);
  assert.throws(() => cache.accept([record(7, 12, 2)]), /commands moved backward/);
  assert.throws(() => cache.accept([record(7, 12, 6)]), /commands moved backward/);
  assert.equal(cache.get(7), undefined);
  cache.accept([record(7, 12, 4)]);
  assert.deepEqual(cache.suffix(9, 4).map(item => item.index), [5, 6, 7, 8]);
});
