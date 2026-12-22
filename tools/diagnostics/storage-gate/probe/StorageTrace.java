package com.fumbbl.ffb.server;

import com.fumbbl.ffb.server.local.BrowserRequestTiming;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** Compiled only into the disposable storageAcceptance copy. Never print frames, SQL or arbitrary messages. */
public final class StorageTrace {
	private static final ThreadLocal<Point> CURRENT = new ThreadLocal<>();
	private static final Map<Object, String> SLOTS = Collections.synchronizedMap(new IdentityHashMap<>());
	private static final Map<String, String> AUTH = new java.util.concurrent.ConcurrentHashMap<>();
	private static final ThreadMXBean CPU = ManagementFactory.getThreadMXBean();
	private static final AtomicLong TIMERS = new AtomicLong();
	private static final AtomicBoolean FIRED = new AtomicBoolean();
	private static final String MODE = System.getProperty("storage.trace", "off");
	private static final ConcurrentLinkedQueue<Event> EVENTS = new ConcurrentLinkedQueue<>();
	private static volatile Thread worker;

	private record Event(long ns, long cpu, long remaining, String thread, Point point, String event) { }
	public record Point(String id, String slot, int revision, String stage) {
		public Point at(String next) { return new Point(id, slot, revision, next); }
		public Point forSlot(String target) { return new Point(id, target, revision, stage); }
		public void mark(String event) {
			long now = System.nanoTime();
			var budget = new BrowserRequestTiming().budget();
			Thread thread = Thread.currentThread();
			EVENTS.add(new Event(now, CPU.isThreadCpuTimeEnabled() ? CPU.getCurrentThreadCpuTime() : -1,
				budget == null ? -1 : budget.remainingNanos(), thread.getName(), this, event));
		}
	}

	// Resolve both ends through the synthetic authentication request number, never the bearer.
	public static void bind(Object client, String authId, String role) {
		String slot = switch (role) {
			case "home" -> "C1";
			case "away" -> "C2";
			case "spectator" -> "S1";
			case "viewer2" -> "S2";
			case "viewer3" -> "S3";
			default -> "other";
		};
		AUTH.put(authId, slot);
		SLOTS.put(client, slot);
	}
	public static String slot(Object endpoint) { return SLOTS.getOrDefault(endpoint, "-"); }
	public static Point current() { return CURRENT.get(); }
	public static void begin(Object connection, String id, boolean watch) {
		if ("off".equals(MODE)) return;
		worker = Thread.currentThread();
		String slot = AUTH.remove(id);
		if (slot != null) SLOTS.put(connection, slot);
		if (watch || id.contains("-delivery-repair-")) {
			CURRENT.set(new Point(id, slot(connection), -1, watch ? "watch" : "reload"));
			mark("begin");
		}
	}
	public static void revision(Object connection, String id, int revision, String stage) {
		if ("off".equals(MODE)) return;
		CURRENT.set(new Point(id, slot(connection), revision, stage));
		mark("begin");
	}
	public static void stage(String stage) {
		if (current() != null) {
			CURRENT.set(current().at(stage));
			mark("begin");
		}
	}
	public static void end() { mark("end"); CURRENT.remove(); }
	public static void mark(String event) { if (current() != null) current().mark(event); }
	public static void observed(Object client, String id, int revision, String event) {
		new Point(id, slot(client), revision, "client").mark(event);
	}
	public static BrowserRequestTiming.Scope enter(Point point) {
		Point previous = current();
		CURRENT.set(point);
		return () -> CURRENT.set(previous);
	}

