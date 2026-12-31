package com.fumbbl.ffb.server.team.bb2025;

import com.fumbbl.ffb.server.team.TeamCatalogs;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

/** Same choices, different effective Human reroll price. Neither registry needs a match. */
public final class CatalogFixture {
	public final RosterCatalog original = new RosterCatalog();
	public final RosterCatalog revised = spy(new RosterCatalog());

	public CatalogFixture() {
		doReturn(new TeamCatalogs.Key(RosterCatalog.RULESET, "revised")).when(revised).key();
		var resources = new LinkedHashMap<>(original.getResources());
		resources.put("rerolls", new RosterCatalog("orc").getResources().get("rerolls"));
		doReturn(Map.copyOf(resources)).when(revised).getResources();
	}

	public TeamCatalogs<TeamDraft, RosterCatalog> selecting(RosterCatalog current) {
		var versions = Map.of(original.key(), original, revised.key(), revised);
		return new TeamCatalogs<>(versions::get, current.key(), new TeamDraftJson());
	}
}
