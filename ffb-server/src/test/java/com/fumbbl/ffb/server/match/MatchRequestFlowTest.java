package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.model.stadium.TrapDoor;
import com.fumbbl.ffb.server.local.BrowserConnection;
import com.fumbbl.ffb.server.local.BrowserV2Adapter;
import com.fumbbl.ffb.server.match.command.HistoryQuery;
import com.fumbbl.ffb.server.match.worker.WorkerDeadline;
import com.fumbbl.ffb.server.match.worker.WorkerTask;
import com.fumbbl.ffb.server.match.worker.WorkerTiming;
import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Real protocol, local authorization, native execution and cold restore with in-memory committed rows. */
class MatchRequestFlowTest {
	private final MatchTurnFixture fixture = new MatchTurnFixture();
	private final String id = fixture.document.matchId;
	private final Clock clock = Clock.fixed(Instant.ofEpochMilli(1_000_000), ZoneOffset.UTC);
	private final MatchService matches = mock(MatchService.class);
	private final CompactApplicationFixture storage = new CompactApplicationFixture();
	private final MatchMembershipRepository memberships = mock(MatchMembershipRepository.class);
	private final V2PrincipalDirectory directory = mock(V2PrincipalDirectory.class);
	private final Map<String, AuthenticatedPrincipal> identities = new HashMap<>();
	private BrowserV2Adapter adapter;

	MatchRequestFlowTest() throws Exception {
		var session = new SetupSession(fixture.server, fixture.document, -2, true, true, EngineComparison.seededDice(103, true));
		session.startSaveResumeRetention(clock.millis());
		storage.seed(new CompactSessionFixture(fixture.server, fixture.document, session));
		for (String role : List.of("home", "away", "spectator")) {
			String account = new UUID(0, identities.size() + 1).toString();
			boolean player = !"spectator".equals(role);
			identities.put(role, new AuthenticatedPrincipal(account,
				Set.of(player ? ApplicationScope.PLAYER : ApplicationScope.SPECTATOR), Long.MAX_VALUE));
			if (player) {
				when(memberships.find(id, account)).thenReturn(new MatchMembership(id, account, role));
				when(matches.load(role, id)).thenReturn(new MatchService.Result(fixture.document, false));
			}
		}
		when(memberships.isActive(id)).thenReturn(true);
		when(directory.reauthorize(any())).thenAnswer(call -> call.getArgument(0));
		when(directory.authorizePublication(eq(id), any(), anyList())).thenAnswer(call -> {
			List<V2PublicationAuthorization.Target> targets = call.getArgument(2);
			Map<Integer, String> roles = new HashMap<>();
			for (int index = 0; index < targets.size(); index++) {
				for (var entry : identities.entrySet()) {
					if (entry.getValue() == targets.get(index).principal()) roles.put(index, entry.getKey());
				}
			}
			return new V2PublicationAuthorization.Snapshot(roles);
		});
		restart();
	}

	private void restart() {
		restart(matches);
	}

	private void restart(MatchService service) {
		adapter = new BrowserV2Adapter(identities::get, new V2MatchAccess(memberships, directory, clock),
			storage.application(fixture.server, service, clock), service, mock(V2PreparationService.class), null);
	}

	@Test void damagedPreparedRowKeepsTheLoadAndFinalActivationErrorEnvelopes() throws Exception {
		var waiting = new MatchDocument(id, 1, "away", MatchDocument.Lifecycle.WAITING_FOR_OPPONENT,
			fixture.document.home, null, Map.of("home\ncreate", new MatchDocument.Request(
				"create|" + fixture.document.home.team.sourceTeamId + "|1|away")));
		String valid = new MatchJson().storageText(waiting);
		var codec = new BoundedJsonStorageCodec(BoundedJsonStorageCodec.PREPARED_ENCODED_LIMIT,
			BoundedJsonStorageCodec.PREPARED_DECODED_LIMIT);
		String damaged = JsonObject.readFrom(codec.encode(valid)).set("decodedBytes", 1).toString();
		var db = mock(Connection.class);
		var query = mock(PreparedStatement.class);
		var row = mock(ResultSet.class);
		when(db.prepareStatement(any(String.class))).thenReturn(query);
		when(query.executeQuery()).thenReturn(row);
		when(row.next()).thenReturn(true);
		when(row.getString(1)).thenReturn(id);
		when(row.getInt(2)).thenReturn(1);
		// Only the first activation preflight succeeds. The durable transition reads the row again.
		when(row.getString(3)).thenReturn(damaged, valid, damaged, damaged);
		restart(new MatchService(new JdbcMatchRepository(() -> db), null, new RosterCatalog()));
		var home = new Peer("home");
		var before = storage.row(id);
		var load = request("preparedMatch", "load").add("operation", "load").add("matchId", id);
		var activate = request("preparedMatch", "activate").add("operation", "activate").add("matchId", id)
			.add("expectedRevision", 1);
		for (var request : List.of(load, activate)) {
			home.reject(request, "preparedMatch", "RECOVERY_CORRUPT");
			assertTrue(home.last.get("document").isNull());
			assertTrue(home.last.get("callerRole").isNull());
			assertTrue(home.last.get("recoveryMatchId").isNull());
			assertFalse(home.last.get("duplicate").asBoolean());
		}
		home.reject(activate.set("requestId", "preflight"), "preparedMatch", "RECOVERY_CORRUPT");
		assertEquals(before, storage.row(id));
	}

