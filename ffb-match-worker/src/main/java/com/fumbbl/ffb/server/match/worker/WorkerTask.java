package com.fumbbl.ffb.server.match.worker;

import java.util.function.LongSupplier;

/**
 * Synchronous worker scope. Nested adapters may attach diagnostics but cannot replace the deadline.
 * Access is static because the executing thread owns the scope and all callers share it.
 */
public final class WorkerTask {
	private static final ThreadLocal<WorkerTask> CURRENT = new ThreadLocal<>();
	private final WorkerDeadline deadline;
	private final WorkerTiming timing;

	private WorkerTask(WorkerDeadline deadline, WorkerTiming timing) {
		this.deadline = deadline;
		this.timing = timing;
	}

	public static WorkerTiming.Scope enter(LongSupplier nanos, long started, WorkerTiming timing) {
		WorkerTask previous = CURRENT.get();
		WorkerDeadline deadline = previous == null ? new WorkerDeadline(nanos, started) : previous.deadline;
		CURRENT.set(new WorkerTask(deadline, timing));
		return () -> {
			if (previous == null) CURRENT.remove();
			else CURRENT.set(previous);
		};
	}

	/** Null for startup and offline tools that run outside the worker. */
	public static WorkerDeadline deadline() {
		WorkerTask current = CURRENT.get();
		return current == null ? null : current.deadline;
	}

	public static boolean expired() {
		WorkerDeadline deadline = deadline();
		return deadline != null && deadline.remainingNanos() == 0;
	}

	public static WorkerTiming timing() {
		WorkerTask current = CURRENT.get();
		return current == null ? WorkerTiming.NONE : current.timing;
	}
}
