package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.local.BrowserSavedTeamJson;
import com.fumbbl.ffb.server.local.BrowserTeamJson;
import com.fumbbl.ffb.server.team.SavedTeamJson;
import com.fumbbl.ffb.server.team.SavedTeamRepository;
import com.fumbbl.ffb.server.team.SavedTeamService;
import com.fumbbl.ffb.server.team.TeamColors;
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
	private final SavedTeamJson codec = new SavedTeamJson(catalog);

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
	void originalRowsKeepTheirOwnersChoicesAndEditRights() throws Exception {
		Rows rows = new Rows();
		for (int index = 0; index < 5; index++) rows.insert(row(index));
		var service = new SavedTeamService(rows, catalog);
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
			var reloaded = new SavedTeamService(rows, catalog).load(original.owner, original.teamId);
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

	private void denied(Rows rows, SavedTeamService service, String owner, String id, int revision,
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
		var service = new SavedTeamService(rows, catalog);
		assertEquals("VERSION_UNAVAILABLE", service.load(ACCOUNT, original.teamId).versionStatus);
		denied(rows, service, ACCOUNT, original.teamId, 7, draft, "VERSION_UNAVAILABLE");
	}

	@Test
	void browserOnlyFieldsNeverEnterSavedData() throws Exception {
		var original = row(4);
		var rows = new Rows();
		rows.insert(original);
		var service = new SavedTeamService(rows, catalog);
		var browser = new BrowserSavedTeamJson(service, true);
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
		var reloaded = new SavedTeamService(rows, catalog).load(ACCOUNT, original.teamId);
		assertEquals(expected, codec.encode(reloaded.document).toString());
	}

	@Test
	void storageAndFreezingWorkWithoutTheBrowserCatalogOrParser() throws Exception {
		var row = row(4);
		try (var browser = mockConstruction(BrowserTeamJson.class)) {
			var rows = new Rows();
			rows.insert(row);
			var service = new SavedTeamService(rows, catalog);
			var loaded = service.load(ACCOUNT, row.teamId);
			var frozen = new FrozenTeam(row.teamId, row.documentVersion, "home", loaded.document.draft,
				loaded.validation.total, loaded.validation.skillPoints, catalog);
			assertEquals(JsonObject.readFrom(fixture("preparation")).get("home").asObject().get("resolvedCatalog").toString(),
				frozen.resolvedCatalogJson);
			assertEquals(row.json, new SavedTeamJson(catalog).encode(loaded.document).toString());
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
