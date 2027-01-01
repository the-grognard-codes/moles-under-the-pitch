package com.fumbbl.ffb.server.team;

/** Match admission uses the selected catalog's evaluation and never reads league defaults. */
public interface TeamEntry<D extends TeamData.Draft, F> extends TeamData<D> {
	Competition exhibition();
	void validate(Competition competition, int playersOnField);
	MatchTeam<F> freeze(String id, int revision, String owner, D draft, int total, int skillPoints, int budget);

	default MatchTeam<F> admit(SavedTeamService.Loaded<?> loaded, String role, Competition competition, int playersOnField) {
		D draft = loaded.draftFor(this);
		try {
			validate(competition, playersOnField);
		} catch (IllegalArgumentException unsupported) {
			throw new SavedTeamService.Failure("INCOMPATIBLE_TEAM");
		}
		competition.requireEligible(draft.rosterId(), loaded.validation);
		return freeze(loaded.document.teamId, loaded.document.documentVersion, role, draft,
			loaded.validation.total, loaded.validation.skillPoints, competition.budget());
	}
}
