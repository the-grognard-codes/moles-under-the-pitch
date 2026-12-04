package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.team.SavedTeamDocument;
import com.fumbbl.ffb.server.team.SavedTeamJson;
import com.fumbbl.ffb.server.team.SavedTeamRepository;
import com.fumbbl.ffb.server.team.SavedTeamService;
import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;
import com.fumbbl.ffb.server.team.bb2025.TeamDraft;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchServiceTest {
	private RosterCatalog catalog;
	private Teams sources;
	private Matches matches;
	private SavedTeamService teams;
	private MatchService service;
	private final MatchJson json = new MatchJson();
	private String homeTeam, awayTeam;

	@BeforeEach
	void setup() throws Exception {
		catalog = new RosterCatalog(); sources = new Teams(); matches = new Matches();
		teams = new SavedTeamService(sources, catalog); service = new MatchService(matches, teams, catalog);
		homeTeam = teams.create("home", draft(0)).document.teamId; awayTeam = teams.create("away", draft(0)).document.teamId;
	}

    @Test void frozenColorsSurviveSourceEditsDeletionAndStoredReloadWhileHistoricalAbsenceStaysAbsent() throws Exception {
        String id = matchId(accepted("home", create(homeTeam, "away")));
        accepted("away", join(id, awayTeam));
        String frozen = matches.rows.get(id).json;
        TeamDraft old = draft(0);
        TeamDraft changed = new TeamDraft(old.draftVersion, old.teamName, old.catalogVersion, old.ruleset, old.rosterId,
            old.presetId, old.captainId, old.players, old.resources, new com.fumbbl.ffb.server.team.TeamColors("red", "white"));
        teams.update("home", homeTeam, 1, changed);
        teams.delete("away", awayTeam, 1);
        MatchDocument recovered = json.decode(frozen, 2);
        assertEquals("navy", recovered.home.team.colors.primary());
        assertEquals("ivory", recovered.away.team.colors.secondary());
        assertEquals(frozen, matches.rows.get(id).json);
        assertEquals(recovered.home.team.colors.encode(), new MatchTeamArt().project(recovered.home.team).get("colors"));
        assertEquals(recovered.home.team.colors, recovered.home.team.copyForMatch(homeTeam, "home", "Copy").colors);
        JsonObject historical = JsonObject.readFrom(frozen);
        historical.get("home").asObject().remove("colors"); historical.get("away").asObject().remove("colors");
        MatchDocument prior = json.decode(historical.toString(), 2);
        assertEquals(null, prior.home.team.colors);
        assertEquals(null, new MatchTeamArt().project(prior.home.team).get("colors"));
    }
	@Test
	void bothIdentitiesCanCreateAndOnlyInvitedIdentityTakesAwayRole() {
		for (String owner : new String[] { "home", "away" }) {
			String other = "home".equals(owner) ? "away" : "home";
			JsonObject created = accepted(owner, create("home".equals(owner) ? homeTeam : awayTeam, other));
			assertEquals("home", created.getString("callerRole", null));
			String id = matchId(created);
			assertEquals("AUTHORIZATION", invoke(owner, join(id, "home".equals(owner) ? homeTeam : awayTeam)).getString("code", null));
			JsonObject joined = accepted(other, join(id, "home".equals(other) ? homeTeam : awayTeam));
			assertEquals("away", joined.getString("callerRole", null));
			assertEquals("AWAITING_SETUP", joined.get("document").asObject().getString("lifecycle", null));
			assertEquals(joined.get("document"), accepted(owner, load(id)).get("document"));
			assertEquals(2, matches.rows.get(id).documentVersion);
		}
	}

	@Test
	void sourceEditAndImportCannotChangeEitherFrozenRoster() throws Exception {
		String id = matchId(accepted("home", create(homeTeam, "away")));
		accepted("away", join(id, awayTeam)); String before = matches.rows.get(id).json;
		teams.update("home", homeTeam, 1, draft(2));
		SavedTeamDocument imported = teams.load("away", awayTeam).document;
		teams.importDocument("away", new SavedTeamJson(catalog).encode(imported).toString());
		assertEquals(before, matches.rows.get(id).json);
		assertEquals(1, accepted("home", load(id)).get("document").asObject().get("home").asObject().getInt("sourceDocumentVersion", 0));
	}
	@Test
	void humanAndOrcTeamsSaveJoinAndFreezeIndependentRosterFacts() throws Exception {
		String orcId = teams.create("away", orcDraft()).document.teamId;
		assertEquals("CURRENT", teams.load("away", orcId).versionStatus);
		String id = matchId(accepted("home", create(homeTeam, "away")));
		JsonObject joined = accepted("away", join(id, orcId)).get("document").asObject();
		assertEquals("human", joined.get("home").asObject().getString("rosterId", null));
		assertEquals("orc", joined.get("away").asObject().getString("rosterId", null));
		assertEquals(RosterCatalog.VERSION, joined.get("away").asObject().getString("catalogVersion", null));
		JsonObject storedAway = JsonObject.readFrom(matches.rows.get(id).json).get("away").asObject();
		assertEquals(60000, storedAway.get("resolvedCatalog").asObject().get("resources").asArray().get(0).asObject().getInt("cost", -1));
		assertEquals(4, storedAway.get("roster").asObject().get("players").asArray().get(10).asObject()
			.get("position").asObject().get("parameters").asObject().getInt("loner", -1));
		assertEquals("AWAITING_SETUP", joined.getString("lifecycle", null));
		assertEquals(joined, accepted("home", load(id)).get("document"));
		accepted("home", activate(id));
	}
	@Test
	void twoOrcTeamsCanJoinAndActivateUnderTheSharedExhibitionPreset() throws Exception {
		String homeOrcs = teams.create("home", orcDraft()).document.teamId;
		String awayOrcs = teams.create("away", orcDraft()).document.teamId;
		String id = matchId(accepted("home", create(homeOrcs, "away")));
		JsonObject joined = accepted("away", join(id, awayOrcs)).get("document").asObject();
		assertEquals("orc", joined.get("home").asObject().getString("rosterId", null));
		assertEquals("orc", joined.get("away").asObject().getString("rosterId", null));
		assertEquals("AWAITING_SETUP", joined.getString("lifecycle", null));
		assertEquals("ACTIVATED", accepted("home", activate(id)).get("document").asObject().getString("lifecycle", null));
	}
	@Test
	void expandedCatalogFitsPreparedMatchStorageLimitForTwoTeams() {
		String id = matchId(accepted("home", create(homeTeam, "away")));
		accepted("away", join(id, awayTeam));
		assertTrue(matches.rows.get(id).json.getBytes(StandardCharsets.UTF_8).length <= 65536);
	}
	@Test
	void frozenMatchFromPreviousHumanCatalogRemainsReadable() {
		Set<String> oldSkills = new HashSet<>(Arrays.asList("block", "dodge", "catch", "pass", "sure-hands", "tackle",
			"pro", "right-stuff", "stunty", "bone-head", "loner", "mighty-blow", "thick-skull", "throw-team-mate"));
		for (String version : Arrays.asList(RosterCatalog.LEGACY_VERSION, RosterCatalog.PREVIOUS_VERSION, RosterCatalog.HUMAN_SKILLS_VERSION)) {
			String id = matchId(accepted("home", create(homeTeam, "away")));
			JsonObject stored = JsonObject.readFrom(matches.rows.get(id).json);
			JsonObject home = stored.get("home").asObject();
			home.set("catalogVersion", version);
			home.set("presetId", "human-exhibition-1150");
			home.set("presetVersion", version);
			JsonObject resolved = home.get("resolvedCatalog").asObject();
			resolved.set("catalogVersion", version);
			resolved.set("presetId", "human-exhibition-1150");
			Set<String> supported = new HashSet<>(oldSkills);
			if (RosterCatalog.PREVIOUS_VERSION.equals(version)) supported.addAll(Arrays.asList("guard", "wrestle", "sidestep", "sure-feet"));
			if (RosterCatalog.HUMAN_SKILLS_VERSION.equals(version)) supported.addAll(com.fumbbl.ffb.server.team.bb2025.SkillDefinitions.all().keySet());
			com.eclipsesource.json.JsonArray skills = resolved.get("skills").asArray();
			for (int index = skills.size() - 1; index >= 0; index--) {
				JsonObject skill = skills.get(index).asObject();
				String skillId = skill.get("id").asString();
				if (!supported.contains(skillId)) skills.remove(index);
				else if (!RosterCatalog.HUMAN_SKILLS_VERSION.equals(version)
					&& ("thick-skull".equals(skillId) || ("mighty-blow".equals(skillId) && RosterCatalog.LEGACY_VERSION.equals(version))))
					skill.set("selectable", false);
			}
			matches.rows.put(id, new MatchRepository.Record(id, 1, stored.toString()));
			assertEquals(version, accepted("home", load(id)).get("document").asObject()
				.get("home").asObject().getString("catalogVersion", null));
			assertEquals(stored.toString(), matches.rows.get(id).json);
		}
	}

	@Test
	void exactRetriesSurviveNewServiceAndReturnCurrentRecordEvenAfterSourceChanges() throws Exception {
		JsonObject create = create(homeTeam, "away"); String id = matchId(accepted("home", create));
		JsonObject join = join(id, awayTeam); accepted("away", join);
		teams.update("home", homeTeam, 1, draft(1)); teams.update("away", awayTeam, 1, draft(1));
		service = new MatchService(matches, teams, catalog);
		JsonObject retry = accepted("home", create); assertTrue(retry.getBoolean("duplicate", false));
		assertEquals(2, retry.get("document").asObject().getInt("documentVersion", 0));
		assertTrue(accepted("away", join).getBoolean("duplicate", false));
		assertEquals(1, matches.rows.size()); assertEquals(2, matches.writes);
		create.set("expectedDocumentVersion", 2); assertEquals("REQUEST_ID_REUSED", invoke("home", create).getString("code", null));
		join.set("expectedDocumentVersion", 2); assertEquals("REQUEST_ID_REUSED", invoke("away", join).getString("code", null));
	}

	@Test
	void changedJsonPropertyOrderIsAnExactSemanticRetry() {
		JsonObject create = create(homeTeam, "away"); accepted("home", create);
		JsonObject reordered = new JsonObject(); List<String> keys = new ArrayList<>(create.names()); Collections.reverse(keys);
		for (String key : keys) reordered.add(key, create.get(key));
		assertTrue(accepted("home", reordered).getBoolean("duplicate", false)); assertEquals(1, matches.rows.size());
	}

	@Test
	void foreignTeamStaleVersionAndInvitationFailuresDoNotWrite() throws Exception {
		assertEquals("NOT_FOUND", invoke("home", create(awayTeam, "away")).getString("code", null));
		assertEquals("INVITATION_REQUIRED", invoke("home", create(homeTeam, "home")).getString("code", null));
		teams.update("home", homeTeam, 1, draft(1));
		assertEquals("STALE_TEAM_REVISION", invoke("home", create(homeTeam, "away")).getString("code", null));
		assertEquals(0, matches.rows.size());
		assertEquals("AUTHENTICATION_REQUIRED", invoke("intruder", create(homeTeam, "away")).getString("code", null));
	}

	@Test
	void invalidUnavailableRulesetAndPresetSelectionsCannotCreate() {
		SavedTeamRepository.Record original = sources.rows.get(homeTeam);
		for (String kind : new String[] { "invalid", "catalog", "ruleset", "preset" }) {
			JsonObject document = JsonObject.readFrom(original.json); JsonObject draft = document.get("draft").asObject();
			String version = original.catalogVersion;
			if ("invalid".equals(kind)) draft.get("players").asArray().remove(0);
			if ("catalog".equals(kind)) { version = "unavailable"; draft.set("catalogVersion", version); document.set("catalogVersion", version); }
			if ("ruleset".equals(kind)) { draft.set("ruleset", "UNSUPPORTED"); document.set("ruleset", "UNSUPPORTED"); }
			if ("preset".equals(kind)) draft.set("presetId", "unsupported");
			sources.rows.put(homeTeam, new SavedTeamRepository.Record(homeTeam, "home", 1, version, document.toString()));
			JsonObject rejected = invoke("home", create(homeTeam, "away")); assertNotEquals("ACCEPTED", rejected.getString("code", null));
			assertEquals(0, matches.rows.size()); assertEquals(document.toString(), sources.rows.get(homeTeam).json);
		}
	}

	@Test
	void strictRequestsRejectClaimsDuplicatesBadVersionsAndExcessiveNesting() {
		JsonObject create = create(homeTeam, "away");
		for (String claim : new String[] { "owner", "role", "statistics", "price", "valid", "catalog", "document" }) {
			JsonObject request = JsonObject.readFrom(create.toString()).add(claim, "forged");
			assertEquals("INVALID_REQUEST", invoke("home", request).getString("code", null));
		}
		assertEquals("INVALID_REQUEST", json.handle(service, "home", create.toString().replace("\"version\":1", "\"version\":1,\"version\":1")).getString("code", null));
		assertEquals("INVALID_REQUEST", json.handle(service, "home", "[[[[[[[[[{}]]]]]]]]]").getString("code", null));
		assertEquals("INVALID_REQUEST", invoke("home", create.set("expectedDocumentVersion", 1.5)).getString("code", null));
		assertEquals(0, matches.rows.size());
	}

	@Test
	void occupiedSeatWithNewRequestCannotAdvanceOrReplaceTeam() {
		String id = matchId(accepted("home", create(homeTeam, "away"))); accepted("away", join(id, awayTeam));
		String before = matches.rows.get(id).json;
		assertEquals("SEAT_OCCUPIED", invoke("away", join(id, awayTeam).set("expectedRevision", 2)).getString("code", null));
		assertEquals(before, matches.rows.get(id).json);
	}

	@Test
	void persistenceFailuresAreAtomicAndUnknownCommitCanReconcile() {
		matches.failure = true;
		assertEquals("PERSISTENCE_FAILED", invoke("home", create(homeTeam, "away")).getString("code", null));
		assertEquals(0, matches.rows.size()); matches.failure = false;
		JsonObject create = create(homeTeam, "away"); matches.unknown = true;
		JsonObject response = invoke("home", create);
		assertEquals("MATCH_OUTCOME_UNKNOWN", response.getString("code", null)); assertTrue(response.get("document").isNull());
		String id = response.getString("recoveryMatchId", null); matches.unknown = false;
		assertEquals(id, matchId(accepted("home", create)));
		JsonObject join = join(id, awayTeam); matches.unknown = true;
		assertEquals("MATCH_OUTCOME_UNKNOWN", invoke("away", join).getString("code", null)); matches.unknown = false;
		assertTrue(accepted("away", join).getBoolean("duplicate", false)); assertEquals(2, matches.rows.get(id).documentVersion);
	}

	@Test
	void eitherPersistedMemberCanActivateOnceWithDurableRetriesAndStaleProtection() {
		String id = matchId(accepted("away", create(awayTeam, "home")));
		accepted("home", join(id, homeTeam));
		JsonObject activate = activate(id);
		JsonObject activated = accepted("home", activate);
		assertEquals("ACTIVATED", activated.get("document").asObject().getString("lifecycle", null));
		assertEquals(3, matches.rows.get(id).documentVersion);
		assertTrue(accepted("home", activate).getBoolean("duplicate", false));
		assertEquals("REQUEST_ID_REUSED", invoke("home", activate.set("expectedRevision", 3)).getString("code", null));
		assertEquals("ALREADY_ACTIVATED", invoke("away", activate(id)).getString("code", null));

		String staleId = matchId(accepted("home", create(homeTeam, "away")));
		accepted("away", join(staleId, awayTeam));
		assertEquals("STALE_REVISION", invoke("home", activate(staleId).set("expectedRevision", 1)).getString("code", null));
	}

	@Test
	void unknownActivationCommitReconcilesAsDuplicateWithoutASecondTransition() {
		String id = matchId(accepted("home", create(homeTeam, "away")));
		accepted("away", join(id, awayTeam));
		JsonObject activate = activate(id); matches.unknown = true;
		assertEquals("MATCH_OUTCOME_UNKNOWN", invoke("away", activate).getString("code", null));
		matches.unknown = false;
		JsonObject retry = accepted("away", activate);
		assertTrue(retry.getBoolean("duplicate", false));
		assertEquals(3, matches.rows.get(id).documentVersion);
	}

	@Test
	void completionPersistsAtomicallyAndExactRetryIsIdempotent() throws Exception {
		String id = matchId(accepted("home", create(homeTeam, "away")));
		accepted("away", join(id, awayTeam)); accepted("home", activate(id));
		CompletedMatch completed = completed(id, 2, 1);
		service.complete("home", id, completed);
		assertEquals(4, matches.rows.get(id).documentVersion);
		assertEquals(completed, service.load("away", id).document.completion);
		service.complete("away", id, new CompletedMatch(completed.json()));
		assertEquals("COMPLETION_CONFLICT", assertThrows(MatchService.Failure.class, () -> service.complete("home", id, completed(id, 3, 1))).code);
		assertEquals(null, json.publicDocument(service.load("home", id).document).get("completion"));
	}

	@Test
	void completionTextEncodingMatchesTheExistingFormatAndStillRejectsTamperedReplay() throws Exception {
		String id = matchId(accepted("home", create(homeTeam, "away")));
		accepted("away", join(id, awayTeam)); accepted("home", activate(id));
		MatchDocument activated = service.load("home", id).document;
		MatchDocument terminal = activated.completed(completed(id, 2, 1));
		assertEquals(json.encode(terminal).toString(), json.encodeText(terminal));
		assertEquals(terminal.completion, json.decodeAuthorized("home", json.encodeText(terminal), 4).completion);
		JsonObject corrupted = json.encode(terminal);
		corrupted.get("completion").asObject().get("events").asArray().get(0).asObject().set("kind", "TURN");
		assertEquals("REPLAY_UNSUPPORTED", assertThrows(MatchService.Failure.class,
			() -> json.decodeAuthorized("home", corrupted.toString(), 4)).code);
		assertEquals("NOT_FOUND", assertThrows(MatchService.Failure.class,
			() -> json.decodeAuthorized("stranger", corrupted.toString(), 4)).code);
		corrupted.get("completion").asObject().get("events").asArray().get(0).asObject().set("kind", "START");
		corrupted.set("documentVersion", 3);
		assertEquals("SNAPSHOT_UNSUPPORTED", assertThrows(MatchService.Failure.class,
			() -> json.decodeAuthorized("home", corrupted.toString(), 4)).code);
	}

	/** Used by the fixed-heap child process so the live history remains resident during persistence. */
	void completeRetainedHistory() throws Exception {
		BogrukEngineFixture fixture = new BogrukEngineFixture("human", "orc", 42);
		String id = fixture.document.matchId;
		matches.rows.put(id, new MatchRepository.Record(id, 3, json.encode(fixture.document).toString()));
		CompletedMatch completed = persistRetainedHistory(fixture.document);
		assertEquals(completed, service.load("away", id).document.completion);
		service.complete("away", id, completed);
		assertEquals(4, matches.rows.get(id).documentVersion);
		MatchDocument restored = service.load("home", id).document;
		assertTrue(restored.completion.validatedFor(json.completionScope(restored)));
		assertEquals(42, restored.computer.seed);
	}

	private CompletedMatch persistRetainedHistory(MatchDocument document) throws Exception {
		String id = document.matchId;
		int count = 3500;
		JsonArray events = new JsonArray();
		MatchTranscript transcript = new MatchTranscript();
		for (int revision = 0; revision < count; revision++) {
			JsonObject state = state(id, revision, 0, 2).set("phase", revision == count - 1 ? "FULL_TIME" : "PLAY");
			JsonArray players = state.get("players").asArray();
			for (int player = 0; player < 22; player++) {
				players.add(new JsonObject().add("id", "player-" + player).add("name", "Recorded player " + player)
					.add("slot", player % 11 + 1).add("role", player < 11 ? "home" : "away").add("state", "standing")
					.add("x", (revision + player) % 26).add("y", player % 15));
			}
			String kind = revision == 0 ? "START" : revision == count - 1 ? "FULL_TIME" : "ACTION";
			events.add(new JsonObject().add("revision", revision).add("kind", kind).add("state", state));
			transcript.append(revision, kind, revision == 0 ? "system" : "home", revision,
				revision == 0 ? JsonValue.NULL : new JsonObject().add("kind", "move"), new JsonArray(), state, 0);
		}
		JsonObject artifact = new JsonObject().add("formatVersion", 2).add("engineVersion", CompletedMatch.ENGINE_VERSION).add("ruleset", "BB2025")
			.add("catalogVersion", RosterCatalog.VERSION).add("presetId", RosterCatalog.PRESET).add("presetVersion", RosterCatalog.VERSION)
			.add("matchId", id).add("homeScore", 0).add("awayScore", 2).add("finalRevision", count - 1).add("events", events).add("transcript", transcript.json());
		CompletedMatch completed = new CompletedMatch(artifact, document);
		assertTrue(completed.json().length() > 15 * 1024 * 1024);
		service.complete("home", id, completed);
		assertEquals(count, events.size());
		assertEquals(count, transcript.size());
		return completed;
	}

	@Test void completionValidationIsBoundToFrozenPreparationAndRejectsDuplicateFields() throws Exception {
		String id = matchId(accepted("home", create(homeTeam, "away")));
		accepted("away", join(id, awayTeam)); accepted("home", activate(id));
		MatchDocument document = service.load("home", id).document;
		JsonObject artifact = JsonObject.readFrom(completed(id, 2, 1).json());
		CompletedMatch completed = new CompletedMatch(artifact, document);
		assertTrue(completed.validatedFor(json.completionScope(document)));
		assertFalse(completed.validatedFor(json.completionScope(document.withComputer(new ComputerCoach(ComputerOpponentService.BOGRUK_ID, "bogruk-v1", 42)))));
		MatchDocument changed = new MatchDocument(id, 3, "away", MatchDocument.Lifecycle.ACTIVATED,
			new MatchDocument.Member("home", "home", document.home.team.copyForMatch(document.home.team.sourceTeamId, "home", "Changed")), document.away, document.requests);
		assertFalse(completed.validatedFor(json.completionScope(changed)));
		artifact.get("events").asArray().get(0).asObject().get("state").asObject().add("weather", "NICE");
		assertEquals("REPLAY_UNSUPPORTED", assertThrows(MatchService.Failure.class, () -> new CompletedMatch(artifact, document)).code);
		assertEquals("REPLAY_UNSUPPORTED", assertThrows(MatchService.Failure.class,
			() -> service.complete("home", id, new CompletedMatch(artifact.toString()))).code);
		assertEquals(3, matches.rows.get(id).documentVersion);
	}

	@Test void completionEmbeddingRetainsThePersistedDepthLimit() throws Exception {
		String id = matchId(accepted("home", create(homeTeam, "away")));
		accepted("away", join(id, awayTeam)); accepted("home", activate(id));
		MatchDocument document = service.load("home", id).document;
		for (int depth : new int[] { 10, 11 }) {
			JsonObject artifact = JsonObject.readFrom(completed(id, 0, 2).json()).set("formatVersion", 2).set("finalRevision", 1);
			JsonObject start = state(id, 0, 0, 2).set("phase", "PLAY"), end = state(id, 1, 0, 2);
			artifact.set("events", new JsonArray().add(new JsonObject().add("revision", 0).add("kind", "START").add("state", start))
				.add(new JsonObject().add("revision", 1).add("kind", "FULL_TIME").add("state", end)));
			JsonValue nested = JsonValue.NULL;
			for (int index = 0; index < depth; index++) nested = new JsonArray().add(nested);
			MatchTranscript transcript = new MatchTranscript();
			transcript.append(0, "START", "system", 0, JsonValue.NULL, new JsonArray(), start, 0);
			transcript.append(1, "FULL_TIME", "home", 1, new JsonObject().add("nested", nested), new JsonArray(), end, 0);
			artifact.add("transcript", transcript.json());
			MatchDocument terminal = document.completed(new CompletedMatch(artifact, document));
			if (depth == 10) assertEquals(terminal.completion, json.decode(json.storageText(terminal), 4).completion);
			else assertEquals("SNAPSHOT_UNSUPPORTED", assertThrows(MatchService.Failure.class, () -> json.storageText(terminal)).code);
		}
	}

	@Test
	void completionRequiresAValidTerminalReplay() throws Exception {
		String id = matchId(accepted("home", create(homeTeam, "away")));
		assertEquals("MATCH_NOT_ACTIVE", assertThrows(MatchService.Failure.class, () -> service.complete("home", id, completed(id, 0, 0))).code);
		accepted("away", join(id, awayTeam)); accepted("home", activate(id));
		JsonObject invalid = JsonObject.readFrom(completed(id, 0, 0).json()); invalid.get("events").asArray().get(0).asObject().set("kind", "TURN");
		assertEquals("REPLAY_UNSUPPORTED", assertThrows(MatchService.Failure.class, () -> service.complete("home", id, new CompletedMatch(invalid.toString()))).code);
	}
	@Test
	void versionFourReplayAcceptsPublicMatchFactsAndRejectsTampering() throws Exception {
		String id = matchId(accepted("home", create(homeTeam, "away")));
		accepted("away", join(id, awayTeam)); accepted("home", activate(id));
		MatchDocument document = service.load("home", id).document;
		JsonObject artifact = JsonObject.readFrom(completed(id, 0, 0).json());
		JsonObject state = artifact.get("events").asArray().get(0).asObject().get("state").asObject();
		state.add("projectionVersion", 4).add("homeTeamName", "Home").add("awayTeamName", "Away")
			.add("homeResources", new JsonObject().add("apothecaries", 0).add("assistantCoaches", 0).add("cheerleaders", 0))
			.add("awayResources", new JsonObject().add("apothecaries", 0).add("assistantCoaches", 0).add("cheerleaders", 0));
		json.validateCompletion(new CompletedMatch(artifact.toString()), document);
		state.get("homeResources").asObject().add("bribes", 2);
		state.get("awayResources").asObject().add("bribes", 1);
		json.validateCompletion(new CompletedMatch(artifact.toString()), document);
		state.get("homeResources").asObject().set("bribes", -1);
		assertEquals("REPLAY_UNSUPPORTED", assertThrows(MatchService.Failure.class,
			() -> json.validateCompletion(new CompletedMatch(artifact.toString()), document)).code);
		state.get("homeResources").asObject().set("bribes", 2);
		state.add("homeTeamArt", new MatchTeamArt().project(document.home.team))
            .add("awayTeamArt", new MatchTeamArt().project(document.away.team));
        json.validateCompletion(new CompletedMatch(artifact.toString()), document);
        state.get("homeTeamArt").asObject().set("league", "Badlands Brawl");
        assertEquals("REPLAY_UNSUPPORTED", assertThrows(MatchService.Failure.class,
            () -> json.validateCompletion(new CompletedMatch(artifact.toString()), document)).code);
        state.set("homeTeamArt", new MatchTeamArt().project(document.home.team));
        state.remove("awayTeamArt");
        assertEquals("REPLAY_UNSUPPORTED", assertThrows(MatchService.Failure.class,
            () -> json.validateCompletion(new CompletedMatch(artifact.toString()), document)).code);
        state.add("awayTeamArt", new MatchTeamArt().project(document.away.team));
        state.set("homeTeamName", "Imposter");
		assertEquals("REPLAY_UNSUPPORTED", assertThrows(MatchService.Failure.class,
			() -> json.validateCompletion(new CompletedMatch(artifact.toString()), document)).code);
		state.set("homeTeamName", "Home").get("homeResources").asObject().add("privateGold", 1);
		assertEquals("REPLAY_UNSUPPORTED", assertThrows(MatchService.Failure.class,
			() -> json.validateCompletion(new CompletedMatch(artifact.toString()), document)).code);
	}
	@Test
	void versionFourReplayAcceptsBoundedOptionalPlayerDetailsOnly() throws Exception {
		String id = matchId(accepted("home", create(homeTeam, "away")));
		accepted("away", join(id, awayTeam)); accepted("home", activate(id));
		MatchDocument document = service.load("home", id).document;
		JsonObject artifact = JsonObject.readFrom(completed(id, 0, 0).json());
		JsonObject state = artifact.get("events").asArray().get(0).asObject().get("state").asObject();
		state.add("projectionVersion", 4).add("homeTeamName", "Home").add("awayTeamName", "Away")
			.add("homeResources", new JsonObject().add("apothecaries", 0).add("assistantCoaches", 0).add("cheerleaders", 0))
			.add("awayResources", new JsonObject().add("apothecaries", 0).add("assistantCoaches", 0).add("cheerleaders", 0));
		JsonObject player = JsonObject.readFrom("{\"id\":\"home1\",\"name\":\"Player\",\"slot\":1,\"art\":null,\"role\":\"home\",\"state\":\"is standing\",\"x\":7,\"y\":7,\"number\":1,\"position\":\"Lineman\",\"ma\":6,\"st\":3,\"ag\":3,\"pa\":5,\"av\":8,\"skills\":[],\"offPitch\":\"pitch\"}");
		state.get("players").asArray().add(player);
		json.validateCompletion(new CompletedMatch(artifact.toString()), document);
		state.set("ball", new JsonObject().add("x", 7).add("y", 7));
		JsonObject ballState = new JsonObject().add("version", 1).add("carrierPlayerId", "home1").add("inPlay", true).add("moving", false);
		state.add("ballState", ballState);
		json.validateCompletion(new CompletedMatch(artifact.toString()), document);
		for (String flag : new String[] { "inPlay", "moving" }) {
			ballState.set(flag, "moving".equals(flag));
			assertEquals("REPLAY_UNSUPPORTED", assertThrows(MatchService.Failure.class,
				() -> json.validateCompletion(new CompletedMatch(artifact.toString()), document)).code);
			ballState.set(flag, "inPlay".equals(flag));
		}
		ballState.set("carrierPlayerId", "missing");
		assertEquals("REPLAY_UNSUPPORTED", assertThrows(MatchService.Failure.class,
			() -> json.validateCompletion(new CompletedMatch(artifact.toString()), document)).code);
		ballState.set("carrierPlayerId", "home1");
		player.add("status", "Standing");
		json.validateCompletion(new CompletedMatch(artifact.toString()), document);
		player.add("positionRace", "Human").add("positionRole", "Lineman");
		json.validateCompletion(new CompletedMatch(artifact.toString()), document);
		player.remove("positionRole");
		assertEquals("REPLAY_UNSUPPORTED", assertThrows(MatchService.Failure.class,
			() -> json.validateCompletion(new CompletedMatch(artifact.toString()), document)).code);
		player.add("positionRole", "Lineman").set("status", "");
		assertEquals("REPLAY_UNSUPPORTED", assertThrows(MatchService.Failure.class,
			() -> json.validateCompletion(new CompletedMatch(artifact.toString()), document)).code);
		player.set("status", "Standing").add("privateGold", 1);
		assertEquals("REPLAY_UNSUPPORTED", assertThrows(MatchService.Failure.class,
			() -> json.validateCompletion(new CompletedMatch(artifact.toString()), document)).code);
		player.remove("privateGold"); state.add("clock", new JsonObject());
		assertEquals("REPLAY_UNSUPPORTED", assertThrows(MatchService.Failure.class,
			() -> json.validateCompletion(new CompletedMatch(artifact.toString()), document)).code);
	}

	@Test
	void resultEndpointLimitsReadsToMembersAndReturnsOnlyRequestedReplayEvent() throws Exception {
		String id = matchId(accepted("home", create(homeTeam, "away")));
		MatchResultJson endpoint = new MatchResultJson();
		JsonObject load = new JsonObject().add("version", 1).add("type", "matchResult").add("requestId", "result").add("operation", "load").add("matchId", id);
		assertEquals("NOT_COMPLETED", endpoint.handle(service, "home", load).getString("code", null));
		accepted("away", join(id, awayTeam)); accepted("home", activate(id)); service.complete("home", id, completed(id, 1, 0));
		JsonObject result = endpoint.handle(service, "away", load);
		assertEquals("ACCEPTED", result.getString("code", null)); assertEquals(1, result.get("result").asObject().getInt("eventCount", -1)); assertTrue(result.get("event").isNull());
		JsonObject replay = JsonObject.readFrom(load.toString()).set("operation", "replay").add("index", 0);
		assertEquals("FULL_TIME", endpoint.handle(service, "home", replay).get("event").asObject().getString("kind", null));
		assertEquals("INVALID_REQUEST", endpoint.handle(service, "home", JsonObject.readFrom(replay.toString()).add("extra", true)).getString("code", null));
		assertEquals("INVALID_REQUEST", endpoint.handle(service, "home", replay.set("index", 1)).getString("code", null));
		assertEquals("AUTHENTICATION_REQUIRED", endpoint.handle(service, null, load).getString("code", null));
		assertEquals("AUTHENTICATION_REQUIRED", endpoint.handle(service, "intruder", load).getString("code", null));
	}

	@Test
	void completedHistoryPreservesResultReplayLogAndChatRepliesAcrossArtifactFormats() throws Exception {
		int finalRevision = 6;
		for (int format = 1; format <= 3; format++) {
			String id = matchId(accepted("home", create(homeTeam, "away").set("requestId", "history-" + format)));
			accepted("away", join(id, awayTeam));
			accepted("home", activate(id));
			JsonObject artifact = JsonObject.readFrom(completed(id, 2, 1).json()).set("formatVersion", format).set("finalRevision", finalRevision);
			JsonArray events = new JsonArray();
			MatchTranscript transcript = new MatchTranscript();
			for (int revision = 0; revision <= finalRevision; revision++) {
				boolean terminal = revision == finalRevision;
				String kind = revision == 0 ? "START" : terminal ? "FULL_TIME" : "ACTION";
				String actor = switch (revision) {
					case 0, 6 -> "system";
					case 3, 5 -> "away";
					default -> "home";
				};
				JsonObject board = state(id, revision, 2, 1);
				if (revision > 0 && !terminal) {
					board.set("phase", "PLAY").set("half", revision < 4 ? 1 : 2).set("actor", actor);
					board.set("homeTurn", "home".equals(actor) ? 1 : 2).set("awayTurn", 1);
				}
				JsonValue decision = revision == 0 ? JsonValue.NULL : terminal
					? new JsonObject().add("operation", "sizeLimit").add("reason", MatchStopReason.MATCH_SIZE_LIMIT.name())
					: new JsonObject().add("operation", "move");
				events.add(new JsonObject().add("revision", revision).add("kind", kind).add("state", board));
				transcript.append(revision, kind, actor, 100 + revision, decision, new JsonArray(), board, 0);
			}
			artifact.set("events", events);
			if (format >= 2) artifact.add("transcript", transcript.json());
			MatchChat chat = new MatchChat();
			chat.append(id, "spectator", "message", "Good game", finalRevision, 107);
			if (format == 3) artifact.add("chat", chat.json());
			CompletedMatch completion = new CompletedMatch(artifact);
			service.complete("home", id, completion);
			MatchRepository.Record stored = matches.rows.get(id);

			JsonObject metadata = JsonObject.readFrom(completion.json());
			JsonArray storedEvents = metadata.get("events").asArray();
			metadata.remove("events");
			metadata.remove("transcript");
			metadata.remove("chat");
			metadata.add("eventCount", finalRevision + 1);
			MatchResultJson endpoint = new MatchResultJson();
			JsonObject request = new JsonObject().add("version", 1).add("type", "matchResult").add("requestId", "history")
				.add("matchId", id).add("operation", "load");
			JsonObject result = endpoint.handle(service, "away", request);
			assertEquals("ACCEPTED", result.getString("code", null));
			assertEquals(metadata, result.get("result"));
			assertEquals(JsonValue.NULL, result.get("event"));
			JsonObject navigation = endpoint.handle(service, "home", new JsonObject(request).add("includeHistory", true));
			assertEquals(metadata, navigation.get("result"));
			if (format == 1) assertNull(navigation.get("history"));
			else {
				JsonObject index = navigation.get("history").asObject();
				assertEquals(3, index.size());
				assertEquals(List.of(1, 3, 4, 5), StreamSupport.stream(index.get("turns").asArray().spliterator(), false)
					.map(value -> value.asObject().getInt("revision", -1)).toList());
			}
			request.set("operation", "replay").add("index", 0);
			PublicMatchView projection = new PublicMatchView();
			for (int index = 0; index <= finalRevision; index++) {
				JsonObject replay = endpoint.handle(service, "home", request.set("index", index));
				assertEquals(metadata, replay.get("result"));
				JsonObject storedEvent = storedEvents.get(index).asObject();
				JsonObject event = replay.get("event").asObject();
				assertEquals(index, event.getInt("revision", -1));
				assertEquals(storedEvent.get("kind"), event.get("kind"));
				assertEquals(projection.recorded(storedEvent.get("state").asObject(), "home"), event.get("state"));
			}

			MatchHistory history = service.resultHistory("away", id);
			JsonObject expectedFinal = storedEvents.get(finalRevision).asObject().get("state").asObject();
			assertEquals(expectedFinal, history.finalState());
			history.finalState().get("players").asArray().add(new JsonObject());
			assertEquals(expectedFinal, history.finalState());
			assertEquals(new MatchHistory.Keyframe(1, storedEvents.get(1).asObject().get("state").asObject()),
				history.keyframeAtOrBefore(1));
			assertThrows(IllegalArgumentException.class, () -> history.keyframeAtOrBefore(finalRevision + 1));
			assertEquals(format == 1 ? OptionalLong.empty() : OptionalLong.of(106), history.completedAt());
			assertEquals(format == 1 ? List.of() : List.of(
				new MatchHistory.TurnIndexEntry(1, new MatchHistory.Turn(1, "home", 1)),
				new MatchHistory.TurnIndexEntry(3, new MatchHistory.Turn(1, "away", 1)),
				new MatchHistory.TurnIndexEntry(4, new MatchHistory.Turn(2, "home", 1)),
				new MatchHistory.TurnIndexEntry(5, new MatchHistory.Turn(2, "away", 1))), history.turnIndex());

			SetupApplication setup = new SetupApplication(null, service);
			JsonObject load = new JsonObject().add("version", 1).add("type", "setup").add("requestId", "final-state")
				.add("operation", "load").add("matchId", id);
			JsonObject completedReply = setup.handle("away", load);
			assertEquals("ACCEPTED", completedReply.getString("code", null));
			JsonObject completedView = completedReply.get("state").asObject();
			assertEquals("away", completedView.getString("callerRole", null));
			assertEquals(format == 1 ? null : MatchStopReason.MATCH_SIZE_LIMIT.name(), completedView.getString("stopReason", null));
			if (format == 1) {
				assertEquals("REPLAY_UNSUPPORTED", assertThrows(MatchService.Failure.class, () -> setup.transcriptPage(id, 0, 1)).code);
			} else {
				MatchTranscript storedTranscript = new MatchTranscript(JsonObject.readFrom(completion.json()).get("transcript").asObject());
				assertEquals(storedTranscript.page(1, 2), setup.transcriptPage(id, 1, 2));
				assertEquals(storedTranscript.page(finalRevision + 1, 1), setup.transcriptPage(id, finalRevision + 1, 1));
				assertThrows(IllegalArgumentException.class, () -> history.recordPage(0, 9));
			}
			if (format == 3) {
				MatchChat storedChat = new MatchChat(JsonObject.readFrom(completion.json()).get("chat").asObject());
				assertEquals(storedChat.page(0, 1), setup.chatPage(id, 0, 1));
				assertTrue(setup.sendChat(id, id, "spectator", "message", "Good game").duplicate);
				assertEquals("REQUEST_ID_REUSED",
					assertThrows(MatchService.Failure.class, () -> setup.sendChat(id, id, "spectator", "message", "Changed")).code);
				assertEquals("MATCH_COMPLETED",
					assertThrows(MatchService.Failure.class, () -> setup.sendChat(id, id, "spectator", "missing", "Good game")).code);
			} else {
				assertEquals("CHAT_UNAVAILABLE", assertThrows(MatchService.Failure.class, () -> setup.chatPage(id, 0, 1)).code);
			}
			assertEquals(stored.json, matches.rows.get(id).json);

			// Even a replay of revision zero validates both copies of the terminal board.
			JsonObject corrupt = json.encode(service.load("home", id).document);
			JsonObject terminal = corrupt.get("completion").asObject().get("events").asArray().get(finalRevision).asObject()
				.get("state").asObject();
			terminal.set(format == 1 ? "homeScore" : "drive", 3);
			matches.rows.put(id, new MatchRepository.Record(id, 4, corrupt.toString()));
			assertEquals("REPLAY_UNSUPPORTED", endpoint.handle(service, "home", request.set("index", 0)).getString("code", null));
		}
	}

	@Test
	void unknownCompletionCommitReconcilesWithoutASecondTransition() throws Exception {
		String id = matchId(accepted("home", create(homeTeam, "away")));
		accepted("away", join(id, awayTeam)); accepted("home", activate(id));
		CompletedMatch completed = completed(id, 0, 0); matches.unknown = true;
		assertThrows(MatchService.OutcomeUnknown.class, () -> service.complete("home", id, completed));
		matches.unknown = false; service.complete("away", id, completed);
		assertEquals(4, matches.rows.get(id).documentVersion); assertEquals(completed, service.load("home", id).document.completion);
	}

	@Test
	void unsupportedPersistedFactsRemainUnchangedAndPrivateClaimsNeverProject() {
		String id = matchId(accepted("home", create(homeTeam, "away")));
		JsonObject publicRecord = accepted("home", load(id)).get("document").asObject();
		assertEquals(null, publicRecord.get("requests")); assertEquals(null, publicRecord.get("homeOwner"));
		assertEquals(null, publicRecord.get("home").asObject().get("resolvedCatalog"));
		MatchRepository.Record original = matches.rows.get(id);
		for (String corruption : new String[] { "format", "missing", "parameter", "catalog" }) {
			JsonObject stored = JsonObject.readFrom(original.json);
			if ("format".equals(corruption)) stored.set("formatVersion", 2);
			if ("missing".equals(corruption)) stored.get("home").asObject().get("roster").asObject().remove("resources");
			if ("parameter".equals(corruption)) stored.get("home").asObject().get("roster").asObject().get("players").asArray().get(0).asObject().get("position").asObject().get("parameters").asObject().add("unknown", 8);
			if ("catalog".equals(corruption)) stored.get("home").asObject().set("catalogVersion", "newer");
			matches.rows.put(id, new MatchRepository.Record(id, 1, stored.toString()));
			assertEquals("SNAPSHOT_UNSUPPORTED", invoke("home", load(id)).getString("code", null));
			assertEquals(stored.toString(), matches.rows.get(id).json);
		}
	}

	@Test
	void corruptFrozenCostsSkillsAndCaptainCannotBeReinterpretedAsAccepted() {
		String id = matchId(accepted("home", create(homeTeam, "away")));
		MatchRepository.Record original = matches.rows.get(id);
		for (String corruption : new String[] { "total", "points", "position-limit", "category", "captain", "base-duplicate", "secondary", "elite", "skill-metadata" }) {
			JsonObject stored = JsonObject.readFrom(original.json), home = stored.get("home").asObject();
			JsonObject roster = home.get("roster").asObject(), validation = home.get("validation").asObject();
			com.eclipsesource.json.JsonArray players = roster.get("players").asArray();
			if ("total".equals(corruption)) validation.set("total", 1);
			if ("points".equals(corruption)) validation.set("skillPoints", 1);
			if ("position-limit".equals(corruption)) {
				home.get("resolvedCatalog").asObject().get("positions").asArray().get(0).asObject().set("maximum", 10);
				for (com.eclipsesource.json.JsonValue player : players) player.asObject().get("position").asObject().set("maximum", 10);
			}
			if ("category".equals(corruption)) players.get(1).asObject().get("skillIds").asArray().add("pass");
			if ("captain".equals(corruption)) home.get("resolvedCatalog").asObject().get("positions").asArray().get(0).asObject().set("canCaptain", false);
			if ("base-duplicate".equals(corruption)) players.get(0).asObject().get("skillIds").asArray().add("pro");
			if ("secondary".equals(corruption)) { for (int i = 1; i <= 3; i++) players.get(i).asObject().get("skillIds").asArray().add("dodge"); validation.set("skillPoints", 6); }
			if ("elite".equals(corruption)) { for (int i = 1; i <= 5; i++) players.get(i).asObject().get("skillIds").asArray().add("block"); validation.set("skillPoints", 5); }
			if ("skill-metadata".equals(corruption)) home.get("resolvedCatalog").asObject().get("skills").asArray().get(0).asObject().set("category", "T");
			matches.rows.put(id, new MatchRepository.Record(id, 1, stored.toString()));
			assertEquals("SNAPSHOT_UNSUPPORTED", invoke("home", load(id)).getString("code", null), corruption);
			assertEquals(stored.toString(), matches.rows.get(id).json);
		}
	}

	@Test
	void retiredCatalogAndStaleJoinLeaveWaitingMatchUnchanged() throws Exception {
		String id = matchId(accepted("home", create(homeTeam, "away"))); String original = matches.rows.get(id).json;
		teams.update("away", awayTeam, 1, draft(1));
		assertEquals("STALE_TEAM_REVISION", invoke("away", join(id, awayTeam)).getString("code", null));
		assertEquals("STALE_REVISION", invoke("away", join(id, awayTeam).set("expectedRevision", 2)).getString("code", null));
		service = new MatchService(matches, new SavedTeamService(sources, catalog, "retired"), catalog);
		assertEquals("MIGRATION_REQUIRED", invoke("away", join(id, awayTeam).set("expectedDocumentVersion", 2)).getString("code", null));
		assertEquals(original, matches.rows.get(id).json);
	}

	@Test
	void sourceEditDuringReadCannotSubstituteDifferentRevision() throws Exception {
		SavedTeamRepository.Record acceptedVersion = sources.rows.get(homeTeam);
		teams.update("home", homeTeam, 1, draft(3)); SavedTeamRepository.Record later = sources.rows.get(homeTeam);
		sources.rows.put(homeTeam, acceptedVersion); sources.afterRead = () -> sources.rows.put(homeTeam, later);
		JsonObject created = accepted("home", create(homeTeam, "away"));
		assertEquals(1, created.get("document").asObject().get("home").asObject().getInt("sourceDocumentVersion", 0));
		assertEquals(0, created.get("document").asObject().get("home").asObject().get("roster").asObject().get("resources").asObject().getInt("rerolls", -1));
		assertEquals(2, sources.rows.get(homeTeam).documentVersion);
	}

	private JsonObject accepted(String owner, JsonObject request) { JsonObject response = invoke(owner, request); assertEquals("ACCEPTED", response.getString("code", null)); return response; }
	private JsonObject invoke(String owner, JsonObject request) { return json.handle(service, owner, request.toString()); }
	private String matchId(JsonObject response) { return response.get("document").asObject().getString("matchId", null); }
	private JsonObject create(String team, String invited) { return header("create").add("teamId", team).add("expectedDocumentVersion", 1).add("intendedOpponent", invited); }
	private JsonObject join(String id, String team) { return header("join").add("matchId", id).add("expectedRevision", 1).add("teamId", team).add("expectedDocumentVersion", 1); }
	private JsonObject activate(String id) { return header("activate").add("matchId", id).add("expectedRevision", 2); }
	private JsonObject load(String id) { return header("load").add("matchId", id); }
	private JsonObject header(String operation) { return new JsonObject().add("version", 1).add("type", "preparedMatch").add("requestId", UUID.randomUUID().toString()).add("operation", operation); }
	private CompletedMatch completed(String id, int home, int away) {
		JsonObject state = state(id, 0, home, away);
		JsonObject event = new JsonObject().add("revision", 0).add("kind", "FULL_TIME").add("state", state);
		return new CompletedMatch(new JsonObject().add("formatVersion", 1).add("engineVersion", CompletedMatch.ENGINE_VERSION).add("ruleset", "BB2025")
			.add("catalogVersion", RosterCatalog.VERSION).add("presetId", RosterCatalog.PRESET).add("presetVersion", RosterCatalog.VERSION)
			.add("matchId", id).add("homeScore", home).add("awayScore", away).add("finalRevision", 0).add("events", new com.eclipsesource.json.JsonArray().add(event)).toString());
	}
	private JsonObject state(String id, int revision, int home, int away) { return new JsonObject().add("half", 2).add("drive", 1).add("homeScore", home).add("awayScore", away).add("homeTurn", 0).add("awayTurn", 0).add("actions", new com.eclipsesource.json.JsonArray()).add("turn", 0).add("turnMode", "END_GAME").add("activePlayerId", com.eclipsesource.json.JsonValue.NULL).add("ball", com.eclipsesource.json.JsonValue.NULL).add("matchId", id).add("revision", revision).add("callerRole", "home").add("phase", "FULL_TIME").add("actor", "home").add("prompt", com.eclipsesource.json.JsonValue.NULL).add("players", new com.eclipsesource.json.JsonArray()).add("weather", "NICE").add("homeRerolls", 0).add("awayRerolls", 0); }
	private TeamDraft draft(int rerolls) {
		List<TeamDraft.Player> players = new ArrayList<>();
		for (int slot = 1; slot <= 11; slot++) players.add(new TeamDraft.Player("p" + slot, slot, "lineman", Collections.emptyList()));
		Map<String, Integer> resources = new LinkedHashMap<>(); for (String key : catalog.getResources().keySet()) resources.put(key, 0); resources.put("rerolls", rerolls);
		return new TeamDraft(RosterCatalog.VERSION, "BB2025", "human", RosterCatalog.PRESET, "p1", players, resources);
	}
	private TeamDraft orcDraft() {
		List<TeamDraft.Player> players = new ArrayList<>();
		for (int slot = 1; slot <= 11; slot++) players.add(new TeamDraft.Player("p" + slot, slot,
			slot == 11 ? "troll" : "orc-lineman", Collections.emptyList()));
		Map<String, Integer> resources = new LinkedHashMap<>(); for (String key : catalog.getResources().keySet()) resources.put(key, 0);
		resources.put("rerolls", 2); resources.put("apothecary", 1);
		return new TeamDraft(RosterCatalog.VERSION, "BB2025", "orc", RosterCatalog.PRESET, "p1", players, resources);
	}
	private static final class Teams implements SavedTeamRepository {
		final Map<String, Record> rows = new LinkedHashMap<>(); Runnable afterRead;
		public boolean delete(String owner, String id, int expected) {
			Record record = rows.get(id);
			if (record == null || !owner.equals(record.owner) || record.documentVersion != expected) return false;
			rows.remove(id); return true;
		}
		public Record find(String owner, String id) { Record r = rows.get(id); if (afterRead != null) { Runnable callback = afterRead; afterRead = null; callback.run(); } return r != null && owner.equals(r.owner) ? r : null; }
		public List<Record> list(String owner) { return new ArrayList<>(rows.values()); }
		public void insert(Record record) { rows.put(record.teamId, record); }
		public boolean replace(Record record, int expected) { if (rows.get(record.teamId).documentVersion != expected) return false; rows.put(record.teamId, record); return true; }
	}
	private static final class Matches implements MatchRepository {
		final Map<String, Record> rows = new LinkedHashMap<>(); boolean failure, unknown; int writes;
		public Record find(String id) { return rows.get(id); }
		public void insert(Record record) throws SQLException { write(record); }
		public boolean replace(Record record, int expected) throws SQLException { if (rows.get(record.matchId).documentVersion != expected) return false; write(record); return true; }
		private void write(Record record) throws SQLException { if (failure) throw new SQLException("injected"); rows.put(record.matchId, record); writes++; if (unknown) throw new OutcomeUnknown(record, new SQLException("lost acknowledgement")); }
	}
}