	@Test void preparationRejectsForgedClaimsDuplicateFieldsBadVersionsAndExcessiveNesting() {
		var home = new Peer("home");
		var create = request("preparedMatch", "create").add("operation", "create")
			.add("teamId", fixture.document.home.team.sourceTeamId).add("expectedDocumentVersion", 1);
		for (String claim : List.of("owner", "role", "statistics", "price", "valid", "catalog", "document")) {
			home.reject(new JsonObject(create).add(claim, "forged"), "preparedMatch", "INVALID_REQUEST");
		}
		home.reject(new JsonObject(create).add("version", 2), "preparedMatch", "INVALID_REQUEST");
		home.reject(new JsonObject(create).set("expectedDocumentVersion", 1.5), "preparedMatch", "INVALID_REQUEST");
		adapter.receive(home, "[[[[[[[[[{}]]]]]]]]]");
		assertEquals("MALFORMED_MESSAGE", home.last.getString("code", null));
	}

	@Test void malformedPreparationAndResultQueriesRespectMembershipBeforeReturningPrivateReplies() throws Exception {
		var home = new Peer("home");
		var before = storage.row(id);
		var replay = request("matchResult", "replay").add("operation", "replay").add("matchId", id).add("index", 0);
		home.reject(replay, "matchResult", "REPLAY_UNSUPPORTED");
		assertTrue(home.last.get("event").isNull());
		assertTrue(home.last.get("result").isNull());
		var result = request("matchResult", "result").add("operation", "load").add("matchId", id).add("includeHistory", false);
		home.reject(result, "matchResult", "INVALID_REQUEST");
		var activate = request("preparedMatch", "activate").add("operation", "activate").add("matchId", id);
		home.reject(activate, "preparedMatch", "INVALID_REQUEST");
		assertTrue(home.last.get("document").isNull());
		when(memberships.find(id, identities.get("home").accountId())).thenReturn(null);
		for (var denied : List.of(replay, result, activate, JsonObject.readFrom(activate.toString()).add("expectedRevision", 2))) {
			home.reject(denied, "error", "NOT_FOUND");
			assertFalse(home.last.toString().contains("callerRole"));
		}
		assertEquals(before, storage.row(id));
	}

	@Test void replayDistinguishesUnsupportedRecordsFromCorruptionAfterAuthorization() throws Exception {
		var setup = mock(SetupApplication.class);
		var requests = new MatchRequests(new V2MatchAccess(memberships, directory, clock), setup, matches, null);
		var query = new HistoryQuery("page", id, HistoryQuery.Kind.RECORDS, 0, 1);
		when(setup.matchRecordPage(id, 0, 1)).thenThrow(new MatchService.Failure("RECOVERY_UNSUPPORTED"),
			new MatchService.Failure("RECOVERY_CORRUPT"));
		for (String expected : List.of("REPLAY_UNSUPPORTED", "RECOVERY_CORRUPT")) {
			var failure = assertThrows(MatchService.Failure.class,
				() -> requests.history(identities.get("home"), query, (match, audience, code) -> {}));
			assertEquals(expected, failure.code);
		}
	}

	@Test void verifiedReceiptSurvivesUnreadablePreparationOnlyForItsCurrentMember() throws Exception {
		var home = new Peer("home");
		var request = setup("concede", "close").add("expectedRevision", 0);
		assertEquals("ACCEPTED", home.ask(request).getString("code", null));
		var committed = storage.row(id);
		when(matches.load("home", id)).thenThrow(new MatchService.Failure("RECOVERY_CORRUPT"));
		restart();
		home = new Peer("home");
		var reply = home.ask(request);
		assertEquals("coachReceipt", reply.getString("type", null));
		assertEquals(Set.of("version", "type", "requestId", "code"), Set.copyOf(reply.names()));
		home.reject(new JsonObject(request).set("expectedRevision", 3), "setupState", "REQUEST_ID_REUSED");
		when(memberships.find(id, identities.get("home").accountId())).thenReturn(null);
		home.reject(request, "error", "NOT_FOUND");
		assertEquals(committed, storage.row(id));
	}

