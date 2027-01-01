package com.fumbbl.ffb.server.team;

/** Immutable snapshot; validationJson is a narrow value contract, not an engine object graph. */
public final class SavedTeamDocument<D extends TeamData.Draft> {
	public final String teamId, owner, validationJson;
	public final int documentVersion;
	public final D draft;
	public SavedTeamDocument(String teamId, String owner, int documentVersion, D draft, String validationJson) {
		this.teamId = teamId; this.owner = owner; this.documentVersion = documentVersion;
		this.draft = draft; this.validationJson = validationJson;
	}
}
