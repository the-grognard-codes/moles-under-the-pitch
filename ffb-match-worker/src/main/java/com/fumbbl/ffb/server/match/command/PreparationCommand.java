package com.fumbbl.ffb.server.match.command;

/** Account and role are supplied by the application after authorization, never by a command. */
public sealed interface PreparationCommand {
	String requestId();

	record Team(String id, int version) { }

	sealed interface ForAccount extends PreparationCommand { }

	record Create(String requestId, Team team) implements ForAccount { }
	record CreateComputer(String requestId, Team team, String computerId, Team opponent) implements ForAccount { }
	record Join(String requestId, Team team, String invitationCode) implements ForAccount {
		@Override public String toString() { return "Join[requestId=" + requestId + "]"; }
	}
	record Invitation(String requestId, String matchId, boolean revoke) implements ForAccount { }

	sealed interface ForMember extends PreparationCommand {
		String matchId();
	}

	record Release(String requestId, String matchId) implements ForMember { }
	record Load(String requestId, String matchId) implements ForMember { }
	record Activate(String requestId, String matchId, int expectedRevision) implements ForMember { }
}