	@Test void quickSnapEntriesHaveSeparatePrivateReceiptsAndPublishOnlyAfterCommit() throws Exception {
		var session = fixture.session;
		session.startSaveResumeRetention(clock.millis());
		for (int index = 0; index < 4; index++) {
			var view = MatchTurnFixture.actingView(session, session.spectatorView());
			session.apply(view.getString("actor", null), BogrukEngineFixture.recordedDecision(id, view, "prepare-" + index, false));
		}
		MatchTurnFixture.forceGeneralRolls(session, 1, 1, 4, 5, 1, 6, 6);
		var kick = MatchTurnFixture.actingView(session, session.spectatorView());
		var target = kick.get("actions").asArray().get(82).asObject();
		session.apply(kick.getString("actor", null), fixture.request("action", "kick", kick).add("actionId", target.get("id")));
		var game = MatchTurnFixture.nativeState(session).getGame();
		String role = game.isHomePlaying() ? "home" : "away";
		int x = game.isHomePlaying() ? 11 : 14;
		var field = game.getFieldModel();
		String first = field.getPlayer(new FieldCoordinate(x, 2)).getId();
		String second = field.getPlayer(new FieldCoordinate(x, 3)).getId();
		var door = new FieldCoordinate(game.isHomePlaying() ? 10 : 15, 2);
		field.add(new TrapDoor(door));
		session.apply(role, fixture.request("action", "group", session.spectatorView())
			.add("actionId", session.revision() + ":event-confirm").add("playerIds", new JsonArray().add(first).add(second)));
		MatchTurnFixture.forceGeneralRolls(session, 1, 2, 2, 5, 6);
		storage.seed(session);
		int revision = session.revision();
		String suffix = "-" + door.getX() + "-" + door.getY();
		var enter = setup("action", "fall").add("expectedRevision", revision).add("actionId", revision + ":event-" + first + suffix);
		var follow = setup("action", "escape").add("expectedRevision", revision + 1)
			.add("actionId", (revision + 1) + ":event-" + second + suffix);
		var original = storage.row(id);
		var coach = new Peer(role);
		coach.load();
		var spectator = new Peer("spectator");
		spectator.ask(request("watch", "watch").add("matchId", id).add("spectatorChanges", true));
		var last = spectator.last;
		storage.unknownNextWrite(id);
		coach.reject(enter, "setupState", "MATCH_OUTCOME_UNKNOWN");
		assertEquals(original, storage.row(id));
		assertEquals(last, spectator.last);

		restart();
		coach = new Peer(role);
		coach.load();
		spectator = new Peer("spectator");
		spectator.ask(request("watch", "rejoin").add("matchId", id).add("spectatorChanges", true));
		assertEquals("ACCEPTED", coach.ask(enter).getString("code", ""));
		assertEquals("spectatorChange", spectator.last.getString("type", ""));
		var fall = storage.row(id);
		assertEquals(revision + 1, fall.revision());
		assertEquals("fall", fall.receipt().requestId());
		assertEquals(identities.get(role).accountId(), fall.receipt().actor());

		restart();
		coach = new Peer(role);
		assertEquals(revision + 1, coach.ask(enter).getInt("acceptedRevision", -1));
		assertEquals(fall, storage.row(id));
		assertEquals("ACCEPTED", coach.ask(follow).getString("code", ""));
		var escape = storage.row(id);
		assertEquals(revision + 2, escape.revision());
		assertEquals("escape", escape.receipt().requestId());
		assertEquals(fall.receipt().actor(), escape.receipt().actor());
		restart();
		coach = new Peer(role);
		for (var command : List.of(enter, follow)) {
			var retry = coach.ask(command);
			assertTrue(retry.getBoolean("duplicate", false));
			assertEquals(command.getInt("expectedRevision", -1) + 1, retry.getInt("acceptedRevision", -1));
			assertEquals(escape, storage.row(id));
		}
	}

