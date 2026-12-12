package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonObject;

import java.time.Clock;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SetupBrowseSummaryTest {
	private static final String MATCH = "12345678-1234-1234-1234-123456789abc";

	@Test void productionSetupKeepsRetentionTimeWhenTheWallClockMovesBack() {
		var setup = SetupApplication.compactForTests(null, mock(MatchService.class), Clock.systemUTC(), mock(CompactMatchStore.class));
		assertEquals(2000, setup.retentionTime(2000));
		assertEquals(2000, setup.retentionTime(1000));
	}

	@Test void suspendedRowCannotCertifyAWaitEvenWithAnActiveHumanClock() {
		long now = 1000;
		var retention = new SetupSession.SaveResumeState(now);
		retention.humanDecisionSince = now;
		var row = new MatchRowSummary(MATCH, 2, new JsonObject().add("phase", "PLAY"), "away", "home",
			null, false, false, retention, -1);
		assertTrue(row.waitingForHuman("away", now));
		retention.suspendedAt = now;
		assertFalse(row.waitingForHuman("away", now));
	}


	@Test void readsOnlyPublicScalarsFromTheSummaryWithoutRestoringTheSnapshot() throws Exception {
		CompactMatchStore store = mock(CompactMatchStore.class);
		SetupApplication setup = SetupApplication.compactForTests(null, mock(MatchService.class), Clock.systemUTC(), store);
		var board = new JsonObject().add("phase", "PLAY").add("half", 2).add("turn", 7)
			.add("homeScore", 3).add("awayScore", 1).add("actions", "private-actions");
		var row = new MatchRowSummary(MATCH, 3, board, null, "home", null, false, false, null, -1);
		var budget = new LobbyReadBudget();
		when(store.summaries(List.of(MATCH), budget)).thenReturn(Map.of(MATCH, new MatchRowSummary.Stored(4, row)));

		JsonObject summary = setup.browseStates(List.of(MATCH), budget).get(MATCH);
		assertEquals(5, summary.size());
		assertEquals("PLAY", summary.getString("phase", null));
		assertEquals(7, summary.getInt("turn", -1));
		assertEquals(3, summary.getInt("homeScore", -1));
		org.mockito.Mockito.verify(store).summaries(List.of(MATCH), budget);
		org.mockito.Mockito.verifyNoMoreInteractions(store);
	}
}
