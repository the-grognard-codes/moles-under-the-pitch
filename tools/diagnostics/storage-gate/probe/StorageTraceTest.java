package com.fumbbl.ffb.server.local;

import com.fumbbl.ffb.server.StorageTrace;
import com.fumbbl.ffb.server.match.FirebaseProviderProbe;
import com.fumbbl.ffb.server.match.MatchMembershipRepository;
import com.fumbbl.ffb.server.match.SetupApplication;
import com.fumbbl.ffb.server.match.V2MatchAccess;
import com.fumbbl.ffb.server.match.V2PrincipalDirectory;
import com.fumbbl.ffb.server.match.V2PublicationAuthorization.Snapshot;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StorageTraceTest {
	@TempDir Path output;

	@Test void distinguishesTerminalReadsAndMissingGrantsWithoutExposingStateOrCredentials() throws Exception {
		var principal = new FirebaseProviderProbe(null).principal("project", "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
			"private-subject", 100, Long.MAX_VALUE);
		var directory = mock(V2PrincipalDirectory.class);
		var memberships = mock(MatchMembershipRepository.class);
		var setup = mock(SetupApplication.class);
		var access = new V2MatchAccess(memberships, directory, Clock.systemUTC());
		var adapter = new BrowserV2Adapter(token -> principal, access, setup, null, null, null);
		List<JsonObject> replies = new ArrayList<>();
		BrowserConnection socket = text -> replies.add(JsonObject.readFrom(text));
		var terminal = new JsonObject().add("matchId", "private-match").add("phase", "FULL_TIME").add("revision", 2);
		when(memberships.isActive(any())).thenReturn(true);
		when(directory.reauthorize(any())).thenReturn(principal);
		when(setup.spectatorView(any())).thenReturn(new JsonObject().add("revision", 1));
		when(directory.authorizePublication(any(), any(), any())).thenReturn(new Snapshot(Map.of(0, "spectator")));
		when(setup.expireDecisions()).thenReturn(Map.of("private-match",
			new SetupApplication.DeadlinePublication(terminal, false, Optional.empty())));
		var request = new JsonObject().add("version", 2).add("type", "watch").add("matchId", "private-match")
			.add("requestId", "initial").add("spectatorChanges", true);
		try (var ignored = StorageTrace.record(output.resolve("workload.json"))) {
			adapter.receive(socket, new JsonObject().add("version", 2).add("type", "authenticate").add("requestId", "auth")
				.add("bearer", "secret").add("liveTranscript", true).toString());
			adapter.receive(socket, request.toString());
			assertEquals("ACCEPTED", replies.getLast().getString("code", ""));
			adapter.expireDecisions();
			var sql = new SQLException("private query\nsecret", "08000", 123, new IllegalStateException("private cause"));
			when(memberships.hasMatch(any())).thenThrow(sql).thenReturn(true, true).thenThrow(sql).thenReturn(true);
			when(setup.authorizedTranscriptPage(any(), anyInt(), anyInt(), any())).thenThrow(sql).thenAnswer(call -> {
				call.<SetupApplication.HistoryReadAccess>getArgument(3).check();
				return new JsonObject().add("records", new JsonArray().add(new JsonObject().add("state", terminal)));
			});
			when(directory.authorizePublication(any(), any(), any())).thenReturn(null);
			for (String id : List.of("transcript", "page", "reauthorize", "snapshot")) {
				replies.clear();
				adapter.receive(socket, request.set("requestId", id).toString());
				assertEquals(List.of(new JsonObject().add("type", "error").add("requestId", id)
					.add("code", "PERSISTENCE_FAILED").add("version", 2)), replies);
			}
			var publisher = new ActiveMatchPublisher(access, setup);
			publisher.enrollPlayer(socket, principal, "private-match");
			replies.clear();
			try {
				publisher.acknowledgeCommit(socket, new JsonObject().add("requestId", "commit").add("state", terminal),
					publisher.transcript("private-match", terminal));
			} finally { StorageTrace.end(); }
			assertEquals(List.of(new JsonObject().add("type", "coachReceipt").add("requestId", "commit")
				.add("code", "ACCEPTED").add("version", 2)), replies);
		}
		String trace = Files.readString(output.resolve("trace.tsv"));
		for (String stage : List.of("terminal-transcript", "terminal-page", "page-reauthorize", "terminal-grant"))
			assertTrue(trace.contains("\t" + stage + "\tadapter-sql java.sql.SQLException"), stage);
		assertTrue(trace.contains("state=08000 vendor=123"));
		assertTrue(trace.contains(" <- java.lang.IllegalStateException [redacted]"));
		assertTrue(trace.contains("terminal-grant\tmissing-snapshot"));
		assertTrue(trace.contains("commit-grant\tcommit-fallback java.sql.SQLException Local publication authorization is unavailable state=- vendor=0"));
		assertTrue(trace.contains("V2MatchAccess.publication:"));
		assertFalse(trace.contains("secret"));
		assertFalse(trace.contains("private"));
	}
}
