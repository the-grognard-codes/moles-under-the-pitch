package com.fumbbl.ffb.server.local;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Bounded, ordered asynchronous delivery for one browser connection. */
public class BrowserMatchDelivery {
	// One explicit read can contain both an 8 MiB record and an 8 MiB keyframe.
	static final int MAX_RECORD_PAGE_BYTES = 16 * 1024 * 1024 + 1024;
	static final int TRACE_BYTES = 8192;
	public interface WriteObserver {
		void completed(String status, long queueMillis, long writeMillis, int bytes);
		default void admitted(int optionalBytes, boolean optionalDropped) { }
	}
	private static void observe(QueuedMessage message, String status, long queueMillis, long writeMillis) {
		if (message != null && message.observer != null) try { message.observer.completed(status, queueMillis, writeMillis, message.bytes); }
		catch (RuntimeException ignored) { /* Instrumentation cannot interfere with transport. */ }
	}
	public interface Completion {
		void failed(Throwable failure);
		void succeeded();
	}

	public interface Sink {
		boolean isOpen();
		void close(int statusCode, String reason);
		void send(String message, Completion completion);
	}

	private static final int CLOSE_SLOW_CONSUMER = 1013;
	private final int maximumBytes;
	private final int maximumMessages;
	private final BrowserMatchTransportMetrics metrics;
	private final Sink sink;
	private final LongSupplier clock;
	private final Deque<QueuedMessage> messages = new ArrayDeque<>();
	private int bytes;
	private int largePageBytes;
	private boolean writing;
	private boolean closed;
	private long writeStartedAt;
	private QueuedMessage queuedTiming;

