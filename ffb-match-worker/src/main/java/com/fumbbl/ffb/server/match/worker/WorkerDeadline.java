package com.fumbbl.ffb.server.match.worker;

import java.util.function.LongSupplier;

/** The monotonic execution limit of one admitted task, including its cleanup. */
public final class WorkerDeadline {
	public static final long REQUEST_BUDGET_NANOS = 2_000_000_000L;
	private final LongSupplier nanos;
	private final long expires;

	WorkerDeadline(LongSupplier nanos, long started) {
		this.nanos = nanos;
		expires = started + REQUEST_BUDGET_NANOS;
	}

	public long remainingNanos() {
		return Math.max(0, expires - nanos.getAsLong());
	}

	public boolean overrun() {
		return nanos.getAsLong() - expires > 0;
	}

	/** Floors to milliseconds. Zero means refuse the call, never an unlimited driver timeout. */
	public int allowanceMillis(int capMillis, int reserveMillis) {
		if (capMillis <= 0 || reserveMillis < 0) throw new IllegalArgumentException("Invalid budget cap/reserve");
		return (int) Math.max(0, Math.min(capMillis, remainingNanos() / 1_000_000 - reserveMillis));
	}
}
