package com.fumbbl.ffb.server.match.command;

public record HistoryQuery(String requestId, String matchId, Kind kind, int revision, int limit) {
	public enum Kind { SEEK, RECORDS, LIVE_TRANSCRIPT, TRANSCRIPT }

	public HistoryQuery {
		if (revision < 0 || limit < 1 || limit > 8) throw new IllegalArgumentException();
	}
}
