import type { ChatMessage, ChatPage } from './chat-protocol.ts';
import { HistoryCache } from './history-cache.ts';

export const chatPageSize = 32;

export class ChatHistory {
  private cache = new HistoryCache<ChatMessage>(4 * chatPageSize);
  total: number | null = null;

  accept(page: ChatPage) {
    this.cache.accept(page.messages);
    this.total = Math.max(this.total ?? 0, page.total);
  }

  async window(from: number, end: number, read: (from: number, limit: number) => Promise<ChatPage>) {
    this.cache.retain(from, end);
    for (let cursor = from; cursor < end;) {
      const missing = this.cache.missing(cursor, end, chatPageSize);
      if (missing.from === end) break;
      const page = await read(missing.from, missing.next - missing.from);
      if (page.next <= missing.from) throw Error('Incomplete chat history');
      this.accept(page);
      cursor = page.next;
    }
    return this.cache.suffix(end, end - from);
  }

  /** Chat indices are ordered by committed revision. Find a replay cursor without scanning chat. */
  async endAt(revision: number, read: (from: number, limit: number) => Promise<ChatPage>) {
    if (this.total === null) this.accept(await read(0, 1));
    let low = 0, high = this.total!;
    const tail = this.cache.get(high - 1);
    if (tail && tail.revision <= revision) return high;
    while (low < high) {
      const index = Math.floor((low + high) / 2);
      let item = this.cache.get(index);
      if (!item) {
        const page = await read(index, 1);
        item = page.messages[0];
        if (!item) throw Error('Incomplete chat history');
        this.accept(page);
      }
      if (item.revision <= revision) low = index + 1;
      else high = index;
    }
    return low;
  }
}
