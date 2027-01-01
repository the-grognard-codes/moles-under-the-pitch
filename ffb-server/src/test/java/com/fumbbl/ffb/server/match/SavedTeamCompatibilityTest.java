package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.local.BrowserSavedTeamJson;
import com.fumbbl.ffb.server.local.BrowserTeamJson;
import com.fumbbl.ffb.server.team.SavedTeamJson;
import com.fumbbl.ffb.server.team.SavedTeamRepository;
import com.fumbbl.ffb.server.team.SavedTeamService;
import com.fumbbl.ffb.server.team.TeamCatalogs;
import com.fumbbl.ffb.server.team.TeamColors;
import com.fumbbl.ffb.server.team.bb2025.CatalogFixture;
import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;
import com.fumbbl.ffb.server.team.bb2025.TeamDraft;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.eclipsesource.json.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockConstruction;

/** The rows come from the unmodified writer, never from the codec under test. */
class SavedTeamCompatibilityTest {
	static final String ACCOUNT = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
	private static final String OTHER = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
	private static final String CATALOG = "bb2025-exhibition-2026-09-25.1";
	private final RosterCatalog catalog = new RosterCatalog();
	private final SavedTeamJson<TeamDraft> codec = new SavedTeamJson<>(catalog);

	static String fixture(String name) throws IOException {
		try (var stream = SavedTeamCompatibilityTest.class.getResourceAsStream("/team-827/" + name + ".json")) {
			if (stream == null) throw new IOException("Missing fixture " + name);
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	static SavedTeamRepository.Record row(int index) throws IOException {
		String owner = index == 0 ? "home" : index == 1 ? "away" : ACCOUNT;
		String name = index < 2 ? "format-1-" + owner : "format-" + index;
		return new SavedTeamRepository.Record("00000000-0000-4000-8000-00000000000" + index, owner, 7, CATALOG, fixture(name));
	}

	@Test
	void exactCatalogPricesDraftAndSavedChoicesEvenAfterTheSelectionChanges() throws Exception {
		var versions = new CatalogFixture();
		var rows = new Rows();
		var original = row(4);
		rows.insert(original);
		var teams = new SavedTeamService<>(rows, versions.selecting(versions.revised));
		var browser = new BrowserTeamJson<>(teams.evaluation());
		var draft = JsonObject.readFrom(original.json).get("draft").asObject();
		assertEquals(650000, browser.evaluate("first", draft).getInt("total", -1));
		var old = teams.load(ACCOUNT, original.teamId);
		assertEquals("MIGRATION_REQUIRED", old.versionStatus);
		assertEquals(650000, old.validation.total);
		denied(rows, teams, ACCOUNT, original.teamId, 7, old.document.draft, "MIGRATION_REQUIRED");
		assertEquals("MIGRATION_REQUIRED", assertThrows(SavedTeamService.Failure.class,
			() -> teams.create(ACCOUNT, "old", old.document.draft)).code);

		draft.set("catalogVersion", "revised").set("teamName", "Revised");
		var validated = browser.evaluate("second", draft);
		assertEquals("revised", validated.getString("catalogVersion", null));
		assertEquals(670000, validated.getInt("total", -1));
		var saved = teams.create(ACCOUNT, "new", teams.codec().draft(draft));
		assertEquals(670000, saved.validation.total);
		assertEquals(670000, JsonObject.readFrom(saved.document.validationJson).getInt("total", -1));
		var earlier = new SavedTeamService<>(rows, versions.selecting(versions.original));
		var reloaded = earlier.load(ACCOUNT, saved.document.teamId);
		assertEquals("MIGRATION_REQUIRED", reloaded.versionStatus);
		assertEquals(670000, reloaded.validation.total);
		assertEquals(650000, earlier.load(ACCOUNT, original.teamId).validation.total);
		assertEquals(2, rows.writes);
	}

	@Test
	void aLowerEntryBudgetDoesNotChangeValidityOrPreventEditing() throws Exception {
		var rows = new Rows();
		var teams = new SavedTeamService<>(rows, catalog);
		var draft = JsonObject.readFrom(row(4).json).get("draft").asObject();
		draft.get("resources").asObject().set("rerolls", 8).set("apothecary", 1)
			.set("assistantCoaches", 6).set("cheerleaders", 6);
		var saved = teams.create(ACCOUNT, "create", codec.draft(draft));
		assertEquals(1120000, saved.validation.total);
		assertTrue(saved.validation.eligibleForBudget(1150000));
		assertFalse(saved.validation.eligibleForBudget(1000000));
		draft.set("teamName", "Still editable");
		teams.update(ACCOUNT, saved.document.teamId, 1, codec.draft(draft));
		var reloaded = teams.load(ACCOUNT, saved.document.teamId);
		assertEquals("Still editable", reloaded.document.draft.teamName);
		assertEquals(2, reloaded.document.documentVersion);
		assertTrue(reloaded.validation.isValid());
		assertFalse(reloaded.validation.eligibleForBudget(1000000));
	}

	@Test
	void everyFormatRejectsDisagreementAndNeverPricesAnUnsupportedPair() throws Exception {
		for (int index = 0; index < 5; index++) {
			var row = row(index);
			var rows = new Rows();
			var service = new SavedTeamService<>(rows, catalog);
			for (String field : List.of("ruleset", "catalogVersion")) {
				var json = JsonObject.readFrom(row.json).set(field, "unknown");
				assertThrows(IllegalArgumentException.class, () -> codec.decode(json.toString()));
				json.get("draft").asObject().set(field, "unknown");
				String version = json.getString("catalogVersion", null);
				rows.insert(new SavedTeamRepository.Record(row.teamId, row.owner, 7, version, json.toString()));
				var loaded = service.load(row.owner, row.teamId);
				String code = "VERSION_UNAVAILABLE";
				assertEquals(code, loaded.versionStatus);
				assertNull(loaded.validation.total);
				assertFalse(loaded.validation.isValid());
				denied(rows, service, row.owner, row.teamId, 7, loaded.document.draft, code);
				assertEquals(json.toString(), codec.encode(loaded.document).toString());
			}
			rows.insert(new SavedTeamRepository.Record(row.teamId, row.owner, 7, "wrong-column", row.json));
			assertEquals("PERSISTENCE_FAILED", assertThrows(SavedTeamService.Failure.class,
				() -> service.load(row.owner, row.teamId)).code);
			assertEquals("UNAVAILABLE", service.summaries(row.owner).getFirst().eligibility);
		}
	}

	@Test
	void missingOrMisboundRegistrationsFailClosed() throws Exception {
		var wrong = new TeamCatalogs.Key("BB2025", "other");
		assertThrows(IllegalArgumentException.class, () -> new TeamCatalogs<TeamDraft, RosterCatalog>(key -> null, wrong, catalog.codec()));
		assertThrows(IllegalArgumentException.class, () -> new TeamCatalogs<>(key -> catalog, wrong, catalog.codec()));
		var rows = new Rows();
		var teams = new SavedTeamService<>(rows, new TeamCatalogs<>(key -> catalog, catalog.key(), catalog.codec()));
		var draft = JsonObject.readFrom(row(4).json).get("draft").asObject();
		for (String field : List.of("catalogVersion", "ruleset")) {
			var mismatch = JsonObject.readFrom(draft.toString()).set(field, "other");
			assertThrows(IllegalArgumentException.class, () -> teams.create(ACCOUNT, "bad", codec.draft(mismatch)));
			mismatch.remove(field);
			assertThrows(IllegalArgumentException.class, () -> teams.codec().draft(mismatch));
		}
		assertEquals(0, rows.writes);
	}

	@Test
	void originalRowsKeepTheirOwnersChoicesAndEditRights() throws Exception {
		Rows rows = new Rows();
		for (int index = 0; index < 5; index++) rows.insert(row(index));
		var service = new SavedTeamService<>(rows, catalog);
		assertEquals(3, service.list(ACCOUNT).size());
		assertTrue(service.list(OTHER).isEmpty());
		for (int index = 0; index < 5; index++) {
			var original = row(index);
			var loaded = service.load(original.owner, original.teamId);
			assertEquals(original.json, codec.encode(loaded.document).toString());
			assertEquals(index == 2 ? "MIGRATION_REQUIRED" : "CURRENT", loaded.versionStatus);
			assertTrue(loaded.validation.isValid());
			TeamDraft draft = loaded.document.draft;
			checkChoices(index, draft);
			JsonObject edited = JsonObject.readFrom(original.json).get("draft").asObject();
			edited.get("resources").asObject().set("rerolls", 1);
			if (index >= 3) edited.remove("formations"); // Older editors omit even an explicitly empty group.
			TeamDraft change = codec.draft(edited);
			denied(rows, service, OTHER, original.teamId, 7, change, "NOT_FOUND");
			denied(rows, service, original.owner, original.teamId, 6, change, "CONFLICT");
			if (index == 2) {
				denied(rows, service, ACCOUNT, original.teamId, 7, change, "MIGRATION_REQUIRED");
				continue;
			}
			service.update(original.owner, original.teamId, 7, change);
			var reloaded = new SavedTeamService<>(rows, catalog).load(original.owner, original.teamId);
			assertEquals(8, reloaded.document.documentVersion);
			assertEquals(1, reloaded.document.draft.resources.get("rerolls"));
			checkChoices(index, reloaded.document.draft);
			assertEquals(draft.effectiveFormations(), reloaded.document.draft.effectiveFormations());
			denied(rows, service, original.owner, original.teamId, 7, draft, "CONFLICT");
		}
	}

	private void checkChoices(int index, TeamDraft draft) {
		assertEquals("BB2025", draft.ruleset);
		assertEquals(CATALOG, draft.catalogVersion);
		assertEquals("human", draft.rosterId);
		assertEquals("exhibition-1150", draft.presetId);
		assertEquals("p1", draft.captainId);
		assertEquals(index < 3 ? "" : "Moles " + index, draft.teamName);
		assertEquals(11, draft.players.size());
		for (int slot = 1; slot <= 11; slot++) {
			var player = draft.players.get(slot - 1);
			assertEquals("p" + slot, player.id);
			assertEquals(slot, player.slot);
			assertEquals("lineman", player.positionId);
			assertEquals(slot == 2 ? List.of("block") : List.of(), player.skillIds);
			assertEquals(index < 3 ? 0 : slot + 10, player.jerseyNumber);
			assertEquals(index < 3 ? "" : "Player " + slot, player.playerName);
		}
		assertEquals(index == 4 ? new TeamColors("red", "white") : new TeamColors("navy", "ivory"), draft.effectiveColors());
		var formations = draft.effectiveFormations();
		assertEquals(index == 4 ? "Wide" : "5-4-2 Offense", formations.offense().getFirst().name());
		assertEquals(index == 4 ? 0 : 2, formations.defense().size());
		assertEquals(index < 3 ? 10 : 20, formations.offense().getFirst().players().getFirst().jerseyNumber());
	}

	private void denied(Rows rows, SavedTeamService<TeamDraft> service, String owner, String id, int revision,
		TeamDraft change, String code) {
		var before = Map.copyOf(rows.data);
		int writes = rows.writes;
		assertEquals(code, assertThrows(SavedTeamService.Failure.class,
			() -> service.update(owner, id, revision, change)).code);
		assertEquals(writes, rows.writes);
		assertEquals(before, rows.data);
	}

	@Test
	void omittedExtensionsDefaultButAnUnavailableCatalogRemainsReadOnly() throws Exception {
		var original = row(3);
		JsonObject old = JsonObject.readFrom(original.json);
		old.get("draft").asObject().remove("formations");
		TeamDraft draft = codec.decode(old.toString()).draft;
		assertNull(draft.colors);
		assertNull(draft.formations);
		checkChoices(3, draft);
		assertEquals(original.json, codec.encode(codec.decode(old.toString())).toString());

		old.set("catalogVersion", "retired");
		assertThrows(IllegalArgumentException.class, () -> codec.decode(old.toString()));
		old.get("draft").asObject().set("catalogVersion", "retired");
		Rows rows = new Rows();
		rows.insert(new SavedTeamRepository.Record(original.teamId, ACCOUNT, 7, "retired", old.toString()));
		var service = new SavedTeamService<>(rows, catalog);
		assertEquals("VERSION_UNAVAILABLE", service.load(ACCOUNT, original.teamId).versionStatus);
		denied(rows, service, ACCOUNT, original.teamId, 7, draft, "VERSION_UNAVAILABLE");
	}

	@Test
	void browserOnlyFieldsNeverEnterSavedData() throws Exception {
		var original = row(4);
		var rows = new Rows();
		rows.insert(original);
		var service = new SavedTeamService<>(rows, catalog);
		var browser = new BrowserSavedTeamJson<>(service, true);
		var request = new JsonObject().add("version", 1).add("type", "savedTeam").add("operation", "load")
			.add("teamId", original.teamId).add("requestId", "display");
		var response = browser.handle(ACCOUNT, request.toString());
		assertEquals("OK", response.getString("code", null));
		var document = response.get("document").asObject().add("badge", "new");
		document.get("validation").asObject().add("warnings", "display only");
		response.get("validation").asObject().set("budget", 0);

		// An editor submits only the draft. The server must recompute the stored validation.
		var update = request.set("operation", "update").set("requestId", "save")
			.add("expectedDocumentVersion", 7).add("draft", document.get("draft"));
		assertEquals("OK", browser.handle(ACCOUNT, update.toString()).getString("code", null));
		String expected = JsonObject.readFrom(original.json).set("documentVersion", 8).toString();
		assertEquals(expected, rows.find(ACCOUNT, original.teamId).json);
		var reloaded = new SavedTeamService<>(rows, catalog).load(ACCOUNT, original.teamId);
		assertEquals(expected, codec.encode(reloaded.document).toString());
	}

	@Test
	void storageAndFreezingWorkWithoutTheBrowserCatalogOrParser() throws Exception {
		var row = row(4);
		try (var browser = mockConstruction(BrowserTeamJson.class)) {
			var rows = new Rows();
			rows.insert(row);
			var service = new SavedTeamService<>(rows, catalog);
			var loaded = service.load(ACCOUNT, row.teamId);
			var frozen = new FrozenTeam(row.teamId, row.documentVersion, "home", loaded.document.draft,
				loaded.validation.total, loaded.validation.skillPoints, catalog);
			assertEquals(JsonObject.readFrom(fixture("preparation")).get("home").asObject().get("resolvedCatalog").toString(),
				frozen.resolvedCatalogJson);
			assertEquals(row.json, new SavedTeamJson<>(catalog).encode(loaded.document).toString());
			assertTrue(browser.constructed().isEmpty());
		}
	}

	static final class Rows implements SavedTeamRepository {
		private final Map<String, Record> data = new LinkedHashMap<>();
		private int writes;

		@Override public Record find(String owner, String id) {
			Record row = data.get(id);
			return row != null && owner.equals(row.owner) ? row : null;
		}
		@Override public List<Record> list(String owner) {
			return data.values().stream().filter(row -> owner.equals(row.owner)).toList();
		}
		@Override public void insert(Record record) {
			writes++;
			data.put(record.teamId, record);
		}
		@Override public boolean replace(Record record, int expectedVersion) {
			writes++;
			Record previous = find(record.owner, record.teamId);
			if (previous == null || previous.documentVersion != expectedVersion) return false;
			data.put(record.teamId, record);
			return true;
		}
	}
}
