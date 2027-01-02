package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.engine.RulesSelection;
import com.fumbbl.ffb.server.FantasyFootballServer;
import com.fumbbl.ffb.server.match.command.PreparationCommand;
import com.fumbbl.ffb.server.startup.StartupFixture;
import com.fumbbl.ffb.server.team.Competition;
import com.fumbbl.ffb.server.team.SavedTeamDocument;
import com.fumbbl.ffb.server.team.SavedTeamJson;
import com.fumbbl.ffb.server.team.SavedTeamRepository;
import com.fumbbl.ffb.server.team.SavedTeamService;
import com.fumbbl.ffb.server.team.bb2025.CatalogFixture;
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class MatchServiceTest {
	private RosterCatalog catalog;
	private Teams sources;
	private Matches matches;
	private SavedTeamService<TeamDraft> teams;
	private MatchService service;
	private final MatchJson json = new MatchJson();
	private final MatchServiceFixture fixture = new MatchServiceFixture();
	private String homeTeam, awayTeam;

	@BeforeEach
	void setup() throws Exception {
		catalog = new RosterCatalog(); sources = new Teams(); matches = new Matches();
		teams = new SavedTeamService<>(sources, catalog); service = new MatchService(matches, teams, catalog);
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
	void bothSelectionsAndAPausedChoiceKeepTheOriginalTermsWhileNewMatchesEnforceTheEdit() throws Exception {
		var definition = MatchRulesResolver.Definition.exhibitionV1(RosterCatalog.RULESET);
		var original = new MatchConfiguration(definition, catalog.exhibition());
		var reduced = new MatchConfiguration(definition,
			new Competition(catalog.key(), RosterCatalog.PRESET, 1_000_000, 6, List.of("human")));
		var league = new AtomicReference<>(original);
		var admission = new MatchAdmission(catalog, definition, league::get);
		service = new MatchService(admission, matches, teams);
		var human = teams.create("home", draft(8, 15)).document.teamId;
		var orc = teams.create("away", orcDraft()).document.teamId;
		var request = create(human, "away");
		String id = matchId(accepted("home", request));
		assertEquals(original, service.load("home", id).document.configuration);
		league.set(reduced);
		service = new MatchService(admission, matches, teams);
		assertTrue(accepted("home", request).getBoolean("duplicate", false));
		assertEquals("INCOMPATIBLE_TEAM", invoke("home", create(human, "away")).getString("code", null));
		assertEquals("INCOMPATIBLE_TEAM", invoke("away", create(orc, "home")).getString("code", null));
		assertEquals(1, matches.writes);
		String newer = matchId(accepted("home", create(homeTeam, "away")));
		String waiting = matches.rows.get(newer).json;
		assertEquals("NOT_FOUND", invoke("away", join(newer, homeTeam)).getString("code", null));
		assertEquals("STALE_TEAM_REVISION", invoke("away", join(newer, orc).set("expectedDocumentVersion", 2)).getString("code", null));
		assertEquals("INCOMPATIBLE_TEAM", invoke("away", join(newer, orc)).getString("code", null));
		assertEquals(waiting, matches.rows.get(newer).json);
		accepted("away", join(newer, awayTeam));
		var next = service.activate("away", "startNew", newer, 2).document;
		assertEquals(reduced, next.configuration);
		assertEquals(1_000_000, next.away.team.budget);

		accepted("away", join(id, orc));
		accepted("home", activate(id));
		String frozen = matches.rows.get(id).json;
		assertEquals(2, teams.update("home", human, 1, draft(7, 15)).document.documentVersion);
		teams.update("away", orc, 1, draft(0));
		var active = service.load("away", id).document;
		assertEquals(original, active.configuration);
		assertEquals(1_150_000, active.home.team.total);
		assertEquals("orc", active.away.team.rosterId);
		assertEquals(frozen, matches.rows.get(id).json);
		assertEquals(null, json.publicDocument(active).get("configuration"));

		try (var fixture = new BogrukEngineFixture("Human", "Orc", 103, true, BogrukEngineFixture.Mode.MEASURED)) {
			var first = new SetupSession(fixture.server, active, -2, true, true, EngineComparison.seededDice(103, true));
			var second = new SetupSession(fixture.server, next, -3, true, true, EngineComparison.seededDice(103, true));
			assertNotEquals(first.provenance().configurationId(), second.provenance().configurationId());
			String firstSave = new CompactSessionFixture(fixture.server, active, first).snapshot();
			String secondSave = new CompactSessionFixture(fixture.server, next, second).snapshot();
			league.set(new MatchConfiguration(definition,
				new Competition(catalog.key(), RosterCatalog.PRESET, 900_000, 4, List.of("orc"))));
			assertRestoredChoice(fixture.server, active, first, firstSave);
			assertRestoredChoice(fixture.server, next, second, secondSave);
		}
	}

	private void assertRestoredChoice(FantasyFootballServer server, MatchDocument document, SetupSession live, String saved) {
		var restored = SetupSession.restoreCompactSnapshot(server, saved);
		String snapshot = new CompactSessionFixture(server, document, restored).snapshot();
		var frozen = JsonObject.readFrom(snapshot).get("frozen").asObject();
		assertEquals(document.configuration, MatchConfiguration.decode(frozen.get("configuration").asObject()));
		assertEquals(saved, snapshot);
		for (String role : List.of("home", "away")) {
			var before = live.reply("load", "ACCEPTED", false, role).get("state").asObject();
			var after = restored.reply("load", "ACCEPTED", false, role).get("state").asObject();
			assertEquals(before.get("prompt"), after.get("prompt"));
			assertEquals(role.equals(before.getString("actor", null)), !after.get("prompt").isNull());
		}
	}

	@Test
	void activationRejectsUnavailableCompetitionRosterBeforeWritingCheckpoint() throws Exception {
		String id = matchId(accepted("home", create(homeTeam, "away")));
		accepted("away", join(id, awayTeam));
		var stored = JsonObject.readFrom(matches.rows.get(id).json);
		stored.get("configuration").asObject().get("rosters").asArray().add("retired");
		matches.rows.put(id, new MatchRepository.Record(id, 2, stored.toString()));

		var server = mock(FantasyFootballServer.class);
		new StartupFixture().install(server);
		var checkpoints = new CompactApplicationFixture();
		var application = checkpoints.application(server, service);
		var result = application.activate("home", new PreparationCommand.Activate("start", id, 2));
		assertEquals("RECOVERY_UNSUPPORTED", result.code());
		assertEquals(stored.toString(), matches.rows.get(id).json);
		assertNull(checkpoints.row(id));
	}

	@Test
	void unsupportedSelectionsAndCorruptConfigurationNeverAdvancePreparation() throws Exception {
		var definition = MatchRulesResolver.Definition.exhibitionV1(RosterCatalog.RULESET);
		var wrongMode = new MatchRulesResolver.Definition(new RulesSelection(RosterCatalog.RULESET, 1, "other", 1), definition.settings());
		for (var invalid : List.of(new MatchConfiguration(wrongMode, catalog.exhibition()),
			new MatchConfiguration(definition, new Competition(catalog.key(), RosterCatalog.PRESET, 1_150_001, 8, List.of("human"))),
			new MatchConfiguration(definition, new Competition(catalog.key(), "other", 1_000_000, 8, List.of("human"))),
			new MatchConfiguration(definition, new Competition(catalog.key(), RosterCatalog.PRESET, 1_000_000, 8, List.of("unknown"))))) {
			service = new MatchService(new MatchAdmission(catalog, definition, () -> invalid), matches, teams);
			assertEquals("INCOMPATIBLE_TEAM", invoke("home", create(homeTeam, "away")).getString("code", null));
			assertEquals(0, matches.writes);
		}
		service = new MatchService(matches, teams, catalog);
		String id = matchId(accepted("home", create(homeTeam, "away")));
		String original = matches.rows.get(id).json;
		for (String change : List.of("missing", "version", "catalog", "budget", "mode", "flags", "unknown")) {
			var stored = JsonObject.readFrom(original);
			var config = stored.get("configuration").asObject();
			switch (change) {
				case "missing" -> stored.remove("configuration");
				case "version" -> config.set("version", 2);
				case "catalog" -> config.set("catalog", "retired");
				case "budget" -> config.set("budget", 1_000_000);
				case "mode" -> config.set("mode", "other");
				case "flags" -> config.get("flags").asArray().remove(0);
				default -> config.add("extra", true);
			}
			matches.rows.put(id, new MatchRepository.Record(id, 1, stored.toString()));
			assertNotEquals("ACCEPTED", invoke("away", join(id, awayTeam)).getString("code", null), change);
			assertEquals(1, matches.writes);
		}
	}

	@Test
	void sourceEditAndImportCannotChangeEitherFrozenRoster() throws Exception {
		String id = matchId(accepted("home", create(homeTeam, "away")));
		accepted("away", join(id, awayTeam)); String before = matches.rows.get(id).json;
		teams.update("home", homeTeam, 1, draft(2));
		SavedTeamDocument<TeamDraft> imported = teams.load("away", awayTeam).document;
		teams.importDocument("away", new SavedTeamJson<>(catalog).encode(imported).toString());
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
			// Earlier Human envelopes predate explicit match configurations.
			stored.set("formatVersion", 1).remove("configuration");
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

	@Test void completedPreparationChecksItsSealAndKeepsItPrivate() throws Exception {
		String id = matchId(accepted("home", create(homeTeam, "away")));
		accepted("away", join(id, awayTeam));
		accepted("home", activate(id));
		MatchDocument activated = service.load("home", id).document;
		JsonObject seal = CompactApplicationFixture.sealHeader(activated).add("matchId", id).add("finalRevision", 50_000)
			.add("recordCount", 50_001).add("digest", "a".repeat(64)).add("completedAt", 1234).add("homeScore", 2).add("awayScore", 1);
		MatchDocument terminal = activated.completed(new CompletedMatch(seal, activated));
		String text = json.storageText(terminal);
		assertEquals(json.encode(terminal).toString(), text);
		for (String role : List.of("home", "away"))
			assertEquals(seal.toString(), json.decodeAuthorized(role, text, 4).completion.json());
		assertEquals(null, json.publicDocument(terminal).get("completion"));
		assertEquals("NOT_FOUND", assertThrows(MatchService.Failure.class, () -> json.decodeAuthorized("foreign", text, 4)).code);
		assertEquals(5, seal.getInt("formatVersion", -1));
		assertEquals(6, json.encode(terminal).getInt("formatVersion", -1));
		assertEquals("RECOVERY_UNSUPPORTED", assertThrows(MatchService.Failure.class,
			() -> new CompletedMatch(new JsonObject(seal).set("formatVersion", 4), activated)).code);
		for (JsonObject invalid : List.of(new JsonObject(seal).set("recordCount", 2),
			new JsonObject(seal).remove("engineVersion"), new JsonObject(seal).set("writerBuild", ""),
			new JsonObject(seal).remove("mode"), new JsonObject(seal).set("rulesetId", "unknown"),
			new JsonObject(seal).set("configurationId", "invalid"),
			new JsonObject(seal).set("digest", "invalid"), new JsonObject(seal).set("matchId", UUID.randomUUID().toString()),
			new JsonObject(seal).set("awayScore", -1), new JsonObject(seal).add("events", new JsonArray()))) {
			assertThrows(MatchService.Failure.class, () -> new CompletedMatch(invalid, activated));
		}
		assertEquals("RECOVERY_UNSUPPORTED", assertThrows(MatchService.Failure.class,
			() -> new CompletedMatch(new JsonObject(seal).set("formatVersion", 3), activated)).code);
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
			if ("format".equals(corruption)) stored.set("formatVersion", 99);
			if ("missing".equals(corruption)) stored.get("home").asObject().get("roster").asObject().remove("resources");
			if ("parameter".equals(corruption)) stored.get("home").asObject().get("roster").asObject().get("players").asArray().get(0).asObject().get("position").asObject().get("parameters").asObject().add("unknown", 8);
			if ("catalog".equals(corruption)) stored.get("home").asObject().set("catalogVersion", "newer");
			matches.rows.put(id, new MatchRepository.Record(id, 1, stored.toString()));
			assertEquals("format".equals(corruption) || "catalog".equals(corruption) ? "SNAPSHOT_UNSUPPORTED" : "RECOVERY_CORRUPT",
				invoke("home", load(id)).getString("code", null), corruption);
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
			assertEquals("RECOVERY_CORRUPT", invoke("home", load(id)).getString("code", null), corruption);
			assertEquals(stored.toString(), matches.rows.get(id).json);
		}
	}

	@Test
	void retiredCatalogAndStaleJoinLeaveWaitingMatchUnchanged() throws Exception {
		String id = matchId(accepted("home", create(homeTeam, "away"))); String original = matches.rows.get(id).json;
		teams.update("away", awayTeam, 1, draft(1));
		assertEquals("STALE_TEAM_REVISION", invoke("away", join(id, awayTeam)).getString("code", null));
		assertEquals("STALE_REVISION", invoke("away", join(id, awayTeam).set("expectedRevision", 2)).getString("code", null));
		var fixture = new CatalogFixture();
		service = new MatchService(matches, new SavedTeamService<>(sources, fixture.selecting(fixture.revised)), fixture.revised);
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
	private JsonObject invoke(String owner, JsonObject request) { return fixture.invoke(service, owner, request); }
	private String matchId(JsonObject response) { return response.get("document").asObject().getString("matchId", null); }
	private JsonObject create(String team, String invited) { return header("create").add("teamId", team).add("expectedDocumentVersion", 1).add("intendedOpponent", invited); }
	private JsonObject join(String id, String team) { return header("join").add("matchId", id).add("expectedRevision", 1).add("teamId", team).add("expectedDocumentVersion", 1); }
	private JsonObject activate(String id) { return header("activate").add("matchId", id).add("expectedRevision", 2); }
	private JsonObject load(String id) { return header("load").add("matchId", id); }
	private JsonObject header(String operation) { return new JsonObject().add("requestId", UUID.randomUUID().toString()).add("operation", operation); }
	private TeamDraft draft(int rerolls) { return draft(rerolls, 11); }
	private TeamDraft draft(int rerolls, int size) {
		List<TeamDraft.Player> players = new ArrayList<>();
		for (int slot = 1; slot <= size; slot++) players.add(new TeamDraft.Player("p" + slot, slot, "lineman", Collections.emptyList()));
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
