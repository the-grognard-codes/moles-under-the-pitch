package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.db.JdbcConnections;
import com.fumbbl.ffb.server.local.PreparationExchange;

import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;
import com.fumbbl.ffb.server.team.SavedTeamRepository;
import com.fumbbl.ffb.server.team.SavedTeamService;
import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;
import com.fumbbl.ffb.server.team.bb2025.TeamDraft;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class V2PreparationServiceTest {
	private final PreparationExchange exchange = new PreparationExchange();
	@Test void definiteAdmissionRefusalsStayDistinctFromCleanupUncertaintyForEveryPreparationEntry() {
		String account = "00000000-0000-0000-0000-000000000001", match = "00000000-0000-0000-0000-000000000002";
		for (SQLException failure : new SQLException[] {new JdbcConnections.NotStarted(), new JdbcConnections.CommitNotStarted(),
			new JdbcConnections.Unavailable(), new JdbcConnections.CleanupNotStarted()}) {
			V2PreparationService service = new V2PreparationService(() -> { throw failure; }, null, null, Clock.systemUTC());
			String expected = failure instanceof JdbcConnections.CleanupNotStarted ? "MATCH_OUTCOME_UNKNOWN" : "PERSISTENCE_FAILED";
			assertEquals(expected, exchange.send(service, account, create("refused", match)).getString("code", null));
			JsonObject join = new JsonObject().add("version", 2).add("type", "preparedMatch").add("operation", "join")
				.add("requestId", "refused_join").add("invitationCode", "abcdefghijklmnopqrstuv").add("teamId", match).add("expectedDocumentVersion", 1);
			assertEquals(expected, exchange.send(service, account, join).getString("code", null));
			for (String operation : new String[] {"reissue", "revoke"}) {
				JsonObject request = new JsonObject().add("version", 2).add("type", "preparedMatch").add("operation", operation)
					.add("requestId", "refused_" + operation).add("matchId", match);
				assertEquals(expected, exchange.send(service, account, request).getString("code", null));
			}
			assertEquals(expected, exchange.reply(service.releaseAbandoned(account, match, "refused_release", true)).getString("code", null));
		}
	}
	@Test void createsBogrukWithASeparateFrozenCloneAndPreservesHisRosterChoice() throws Exception {
		Connection connection = connection(false);
		PreparedStatement stored = mock(PreparedStatement.class);
		when(connection.prepareStatement(startsWith("INSERT INTO ffb_prepared_matches"))).thenReturn(stored);
		when(stored.executeUpdate()).thenReturn(1);
		RosterCatalog catalog = new RosterCatalog();
		String account = "00000000-0000-0000-0000-000000000001";
		SavedTeamService<TeamDraft> teams = teamService(catalog, account);
		String teamId = teams.list(account).get(0).teamId;
		V2PreparationService service = new V2PreparationService(() -> connection, teams, catalog, Clock.systemUTC());
		JsonObject request = new JsonObject().add("version", 2).add("type", "preparedMatch")
			.add("operation", "createComputer").add("requestId", "bogruk_1")
			.add("teamId", teamId).add("expectedDocumentVersion", 1)
			.add("computerId", ComputerOpponentService.BOGRUK_ID)
			.add("computerTeamId", teamId).add("expectedComputerDocumentVersion", 1);
		JsonObject response = exchange.send(service, account, request);
		assertEquals("ACCEPTED", response.getString("code", null));
		JsonObject document = response.get("document").asObject();
		String matchId = document.getString("matchId", null);
		ComputerOpponentService computers = new ComputerOpponentService(null);
		assertEquals(ComputerOpponentService.BOGRUK_TEAM_NAME, document.get("away").asObject().getString("teamName", null));
		assertEquals(computers.cloneTeamId(matchId, ComputerOpponentService.BOGRUK_ID),
			document.get("away").asObject().getString("sourceTeamId", null));
		assertTrue(!computers.cloneTeamId(matchId).equals(computers.cloneTeamId(matchId, ComputerOpponentService.BOGRUK_ID)));
		assertTrue(document.get("computer") == null, "private policy identity is not a preparation projection field");
		ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
		verify(stored).setString(eq(3), payload.capture());
		MatchDocument reloaded = new MatchJson().decode(payload.getValue(), 2);
		assertEquals("Bogruk the Almost Clever", reloaded.away.team.coachName);
		assertEquals(ComputerOpponentService.BOGRUK_ID, reloaded.computer.opponentId);
		assertEquals("bogruk-v1", reloaded.computer.policyVersion);
		assertEquals(ComputerOpponentService.BOGRUK_ID, computers.coach(reloaded).opponentId);
	}
	@Test
	void createsComputerMatchWithDistinctFrozenCloneAndNoInvitation() throws Exception {
		Connection connection = connection(false); RosterCatalog catalog = new RosterCatalog();
		PreparedStatement stored = mock(PreparedStatement.class);
		when(connection.prepareStatement(startsWith("INSERT INTO ffb_prepared_matches"))).thenReturn(stored);
		when(stored.executeUpdate()).thenReturn(1);
		String account = "00000000-0000-0000-0000-000000000001";
		SavedTeamService<TeamDraft> teams = teamService(catalog, account);
		String teamId = teams.list(account).get(0).teamId;
		V2PreparationService service = new V2PreparationService(() -> connection, teams, catalog, Clock.systemUTC());
		JsonObject request = new JsonObject().add("version", 2).add("type", "preparedMatch")
			.add("operation", "createComputer").add("requestId", "computer_1")
			.add("teamId", teamId).add("expectedDocumentVersion", 1)
			.add("computerId", ComputerOpponentService.BUGMAN_ID)
			.add("computerTeamId", teamId).add("expectedComputerDocumentVersion", 1);
		JsonObject response = exchange.send(service, account, request);
		assertEquals("ACCEPTED", response.getString("code", null));
		JsonObject document = response.get("document").asObject();
		assertEquals("AWAITING_SETUP", document.getString("lifecycle", null));
		assertEquals(2, document.getInt("documentVersion", -1));
		assertEquals("Bugman's Best", document.get("away").asObject().getString("teamName", null));
		assertEquals(document.get("home").asObject().getString("rosterId", null),
			document.get("away").asObject().getString("rosterId", null));
		assertTrue(!document.get("home").asObject().getString("sourceTeamId", null)
			.equals(document.get("away").asObject().getString("sourceTeamId", null)));
		assertTrue(response.get("invitationCode").isNull());
		verify(connection).commit();
		ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
		verify(stored).setString(eq(3), payload.capture());
		MatchDocument reloaded = new MatchJson().decode(payload.getValue(), 2);
		assertEquals("Gobbo “Wot Now?” Snotpick", reloaded.away.team.coachName);
		assertEquals(ComputerOpponentService.BUGMAN_ID, reloaded.computer.opponentId);
		assertEquals("random-v1", reloaded.computer.policyVersion);
		assertTrue(new MatchJson().publicDocument(reloaded).get("away").asObject().get("coachName") == null);
		JsonObject legacy = new MatchJson().encode(reloaded);
		legacy.get("away").asObject().remove("coachName");
		MatchDocument oldMatch = new MatchJson().decode(legacy.toString(), 2);
		assertTrue(oldMatch.away.team.coachName == null);
		assertEquals(reloaded.away.team.sourceTeamId, oldMatch.away.team.sourceTeamId);
	}

	@Test
	void computerCanCloneDifferentOwnedRoster() throws Exception {
		Connection connection = connection(false); RosterCatalog catalog = new RosterCatalog();
		String account = "00000000-0000-0000-0000-000000000001";
		SavedTeamService<TeamDraft> teams = new SavedTeamService<>(new MemoryTeams(), catalog);
		String humanTeamId = teams.create(account, "human-seed", namedDraft(catalog)).document.teamId;
		String orcTeamId = teams.create(account, "orc-seed", namedOrcDraft(catalog)).document.teamId;
		V2PreparationService service = new V2PreparationService(() -> connection, teams, catalog, Clock.systemUTC());
		JsonObject request = new JsonObject().add("version", 2).add("type", "preparedMatch")
			.add("operation", "createComputer").add("requestId", "computer_orcs")
			.add("teamId", humanTeamId).add("expectedDocumentVersion", 1)
			.add("computerId", ComputerOpponentService.BUGMAN_ID)
			.add("computerTeamId", orcTeamId).add("expectedComputerDocumentVersion", 1);
		JsonObject response = exchange.send(service, account, request);
		assertEquals("ACCEPTED", response.getString("code", null));
		JsonObject document = response.get("document").asObject();
		assertEquals("human", document.get("home").asObject().getString("rosterId", null));
		assertEquals("orc", document.get("away").asObject().getString("rosterId", null));
		assertEquals("Bugman's Best", document.get("away").asObject().getString("teamName", null));
	}

	@Test void rejectsAComputerMatchWithTheSameFrozenCloneIdentityInBothSeats() throws Exception {
		Connection connection = connection(false);
		RosterCatalog catalog = new RosterCatalog();
		String account = "00000000-0000-0000-0000-000000000001";
		String requestId = "ambiguous-clone";
		String matchId = UUID.nameUUIDFromBytes(("v2-prepared-match\n" + account + "\n" + requestId)
			.getBytes(StandardCharsets.UTF_8)).toString();
		String cloneId = new ComputerOpponentService(null).cloneTeamId(matchId);
		MemoryTeams repository = new MemoryTeams();
		SavedTeamService<TeamDraft> teams = new SavedTeamService<>(repository, catalog);
		String seed = teams.create(account, "seed", namedDraft(catalog)).document.teamId;
		SavedTeamRepository.Record source = repository.find(account, seed);
		JsonObject imported = JsonObject.readFrom(source.json).set("teamId", cloneId);
		imported.get("draft").asObject().set("teamName", ComputerOpponentService.BUGMAN_TEAM_NAME);
		repository.insert(new SavedTeamRepository.Record(cloneId, account, 1, source.catalogVersion, imported.toString()));
		V2PreparationService service = new V2PreparationService(() -> connection, teams, catalog, Clock.systemUTC());
		JsonObject request = new JsonObject().add("version", 2).add("type", "preparedMatch")
			.add("operation", "createComputer").add("requestId", requestId)
			.add("teamId", cloneId).add("expectedDocumentVersion", 1)
			.add("computerId", ComputerOpponentService.BUGMAN_ID)
			.add("computerTeamId", seed).add("expectedComputerDocumentVersion", 1);

		assertEquals("INCOMPATIBLE_TEAM", exchange.send(service, account, request).getString("code", null));
		verify(connection, never()).prepareStatement(startsWith("INSERT INTO ffb_prepared_matches"));
	}

	@Test void completedCompressedComputerMatchRemainsAuthorizedAndLeavesActiveJobQueue() throws Exception {
		RosterCatalog catalog = new RosterCatalog();
		String matchId = "00000000-0000-0000-0000-000000000021";
		TeamDraft draft = namedDraft(catalog);
		FrozenTeam home = new FrozenTeam("00000000-0000-0000-0000-000000000011", 1, "home", draft, 550000, 0, catalog);
		ComputerOpponentService computers = new ComputerOpponentService(null);
		FrozenTeam away = home.copyForMatch(computers.cloneTeamId(matchId), "away", ComputerOpponentService.BUGMAN_TEAM_NAME,
			ComputerOpponentService.BUGMAN_NAME);
		Map<String, MatchDocument.Request> requests = new LinkedHashMap<>();
		requests.put("home\ncreate_1", new MatchDocument.Request("create|" + home.sourceTeamId + "|1|away"));
		requests.put("away\njoin_1", new MatchDocument.Request("join|" + matchId + "|1|" + away.sourceTeamId + "|1"));
		requests.put("home\nactivate_1", new MatchDocument.Request("activate|" + matchId + "|2"));
		MatchDocument activated = new MatchDocument(matchId, 3, "away", MatchDocument.Lifecycle.ACTIVATED,
			new MatchDocument.Member("home", "home", home), new MatchDocument.Member("away", "away", away), requests, null);
		JsonObject seal = CompactApplicationFixture.sealHeader(activated).add("matchId", matchId).add("finalRevision", 1)
			.add("recordCount", 2).add("digest", "0".repeat(64)).add("completedAt", 1234).add("homeScore", 1).add("awayScore", 0);
		MatchDocument completed = activated.completed(new CompletedMatch(seal, activated));
		String rawDocument = new MatchJson().encode(completed).toString();
		assertEquals(4, JsonObject.readFrom(rawDocument).getInt("formatVersion", -1));
		assertEquals("Gobbo “Wot Now?” Snotpick", new MatchJson().decode(rawDocument, 4).away.team.coachName);
		JsonObject legacy = JsonObject.readFrom(rawDocument);
		legacy.get("away").asObject().remove("coachName");
		MatchDocument historical = new MatchJson().decode(legacy.toString(), 4);
		assertTrue(historical.away.team.coachName == null);
		assertEquals(legacy.toString(), new MatchJson().encode(historical).toString());
		String storedDocument = new BoundedJsonStorageCodec(BoundedJsonStorageCodec.PREPARED_ENCODED_LIMIT,
			BoundedJsonStorageCodec.PREPARED_DECODED_LIMIT).encode(rawDocument);
		assertTrue(!rawDocument.equals(storedDocument), "completed fixture should exercise the storage envelope");

		Connection connection = mock(Connection.class);
		AtomicInteger documentReads = new AtomicInteger();
		when(connection.prepareStatement(anyString())).thenAnswer(call -> {
			String sql = call.getArgument(0);
			PreparedStatement query = mock(PreparedStatement.class);
			ResultSet rows = mock(ResultSet.class);
			if (sql.startsWith("SELECT role FROM ffb_v2_match_members")) {
				when(rows.next()).thenReturn(true);
				when(rows.getString(1)).thenReturn("away");
			} else if (sql.startsWith("SELECT document_version,document_json FROM ffb_prepared_matches")) {
				documentReads.incrementAndGet();
				when(rows.next()).thenReturn(true); when(rows.getInt(1)).thenReturn(4); when(rows.getString(2)).thenReturn(storedDocument);
			} else when(rows.next()).thenReturn(false);
			when(query.executeQuery()).thenReturn(rows);
			return query;
		});
		V2PreparationService service = new V2PreparationService(() -> connection, null, catalog, Clock.systemUTC(), computers);
		assertTrue(service.isComputerMatch(matchId));
		assertEquals(new V2PreparationService.ComputerInventory(List.of()), service.activeComputerMatches(),
			"a completed match is no longer an active computer job");
		assertEquals(1, documentReads.get(), "historical completed rows must be filtered before document decode");
		verify(connection).prepareStatement(startsWith("SELECT p.match_id FROM compact_state"));
	}

	@Test void randomCoachKeepsStoredMembershipAndCloneIdentifiers() {
		ComputerOpponentService computers = new ComputerOpponentService(null);
		String matchId = "00000000-0000-0000-0000-000000000021";
		assertTrue(computers.supports("coach-bugman-random"));
		assertEquals(UUID.nameUUIDFromBytes("computer-opponent\ncoach-bugman-random"
			.getBytes(StandardCharsets.UTF_8)).toString(), computers.memberId());
		assertEquals(UUID.nameUUIDFromBytes(("computer-team\ncoach-bugman-random\n" + matchId)
			.getBytes(StandardCharsets.UTF_8)).toString(), computers.cloneTeamId(matchId));
	}

	@Test
	void rejectsMalformedAccountBeforeOpeningDatabase() {
		V2PreparationService service = new V2PreparationService(() -> { throw new AssertionError("database must not be opened"); }, null, null, Clock.systemUTC());
		JsonObject response = exchange.send(service, "not-an-account", new JsonObject().add("version", 2).add("type", "preparedMatch").add("operation", "create").add("requestId", "create_1").add("teamId", "00000000-0000-0000-0000-000000000001").add("expectedDocumentVersion", 1));
		assertEquals("INVALID_REQUEST", response.getString("code", null));
		assertTrue(response.get("document").isNull());
		assertTrue(response.get("invitationCode").isNull());
	}

	@Test
	void failureResponseNeverProjectsAccountIdentifiers() {
		V2PreparationService service = new V2PreparationService(() -> { throw new AssertionError("database must not be opened"); }, null, null, Clock.systemUTC());
		JsonObject response = exchange.send(service, "00000000-0000-0000-0000-000000000001", new JsonObject().add("version", 2).add("type", "preparedMatch").add("operation", "join").add("requestId", "join_1").add("invitationCode", "not-a-valid-bearer-code").add("teamId", "00000000-0000-0000-0000-000000000002").add("expectedDocumentVersion", 1));
		assertEquals("INVITATION_INVALID", response.getString("code", null));
		assertEquals(JsonValue.NULL, response.get("callerRole"));
		assertTrue(!response.toString().contains("00000000-0000-0000-0000-000000000001"));
	}

	@Test
	void createsDocumentMembershipInviteAndRetryMetadataInOneTransaction() throws Exception {
		Connection connection = connection(false); RosterCatalog catalog = new RosterCatalog(); String account = "00000000-0000-0000-0000-000000000001";
		SavedTeamService<TeamDraft> teams = teamService(catalog, account);
		V2PreparationService service = new V2PreparationService(() -> connection, teams, catalog, Clock.fixed(Instant.ofEpochMilli(1000), ZoneOffset.UTC));
		String teamId = teams.list(account).get(0).teamId;
		JsonObject response = exchange.send(service, account, create("create_1", teamId));
		assertEquals("ACCEPTED", response.getString("code", null));
		assertEquals("home", response.getString("callerRole", null));
		assertEquals(3, response.get("document").asObject().getInt("formatVersion", -1));
		assertEquals("The Moles", response.get("document").asObject().get("home").asObject().getString("teamName", null));
		assertEquals(1, response.get("document").asObject().get("home").asObject().get("roster").asObject().get("players").asArray().get(0).asObject().getInt("jerseyNumber", -1));
		assertTrue(response.getString("invitationCode", "").matches("[A-Za-z0-9_-]{22}"));
		assertEquals("away", response.get("document").asObject().get("invitation").asObject().getString("intendedOpponent", null));
		verify(connection).commit(); verify(connection, never()).rollback();
	}
	@Test
	void accountOwnedOrcTeamFreezesWithItsRosterAndTrollParameter() throws Exception {
		Connection connection = connection(false); RosterCatalog catalog = new RosterCatalog();
		String account = "00000000-0000-0000-0000-000000000001";
		SavedTeamService<TeamDraft> teams = new SavedTeamService<>(new MemoryTeams(), catalog);
		SavedTeamService.Loaded<TeamDraft> saved = teams.create(account, "orc-seed", namedOrcDraft(catalog));
		assertEquals("CURRENT", teams.load(account, saved.document.teamId).versionStatus);
		V2PreparationService service = new V2PreparationService(() -> connection, teams, catalog, Clock.fixed(Instant.ofEpochMilli(1000), ZoneOffset.UTC));
		JsonObject response = exchange.send(service, account, create("orc-create", saved.document.teamId));
		assertEquals("ACCEPTED", response.getString("code", null));
		JsonObject home = response.get("document").asObject().get("home").asObject();
		assertEquals("orc", home.getString("rosterId", null));
		assertEquals(4, home.get("roster").asObject().get("players").asArray().get(10).asObject()
			.get("position").asObject().get("parameters").asObject().getInt("loner", -1));
	}

	@Test
	void rollsBackAllCreateWritesWhenAnInviteWriteFails() throws Exception {
		Connection connection = connection(true); RosterCatalog catalog = new RosterCatalog(); String account = "00000000-0000-0000-0000-000000000001";
		SavedTeamService<TeamDraft> teams = teamService(catalog, account);
		V2PreparationService service = new V2PreparationService(() -> connection, teams, catalog, Clock.fixed(Instant.ofEpochMilli(1000), ZoneOffset.UTC));
		JsonObject response = exchange.send(service, account, create("create_2", teams.list(account).get(0).teamId));
		assertEquals("MATCH_OUTCOME_UNKNOWN", response.getString("code", null));
		verify(connection).rollback(); verify(connection, never()).commit();
	}

	@Test
	void persistsJoinedAndReleasedDocumentsWithDecodableUpdatePayloads() throws Exception {
		RosterCatalog catalog = new RosterCatalog(); TeamDraft draft = draft(catalog);
		FrozenTeam home = new FrozenTeam("00000000-0000-0000-0000-000000000011", 1, "home", draft, 550000, 0, catalog);
		FrozenTeam away = new FrozenTeam("00000000-0000-0000-0000-000000000012", 1, "away", draft, 550000, 0, catalog);
		String matchId = "00000000-0000-0000-0000-000000000021";
		Map<String, MatchDocument.Request> history = new LinkedHashMap<>(); history.put("home\ncreate_1", new MatchDocument.Request("create|00000000-0000-0000-0000-000000000011|1|away"));
		MatchDocument waiting = new MatchDocument(matchId, 1, "away", MatchDocument.Lifecycle.WAITING_FOR_OPPONENT, new MatchDocument.Member("home", "home", home), null, history);
		MatchDocument joined = waiting.joined(new MatchDocument.Member("away", "away", away), "away\njoin_1", "join|" + matchId + "|1|00000000-0000-0000-0000-000000000012|1");
		Map<String, MatchDocument.Request> releasedHistory = new LinkedHashMap<>(); releasedHistory.put("home\ncreate_1", history.get("home\ncreate_1"));
		MatchDocument released = new MatchDocument(matchId, 1, "away", MatchDocument.Lifecycle.WAITING_FOR_OPPONENT, waiting.home, null, releasedHistory);
		assertUpdateDecodes(joined, 1, 2); assertUpdateDecodes(released, 2, 1);
	}

	private void assertUpdateDecodes(MatchDocument document, int expectedPriorVersion, int expectedNewVersion) throws Exception {
		Connection connection = mock(Connection.class); PreparedStatement statement = mock(PreparedStatement.class); when(connection.prepareStatement(anyString())).thenReturn(statement); when(statement.executeUpdate()).thenReturn(1);
		V2PreparationService service = new V2PreparationService(() -> connection, null, null, Clock.systemUTC());
		Method write = V2PreparationService.class.getDeclaredMethod("writeDocument", Connection.class, MatchDocument.class, int.class); write.setAccessible(true); write.invoke(service, connection, document, expectedPriorVersion);
		ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class); verify(statement).setInt(eq(1), eq(expectedNewVersion)); verify(statement).setString(eq(2), json.capture()); verify(statement).setString(eq(3), eq(document.matchId)); verify(statement).setInt(eq(4), eq(expectedPriorVersion));
		MatchDocument decoded = new MatchJson().decode(json.getValue(), expectedNewVersion); assertEquals(document.lifecycle, decoded.lifecycle); assertEquals(document.away == null, decoded.away == null);
	}

	@Test
	void preparationRejectsForeignStaleAndMigrationRequiredRowsBeforeWriting() throws Exception {
		var current = SavedTeamCompatibilityTest.row(3);
		var legacy = SavedTeamCompatibilityTest.row(2);
		var rows = new SavedTeamCompatibilityTest.Rows();
		rows.insert(current);
		rows.insert(legacy);
		var catalog = new RosterCatalog();
		var teams = new SavedTeamService<>(rows, catalog);
		Connection db = connection(false);
		var service = new V2PreparationService(() -> db, teams, catalog, Clock.systemUTC());
		var request = create("select", current.teamId).set("expectedDocumentVersion", 7);
		assertEquals("NOT_FOUND", exchange.send(service, "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb", request).getString("code", null));
		assertEquals("STALE_TEAM_REVISION", exchange.send(service, current.owner, request.set("expectedDocumentVersion", 6)).getString("code", null));
		assertEquals("MIGRATION_REQUIRED", exchange.send(service, legacy.owner,
			create("legacy", legacy.teamId).set("expectedDocumentVersion", 7)).getString("code", null));
		verify(db, never()).prepareStatement(startsWith("INSERT"));
		verify(db, never()).commit();
		assertEquals(List.of(current, legacy), teams.list(current.owner));
	}

	@Test
	void revokedCreatorCannotDecodeAnExistingPreparation() throws Exception {
		Connection db = connection(false);
		singleRow(db, "SELECT 1 FROM ffb_prepared_matches");
		var service = new V2PreparationService(() -> db, null, new RosterCatalog(), Clock.systemUTC());
		var request = create("create", UUID.randomUUID().toString());
		assertEquals("NOT_FOUND", exchange.send(service, UUID.randomUUID().toString(), request).getString("code", null));
		verify(db, never()).prepareStatement(startsWith("SELECT document_version,document_json"));
		verify(db, never()).commit();
	}

	@Test
	void historicalTeamFreezesTheSamePrivateFactsAndSurvivesLaterEdits() throws Exception {
		var original = SavedTeamCompatibilityTest.row(4);
		var rows = new SavedTeamCompatibilityTest.Rows();
		rows.insert(original);
		var catalog = new RosterCatalog();
		var teams = new SavedTeamService<>(rows, catalog);
		Connection db = connection(false);
		PreparedStatement stored = mock(PreparedStatement.class);
		when(db.prepareStatement(startsWith("INSERT INTO ffb_prepared_matches"))).thenReturn(stored);
		when(stored.executeUpdate()).thenReturn(1);
		var service = new V2PreparationService(() -> db, teams, catalog, Clock.systemUTC());
		var request = create("create", original.teamId).set("expectedDocumentVersion", 7);
		var response = exchange.send(service, original.owner, request);
		assertEquals("ACCEPTED", response.getString("code", null));
		ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
		verify(stored).setString(eq(3), payload.capture());
		var json = new MatchJson();
		String prior = SavedTeamCompatibilityTest.fixture("preparation");
		assertEquals(prior, json.storageText(json.decode(prior, 1)));
		var expected = JsonObject.readFrom(prior).get("home");
		assertEquals(expected, JsonObject.readFrom(payload.getValue()).get("home"));
		var expectedPublic = json.publicDocument(json.decode(prior, 1)).get("home");
		assertEquals(expectedPublic, response.get("document").asObject().get("home"));
		response.get("document").asObject().get("home").asObject().set("teamName", "Presentation only");
		teams.update(original.owner, original.teamId, 7, namedDraft(catalog));
		assertEquals("The Moles", teams.load(original.owner, original.teamId).document.draft.teamName);

		var document = singleRow(db, "SELECT document_version,document_json FROM ffb_prepared_matches");
		when(document.getInt(1)).thenReturn(1);
		when(document.getString(2)).thenReturn(payload.getValue());
		singleRow(db, "SELECT 1 FROM ffb_v2_match_members");
		var retry = singleRow(db, "SELECT fingerprint FROM ffb_v2_preparation_requests");
		when(retry.getString(1)).thenReturn("create|" + original.teamId + "|7|away");

		var duplicate = exchange.send(service, original.owner, request);
		assertEquals("ACCEPTED", duplicate.getString("code", null));
		assertTrue(duplicate.getBoolean("duplicate", false));
		assertEquals(expectedPublic, duplicate.get("document").asObject().get("home"));
		verify(document).getString(2);
		verify(stored).executeUpdate();
	}

	private ResultSet singleRow(Connection db, String sqlPrefix) throws SQLException {
		PreparedStatement query = mock(PreparedStatement.class);
		ResultSet result = mock(ResultSet.class);
		when(db.prepareStatement(startsWith(sqlPrefix))).thenReturn(query);
		when(query.executeQuery()).thenReturn(result);
		when(result.next()).thenReturn(true, false);
		return result;
	}

	private Connection connection(boolean failThirdWrite) throws Exception {
		Connection connection = mock(Connection.class); ResultSet empty = mock(ResultSet.class); when(empty.next()).thenReturn(false);
		AtomicInteger writes = new AtomicInteger();
		when(connection.prepareStatement(anyString())).thenAnswer(call -> {
			PreparedStatement statement = mock(PreparedStatement.class); when(statement.executeQuery()).thenReturn(empty);
			when(statement.executeUpdate()).thenAnswer(write -> {
				if (failThirdWrite && writes.incrementAndGet() == 3) throw new SQLException("injected invite failure");
				return 1;
			});
			return statement;
		});
		return connection;
	}

	private SavedTeamService<TeamDraft> teamService(RosterCatalog catalog, String account) throws SQLException {
		MemoryTeams repository = new MemoryTeams(); SavedTeamService<TeamDraft> service = new SavedTeamService<>(repository, catalog);
		service.create(account, "seed", namedDraft(catalog)); return service;
	}

	private JsonObject create(String requestId, String teamId) { return new JsonObject().add("version", 2).add("type", "preparedMatch").add("operation", "create").add("requestId", requestId).add("teamId", teamId).add("expectedDocumentVersion", 1); }
	private TeamDraft draft(RosterCatalog catalog) {
		List<TeamDraft.Player> players = new ArrayList<>(); for (int slot = 1; slot <= 11; slot++) players.add(new TeamDraft.Player("player" + slot, slot, "lineman", Collections.emptyList()));
		Map<String, Integer> resources = new LinkedHashMap<>(); for (String resource : catalog.getResources().keySet()) resources.put(resource, 0);
		return new TeamDraft(RosterCatalog.VERSION, "BB2025", "human", RosterCatalog.PRESET, "player1", players, resources);
	}

	@Test
	void namedFrozenMatchRoundTripsWithoutReadingSourceTeam() {
		RosterCatalog catalog = new RosterCatalog(); TeamDraft draft = namedDraft(catalog);
		FrozenTeam home = new FrozenTeam("00000000-0000-0000-0000-000000000011", 1, "home", draft, 550000, 0, catalog);
		FrozenTeam away = new FrozenTeam("00000000-0000-0000-0000-000000000012", 1, "away", draft, 550000, 0, catalog);
		String matchId = "00000000-0000-0000-0000-000000000021";
		Map<String, MatchDocument.Request> history = new LinkedHashMap<>();
		history.put("home\ncreate_1", new MatchDocument.Request("create|00000000-0000-0000-0000-000000000011|1|away"));
		MatchDocument waiting = new MatchDocument(matchId, 1, "away", MatchDocument.Lifecycle.WAITING_FOR_OPPONENT,
			new MatchDocument.Member("home", "home", home), null, history);
		MatchDocument joined = waiting.joined(new MatchDocument.Member("away", "away", away), "away\njoin_1",
			"join|" + matchId + "|1|00000000-0000-0000-0000-000000000012|1");
		MatchJson json = new MatchJson(); MatchDocument reloaded = json.decode(json.encode(joined).toString(), 2);
		assertEquals("The Moles", reloaded.home.team.teamName);
		assertEquals("Player 1", reloaded.away.team.players.get(0).playerName);
		assertEquals(1, reloaded.away.team.players.get(0).jerseyNumber);
		assertEquals(3, json.publicDocument(reloaded).getInt("formatVersion", -1));
	}
	private TeamDraft namedDraft(RosterCatalog catalog) {
		List<TeamDraft.Player> players = new ArrayList<>();
		for (int slot = 1; slot <= 11; slot++) players.add(new TeamDraft.Player("player" + slot, slot, slot, "Player " + slot, "lineman", Collections.emptyList()));
		return new TeamDraft(TeamDraft.FORMAT_VERSION, "The Moles", RosterCatalog.VERSION, "BB2025", "human", RosterCatalog.PRESET,
			"player1", players, draft(catalog).resources);
	}
	private TeamDraft namedOrcDraft(RosterCatalog catalog) {
		List<TeamDraft.Player> players = new ArrayList<>();
		for (int slot = 1; slot <= 11; slot++) players.add(new TeamDraft.Player("player" + slot, slot, slot, "Orc " + slot,
			slot == 11 ? "troll" : "orc-lineman", Collections.emptyList()));
		Map<String, Integer> resources = new LinkedHashMap<>(); for (String resource : catalog.getResources().keySet()) resources.put(resource, 0);
		resources.put("rerolls", 2);
		return new TeamDraft(TeamDraft.FORMAT_VERSION, "The Orcs", RosterCatalog.VERSION, "BB2025", "orc", RosterCatalog.PRESET,
			"player1", players, resources);
	}

	private static final class MemoryTeams implements SavedTeamRepository {
		private final Map<String, Record> teams = new LinkedHashMap<>();
		@Override public Record find(String owner, String teamId) { Record found = teams.get(teamId); return found != null && owner.equals(found.owner) ? found : null; }
		@Override public List<Record> list(String owner) { List<Record> found = new ArrayList<>(); for (Record team : teams.values()) if (owner.equals(team.owner)) found.add(team); return found; }
		@Override public void insert(Record record) { teams.put(record.teamId, record); }
		@Override public boolean replace(Record record, int expectedVersion) { teams.put(record.teamId, record); return true; }
	}
}