	public BrowserMatchDelivery(Sink sink, BrowserMatchTransportMetrics metrics, int maximumMessages, int maximumBytes) {
		this(sink, metrics, maximumMessages, maximumBytes, () -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
	}

	BrowserMatchDelivery(Sink sink, BrowserMatchTransportMetrics metrics, int maximumMessages, int maximumBytes, LongSupplier clock) {
		this.sink = sink;
		this.metrics = metrics;
		this.maximumMessages = maximumMessages;
		this.maximumBytes = maximumBytes;
		this.clock = clock;
	}

	public boolean send(String message) {
		return sendWithOptionalPredecessor(null, message);
	}

	/** Best effort telemetry: admit only behind the current write, leaving the rest of the queue for gameplay. */
	boolean sendOptional(String message) {
		return sendOptional(message, 2048, false);
	}
	boolean sendTrace(String message) { return sendOptional(message, TRACE_BYTES, true); }
	private boolean sendOptional(String message, int budget, boolean trace) {
		String next = null;
		synchronized (this) {
			if (closed || !sink.isOpen()) return false;
			if (!trace && queuedTiming != null && queuedTiming.trace && messages.peekFirst() != queuedTiming) {
				messages.remove(queuedTiming); bytes -= queuedTiming.bytes;
				metrics.deliveryCleared(1, queuedTiming.bytes); queuedTiming = null;
			}
			QueuedMessage head = messages.peekFirst();
			// Basic timing has priority over detail, including [old trace, next reply].
			// Discount the in-flight trace only for admission policy, never actual capacity.
			int inFlightTrace = !trace && writing && head != null && head.trace ? 1 : 0;
			boolean followingOtherKind = writing && queuedTiming == head && head != null && trace != head.trace;
			if (queuedTiming != null && !followingOtherKind || messages.size() - inFlightTrace > 1) return false;
			int messageBytes = message.getBytes(StandardCharsets.UTF_8).length;
			if (messageBytes > Math.min(budget, maximumBytes - bytes) || messages.size() + 2 - inFlightTrace > maximumMessages) return false;
			queuedTiming = new QueuedMessage(message, messageBytes, clock.getAsLong(), null, trace);
			messages.addLast(queuedTiming);
			bytes += messageBytes;
			metrics.deliveryQueued(messageBytes);
			if (!writing) {
				writing = true;
				writeStartedAt = clock.getAsLong();
				metrics.deliveryQueueDelay(0);
				next = message;
			}
		}
		if (next != null) write(next);
		return true;
	}

	/** Optional history is admitted only when the following mandatory state also fits the bounded queue. */
	public boolean sendWithOptionalPredecessor(String optional, String mandatory) {
		return sendWithOptionalPredecessor(optional, mandatory, null);
	}
	boolean sendWithOptionalPredecessor(String optional, String mandatory, WriteObserver observer) {
		return sendWithOptionalPredecessor(optional, mandatory, observer, false);
	}

	boolean sendWithOptionalPredecessor(String optional, String mandatory, WriteObserver observer, boolean recordPage) {
		String next = null;
		boolean close = false;
		boolean accepted = false;
		int admittedOptionalBytes = 0;
		List<QueuedMessage> discarded = List.of();
		synchronized (this) {
			// Queued optional timing yields immediately to the next mandatory response.
			if (queuedTiming != null && !(writing && messages.peekFirst() == queuedTiming)) {
				messages.remove(queuedTiming);
				bytes -= queuedTiming.bytes;
				metrics.deliveryCleared(1, queuedTiming.bytes);
				queuedTiming = null;
			}
			int messageBytes = mandatory.getBytes(StandardCharsets.UTF_8).length;
			// Allow one oversized range response alongside the normal queue. A live state
			// arriving while that response is in flight must still fit the ordinary budget.
			boolean largePage = recordPage && messageBytes > maximumBytes;
			int available = largePage ? (largePageBytes == 0 ? MAX_RECORD_PAGE_BYTES : 0)
				: maximumBytes - (bytes - largePageBytes);
			if (closed || !sink.isOpen()) { /* Reject outside the lock below. */ }
			else if (messages.size() >= maximumMessages || messageBytes > available) {
				closed = true;
				writing = false;
				metrics.outboundOverload();
				metrics.slowDisconnect();
				metrics.deliveryCleared(messages.size(), bytes);
				discarded = new ArrayList<>(messages); messages.clear();
				queuedTiming = null;
				bytes = 0;
				close = true;
			} else {
				if (optional != null && messages.size() + 2 <= maximumMessages) {
					int optionalBytes = optional.getBytes(StandardCharsets.UTF_8).length;
					if (optionalBytes <= maximumBytes - bytes - messageBytes) {
						admittedOptionalBytes = optionalBytes;
						messages.addLast(new QueuedMessage(optional, optionalBytes, clock.getAsLong()));
						bytes += optionalBytes;
						metrics.deliveryQueued(optionalBytes);
					}
				}
				messages.addLast(new QueuedMessage(mandatory, messageBytes, clock.getAsLong(), observer));
				accepted = true;
				if (largePage) largePageBytes = messageBytes;
				bytes += messageBytes;
				metrics.deliveryQueued(messageBytes);
				if (!writing) {
					writing = true;
					next = messages.peekFirst().text;
					writeStartedAt = clock.getAsLong();
					metrics.deliveryQueueDelay(0);
				}
			}
		}
		for (QueuedMessage message : discarded) observe(message, "closed", -1, -1);
		if (accepted && observer != null) try { observer.admitted(admittedOptionalBytes, optional != null && admittedOptionalBytes == 0); } catch (RuntimeException ignored) { }
		if (!accepted && observer != null) try { observer.completed("rejected", -1, -1, -1); } catch (RuntimeException ignored) { }
		if (close) {
			closeSlowConsumer();
			return false;
		}
		if (!accepted) return false;
		if (next != null) write(next);
		return true;
	}

	public void close() {
		List<QueuedMessage> discarded;
		synchronized (this) {
			discarded = new ArrayList<>(messages);
			closed = true;
			metrics.deliveryCleared(messages.size(), bytes);
			messages.clear();
			queuedTiming = null;
			bytes = 0;
			writing = false;
		}
		for (QueuedMessage message : discarded) observe(message, "closed", -1, -1);
	}

	boolean expireIfStalled(long now, long timeoutMillis) {
		boolean close = false;
		List<QueuedMessage> discarded = List.of();
		synchronized (this) {
			if (!closed && writing && now - writeStartedAt >= timeoutMillis) {
				discarded = new ArrayList<>(messages);
				closed = true;
				writing = false;
				metrics.deliveryCleared(messages.size(), bytes);
				messages.clear();
				queuedTiming = null;
				bytes = 0;
				metrics.slowDisconnect();
				close = true;
			}
		}
		for (int index = 0; index < discarded.size(); index++) observe(discarded.get(index), index == 0 ? "timeout" : "closed", -1, -1);
		if (close) closeSlowConsumer();
		return close;
	}

	private void write(String message) {
		Completion completion = new Completion() {
				private final AtomicBoolean completed = new AtomicBoolean();
				@Override
				public void failed(Throwable failure) { if (completed.compareAndSet(false, true)) complete(false); }
				@Override
				public void succeeded() { if (completed.compareAndSet(false, true)) complete(true); }
			};
		try {
			sink.send(message, completion);
		} catch (RuntimeException exception) {
			completion.failed(exception);
		}
	}

	private void complete(boolean succeeded) {
		String next = null;
		boolean close = false;
		QueuedMessage observed = null;
		long queueMillis = -1, writeMillis = -1;
		List<QueuedMessage> discarded = List.of();
		synchronized (this) {
			if (!writing) return;
			QueuedMessage completed = messages.pollFirst();
			observed = completed;
			if (completed != null && completed.observer != null) {
				queueMillis = Math.max(0, writeStartedAt - completed.queuedAt);
				writeMillis = Math.max(0, clock.getAsLong() - writeStartedAt);
			}
			if (completed == queuedTiming) queuedTiming = null;
			if (completed != null) {
				if (completed.bytes > maximumBytes) largePageBytes = 0;
				bytes -= completed.bytes;
				metrics.deliveryCompleted(completed.bytes);
			}
			writing = false;
			if (!succeeded || closed || !sink.isOpen()) {
				discarded = new ArrayList<>(messages);
				closed = true;
				metrics.deliveryCleared(messages.size(), bytes);
				messages.clear();
				queuedTiming = null;
				bytes = 0;
				metrics.slowDisconnect();
				close = true;
			} else if (!messages.isEmpty()) {
				writing = true;
				QueuedMessage queued = messages.peekFirst();
				next = queued.text;
				writeStartedAt = clock.getAsLong();
				metrics.deliveryQueueDelay(writeStartedAt - queued.queuedAt);
			}
		}
		observe(observed, succeeded ? "completed" : "failed", queueMillis, writeMillis);
		for (QueuedMessage message : discarded) observe(message, "closed", -1, -1);
		if (close) {
			closeSlowConsumer();
			return;
		}
		if (next != null) write(next);
	}

	private static class QueuedMessage {
		private final int bytes;
		private final long queuedAt;
		private final String text;
		private final WriteObserver observer;
		private final boolean trace;
		private QueuedMessage(String text, int bytes, long queuedAt) {
			this(text, bytes, queuedAt, null);
		}
		private QueuedMessage(String text, int bytes, long queuedAt, WriteObserver observer) {
			this(text, bytes, queuedAt, observer, false);
		}
		private QueuedMessage(String text, int bytes, long queuedAt, WriteObserver observer, boolean trace) {
			this.text = text;
			this.bytes = bytes;
			this.queuedAt = queuedAt;
			this.observer = observer;
			this.trace = trace;
		}
	}

	private void closeSlowConsumer() {
		try {
			sink.close(CLOSE_SLOW_CONSUMER, "Browser client cannot keep up; reconnect for a full snapshot");
		} catch (RuntimeException ignored) {
			// The session is already gone.
		}
	}
}
