package com.fumbbl.ffb.server.local;

import com.fumbbl.ffb.server.match.ApplicationScope;
import com.fumbbl.ffb.server.match.AuthenticatedPrincipal;
import com.fumbbl.ffb.server.match.MatchMembershipRepository;
import com.fumbbl.ffb.server.match.SetupApplication;
import com.fumbbl.ffb.server.match.V2MatchAccess;
import com.fumbbl.ffb.server.match.V2PrincipalDirectory;
import com.fumbbl.ffb.server.match.V2PublicationAuthorization;

import java.time.Clock;
import java.util.Base64;
import java.util.EnumSet;
import java.util.Map;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Synthetic sign-in and reads around the real publisher and expiry gate. Only mounted by the loopback test. */
final class ViewerExpiryFixture {
	private static final String ACCOUNT = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
	private static final String MATCH = "12345678-1234-1234-1234-123456789abc";
	private final ActiveMatchPublisher publisher;
	private BrowserConnection viewer;
	private AuthenticatedPrincipal principal;
	private String role;
	private int revision;

	ViewerExpiryFixture() throws Exception {
		var memberships = mock(MatchMembershipRepository.class);
		when(memberships.isActive(MATCH)).thenReturn(true);
		var directory = mock(V2PrincipalDirectory.class);
		when(directory.reauthorize(any())).thenAnswer(call -> call.getArgument(0));
		when(directory.authorizePublication(any(), any(), any())).thenAnswer(call ->
			new V2PublicationAuthorization.Snapshot(Map.of(0, role)));
		var setup = mock(SetupApplication.class);
		when(setup.spectatorView(MATCH)).thenAnswer(call -> state("spectator"));
		publisher = new ActiveMatchPublisher(new V2MatchAccess(memberships, directory, Clock.systemUTC()), setup);
	}

	synchronized void receive(BrowserConnection connection, String text) throws Exception {
		var request = JsonObject.readFrom(text);
		var reply = new JsonObject().add("version", 2).add("code", "ACCEPTED").add("requestId", request.getString("requestId", ""));
		switch (request.getString("type", "")) {
			case "authenticate" -> {
				if (viewer != null) publisher.disconnect(viewer);
				viewer = connection;
				var payload = request.getString("bearer", "").split("[.]")[1];
				var claims = JsonObject.readFrom(new String(Base64.getUrlDecoder().decode(payload),
					java.nio.charset.StandardCharsets.UTF_8));
				long expiry = claims.getLong("exp", claims.getLong("opaqueExpiry", 0)) * 1000;
				if (claims.getBoolean("initial", false)) revision = 1;
				principal = new AuthenticatedPrincipal(ACCOUNT, EnumSet.allOf(ApplicationScope.class), expiry);
				reply.add("type", "authentication").add("accountId", ACCOUNT).add("liveTranscript", true);
				if (request.getBoolean("coachChanges", false)) reply.add("coachChanges", true);
			}
			case "browse" -> reply.add("type", "browse").add("matches", new JsonArray());
			case "watch", "setup" -> {
				if ("action".equals(request.getString("operation", ""))) return; // Lost acknowledgement.
				boolean watch = "watch".equals(request.getString("type", ""));
				role = watch ? "spectator" : "home";
				if (watch) publisher.watch(connection, principal, MATCH, "watch");
				else publisher.enrollPlayer(connection, principal, MATCH);
				int base = request.getInt("repairBase", -1);
				if (base < 0) reply.add("type", "setupState").add("state", state(role));
				else reply.add("type", "matchRepair").add("page", repair(base));
				reply.add("duplicate", false)
					.add(watch ? "spectatorChanges" : "coachChanges", true).add("chatTotal", 0);
			}
			case "matchTranscript" -> {
				var record = new JsonObject().add("revision", revision).add("index", revision).add("actor", "home")
					.add("at", 1).add("decision", new JsonObject().add("operation", "action")).add("kind", "ACTION")
					.add("native", new JsonArray()).add("state", state("home"));
				reply.add("type", "matchTranscript").add("matchId", MATCH).add("page", new JsonObject()
					.add("formatVersion", 2).add("from", revision).add("next", revision + 1).add("total", revision + 1)
					.add("records", new JsonArray().add(record)));
			}
			case "advance" -> {
				revision = request.getInt("revision", 0);
				publisher.publish(MATCH, null, state("home"));
				return;
			}
			default -> throw new IllegalArgumentException("Unexpected request");
		}
		connection.send(reply.toString());
	}

	private JsonObject repair(int base) {
		var records = new JsonArray();
		for (int index = base + 1; index <= revision; index++) {
			records.add(new JsonObject().add("revision", index).add("index", index).add("actor", "home")
				.add("at", index).add("decision", new JsonObject().add("operation", "action")).add("kind", "ACTION")
				.add("native", new JsonArray()).add("patch", patch(index - 1, new JsonObject())));
		}
		return new JsonObject().add("matchId", MATCH).add("base", base).add("revision", revision).add("records", records)
			.add("offer", patch(revision, new JsonObject().add("callerRole", role)));
	}

	private JsonObject patch(int base, JsonObject sections) {
		return new JsonObject().add("baseRevision", base).add("sections", sections).add("players", new JsonArray())
			.add("removeSections", new JsonArray()).add("removePlayers", new JsonArray());
	}

	private JsonObject state(String recipient) {
		return JsonObject.readFrom("""
			{"phase":"SETUP","actor":"home","prompt":null,"players":[],"weather":"Nice","homeRerolls":2,
			"awayRerolls":1,"actions":[],"turn":0,"turnMode":"setup","ball":null,"activePlayerId":null,
			"half":1,"homeTurn":0,"awayTurn":0,"homeScore":0,"awayScore":0,"drive":1}
			""").add("callerRole", recipient).add("revision", revision).add("matchId", MATCH);
	}
}
