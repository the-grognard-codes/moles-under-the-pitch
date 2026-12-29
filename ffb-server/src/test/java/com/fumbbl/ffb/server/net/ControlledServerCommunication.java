package com.fumbbl.ffb.server.net;

import com.fumbbl.ffb.server.FantasyFootballServer;

import java.util.function.LongSupplier;

/** Give the outer worker deadline the same clock as the loopback transport. */
public final class ControlledServerCommunication extends ServerCommunication {
	public ControlledServerCommunication(FantasyFootballServer server, LongSupplier nanos) {
		super(server, nanos, status -> { throw new AssertionError("Worker halted with status " + status); });
	}
}
