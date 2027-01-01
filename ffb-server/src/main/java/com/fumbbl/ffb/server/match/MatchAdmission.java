package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.match.MatchRulesResolver.Definition;
import com.fumbbl.ffb.server.team.SavedTeamService;
import com.fumbbl.ffb.server.team.TeamEntry;

import java.sql.SQLException;
import java.util.function.Supplier;

/** One read of the server-selected terms per new match, after retry reconciliation. */
public final class MatchAdmission {
	private final TeamEntry<?, ?> catalog;
	private final Supplier<MatchConfiguration> terms;
	private final Definition supported;

	/** Standalone preparation has exactly the original exhibition definition. */
	MatchAdmission(TeamEntry<?, ?> catalog) {
		this(catalog, catalog == null ? null : Definition.exhibitionV1(catalog.key().ruleset()));
	}

	MatchAdmission(TeamEntry<?, ?> catalog, Definition supported) {
		this(catalog, supported, () -> new MatchConfiguration(supported, catalog.exhibition()));
	}

	MatchAdmission(TeamEntry<?, ?> catalog, Definition supported, Supplier<MatchConfiguration> terms) {
		this.catalog = catalog;
		this.supported = supported;
		this.terms = terms;
	}

	MatchConfiguration create() {
		var selected = terms.get();
		if (selected == null) throw new MatchService.Failure("INCOMPATIBLE_TEAM");
		requireSupported(selected);
		return selected;
	}

	void requireSupported(MatchConfiguration configuration) {
		if (configuration == null) return; // Pre-configuration documents use the original exhibition contract.
		if (!configuration.definition().equals(supported)) throw new MatchService.Failure("INCOMPATIBLE_TEAM");
		try {
			catalog.validate(configuration.competition(), configuration.definition().settings().players());
		} catch (IllegalArgumentException invalid) {
			throw new MatchService.Failure("INCOMPATIBLE_TEAM");
		}
	}

	FrozenTeam select(SavedTeamService<?> teams, String account, String teamId, int revision, String role,
		MatchConfiguration configuration) throws SQLException {
		// This single immutable read is the linearization point for the chosen saved revision.
		var loaded = teams.load(account, teamId);
		if (!account.equals(loaded.document.owner) || !teamId.equals(loaded.document.teamId))
			throw new MatchService.Failure("NOT_FOUND");
		if (loaded.document.documentVersion != revision) throw new MatchService.Failure("STALE_TEAM_REVISION");
		if (!"CURRENT".equals(loaded.versionStatus)) throw new MatchService.Failure(loaded.versionStatus);
		if (configuration != null && !configuration.definition().equals(supported))
			throw new MatchService.Failure("INCOMPATIBLE_TEAM");
		var competition = configuration == null ? catalog.exhibition() : configuration.competition();
		return new FrozenTeam(catalog.admit(loaded, role, competition, supported.settings().players()));
	}
}