	@Test void pausedChoiceHasOneReceiptAndOnlyTheActorCanSeeTheNextOfferAfterRestart() throws Exception {
		var home = new Peer("home");
		var away = new Peer("away");
		var spectator = new Peer("spectator");
		for (var coach : List.of(home, away)) {
			var prepared = coach.ask(request("preparedMatch", "prepare").add("operation", "load").add("matchId", id));
			assertEquals(coach.role, prepared.getString("callerRole", null));
		}
		var initial = home.load();
		var actor = "home".equals(initial.getString("actor", null)) ? home : away;
		var other = actor == home ? away : home;
		assertEquals("coin", actor.load().get("prompt").asObject().getString("kind", ""));
		assertTrue(other.load().get("prompt").isNull());
		var watch = request("watch", "watch").add("matchId", id).add("spectatorChanges", true);
		assertFalse(spectator.ask(watch).toString().contains("heads"));
		var choice = setup("choice", "toss").add("expectedRevision", 0).add("promptId", id + "-0").add("optionId", "heads");
		var before = storage.row(id);
		other.reject(choice, "setupState", "WRONG_ACTOR");
		spectator.reject(choice, "error", "AUTHORIZATION");
		actor.reject(setup("choice", "stale").add("expectedRevision", 1).add("promptId", id + "-0")
			.add("optionId", "heads"), "setupState", "STALE_REVISION");
		actor.reject(setup("load", "version").set("version", 3), "error", "UNSUPPORTED_VERSION");
		actor.reject(setup("load", "forged").add("role", "home"), "setupState", "INVALID_REQUEST");
		var nanos = new AtomicLong();
		try (var outer = WorkerTask.enter(nanos::get, 0, WorkerTiming.NONE);
			 var nested = WorkerTask.enter(() -> 0, 0, WorkerTiming.NONE)) {
			nanos.set(WorkerDeadline.REQUEST_BUDGET_NANOS);
			actor.reject(choice, "setupState", "PERSISTENCE_FAILED");
		}
		assertEquals(before, storage.row(id));
		assertEquals("coachOffer", actor.ask(choice).getString("type", ""));
		assertEquals("spectatorChange", spectator.last.getString("type", ""));
		var committed = storage.row(id);
		assertEquals(1, committed.revision());
		assertEquals(identities.get(actor.role).accountId(), committed.receipt().actor());
		var internal = JsonObject.readFrom(choice.toString()).set("version", 1);
		assertEquals(new JsonDigest().sha256(new CanonicalJson().encode(internal, 1024)), committed.receipt().fingerprint());
		var next = "home".equals(home.load().getString("actor", null)) ? home : away;
		var prompt = next.load().get("prompt");
		assertEquals("receive", prompt.asObject().getString("kind", ""));
		restart();
		var returning = new Peer(actor.role);
		var retry = returning.ask(choice);
		assertTrue(retry.getBoolean("duplicate", false), retry::toString);
		assertEquals(1, retry.getInt("acceptedRevision", -1));
		returning.reject(choice.set("optionId", "tails"), "setupState", "REQUEST_ID_REUSED");
		var chooser = actor == next ? returning : new Peer(next.role);
		assertEquals(prompt, chooser.load().get("prompt"));
		assertEquals(committed, storage.row(id));
		assertTrue(new Peer("spectator").ask(watch).get("state").asObject().get("prompt").isNull());
		chooser.ask(setup("choice", "receive").add("expectedRevision", 1).add("promptId", id + "-1").add("optionId", "receive"));
		var placement = storage.row(id);
		assertEquals(2, placement.revision());
		var deployed = chooser.load();
		assertEquals("SETUP", deployed.getString("phase", ""));
		String role = deployed.get("actor").asString();
		var setter = role.equals(chooser.role) ? chooser : new Peer(role);
		var players = deployed.get("players").asArray().values().stream().map(JsonValue::asObject)
			.filter(player -> role.equals(player.getString("role", null)) && player.get("x").isNumber()).toList();
		var target = players.get(1);
		var swap = setup("place", "swap").add("expectedRevision", 2).add("playerId", players.getFirst().get("id"))
			.add("to", new JsonObject().add("x", target.get("x")).add("y", target.get("y")));
		assertEquals("ACCEPTED", setter.ask(swap).getString("code", ""));
		when(directory.reauthorize(identities.get(role))).thenThrow(new V2PrincipalAuthenticator.Rejected());
		setter.reject(swap, "error", "AUTHENTICATION_REQUIRED");
		setter.reject(swap.set("requestId", "revoked"), "error", "AUTHENTICATION_REQUIRED");
		assertEquals(placement, storage.row(id));
	}

	private JsonObject request(String type, String key) {
		return new JsonObject().add("version", 2).add("type", type).add("requestId", key);
	}

	private JsonObject setup(String operation, String key) {
		return request("setup", key).add("operation", operation).add("matchId", id);
	}

	private final class Peer implements BrowserConnection {
		private final String role;
		private JsonObject last;

		Peer(String role) {
			this.role = role;
			ask(request("authenticate", "auth").add("bearer", role).add("liveTranscript", true)
				.add("coachChanges", !"spectator".equals(role)));
		}

		@Override public void send(String message) { last = JsonObject.readFrom(message); }

		JsonObject load() { return ask(setup("load", "load")).get("state").asObject(); }

		JsonObject ask(JsonObject request) {
			last = null;
			adapter.receive(this, request.toString());
			assertEquals(request.get("requestId"), last.get("requestId"), last::toString);
			assertEquals(2, last.getInt("version", -1));
			return last;
		}

		void reject(JsonObject request, String type, String code) {
			var reply = ask(request);
			assertEquals(code, reply.getString("code", ""), reply::toString);
			assertEquals(type, reply.getString("type", ""));
			assertTrue(reply.get("state") == null || reply.get("state").isNull());
		}
	}
}