	private static final Set<String> MESSAGES = Set.of("Local publication authorization is unavailable",
		"JDBC connection cleanup exceeded its deadline", "Database validation failed", "Database temporarily unavailable",
		"JDBC I/O exceeded its allowance", "JDBC acquisition exceeded its deadline", "JDBC allowance exhausted before operation",
		"Request deadline expired during JDBC I/O", "Publication request budget exhausted", "JDBC connection pool exhausted");
	public static String describe(Throwable error) {
		StringBuilder result = new StringBuilder();
		Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
		for (Throwable cause = error; cause != null && seen.add(cause); cause = cause.getCause()) {
			if (!result.isEmpty()) result.append(" <- ");
			String message = cause.getMessage();
			result.append(cause.getClass().getName()).append(' ')
				.append(message != null && MESSAGES.contains(message) ? message : "[redacted]");
			if (cause instanceof SQLException sql) {
				String state = sql.getSQLState();
				result.append(" state=").append(state != null && state.matches("[0-9A-Z]{5}") ? state : "-")
					.append(" vendor=").append(sql.getErrorCode());
			}
			for (var frame : cause.getStackTrace()) {
				if (frame.getClassName().startsWith("com.fumbbl.")) {
					result.append(" at ").append(frame.getClassName()).append('.').append(frame.getMethodName())
						.append(':').append(frame.getLineNumber());
					break;
				}
			}
		}
		return result.toString();
	}
	public static void failure(String site, Throwable error) {
		if (current() != null) mark(site + " " + describe(error));
	}

	public record Arm(Point point, long serial) {
		public void mark(String event) { if (point != null) point.mark(event + " #" + serial); }
	}
	public static Arm arm(int millis) {
		Arm arm = new Arm(current(), TIMERS.incrementAndGet());
		arm.mark("arm " + millis);
		return arm;
	}

	public static void cleanupControl() {
		Point point = current();
		if (point == null || FIRED.get()) return;
		boolean watch = "watch-close".equals(MODE) && "terminal-grant".equals(point.stage) && "S2".equals(point.slot);
		boolean receipt = "receipt-close".equals(MODE) && "commit-grant".equals(point.stage) && "early-move-6".equals(point.id);
		if ((watch || receipt) && FIRED.compareAndSet(false, true)) {
			mark("forced-sleep");
			try { Thread.sleep(105); }
			catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
			mark("awake");
		}
	}
	public static void payloadControl(String slot) throws SQLException {
		if ("notice".equals(MODE) && current() != null && "early-move-6".equals(current().id)
			&& "S3".equals(slot) && "payload".equals(current().stage)) {
			current().forSlot(slot).mark("forced-payload-failure");
			throw new SQLException("Synthetic read failure");
		}
	}

	// Drain outside the worker and deadline timer. Close and drain even on a failed JUnit assertion.
	public static AutoCloseable record(Path output) throws IOException {
		var writer = Files.newBufferedWriter(output.resolveSibling("trace.tsv"));
		var runtime = ManagementFactory.getRuntimeMXBean();
		var running = new AtomicBoolean(true);
		var drain = Thread.ofPlatform().daemon().name("trace-writer").start(() -> {
			try {
				while (running.get() || !EVENTS.isEmpty()) {
					Thread sampled = worker;
					if (sampled != null) {
						writer.write(System.nanoTime() + "\t" + (CPU.isThreadCpuTimeEnabled() ? CPU.getThreadCpuTime(sampled.threadId()) : -1)
							+ "\t-1\tsampler\t-\t-\t-1\tworker\t" + sampled.getState() + " uptimeMs=" + runtime.getUptime() + "\n");
					}
					Event e;
					while ((e = EVENTS.poll()) != null) {
						Point p = e.point;
						writer.write(e.ns + "\t" + e.cpu + "\t" + e.remaining + "\t" + e.thread + "\t" + p.id
							+ "\t" + p.slot + "\t" + p.revision + "\t" + p.stage + "\t" + e.event + "\n");
					}
					writer.flush();
					Thread.sleep(5);
				}
			} catch (IOException | InterruptedException failed) {
				throw new IllegalStateException(failed);
			}
		});
		return () -> { running.set(false); drain.join(); writer.close(); };
	}
}
