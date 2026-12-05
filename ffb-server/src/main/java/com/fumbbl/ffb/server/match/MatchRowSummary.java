package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

/** Small projection of one committed generation. Contains no commands, roster or private request history. */
record MatchRowSummary(String matchId, int revision, JsonObject board, String computerRole, String actor,
	String promptActor, boolean terminal, boolean failed, SetupSession.SaveResumeState retention, long reactionDeadline) {
	record Stored(long generation, MatchRowSummary summary) { }

	JsonObject lobby(boolean includeResumeDetails, long now) {
		JsonObject result = new LobbyScoreboard().scoreboard(board);
		if (includeResumeDetails && retention != null && !terminal) retention.addResumeDetails(result, computerRole != null, now, reactionDeadline);
		return result;
	}

	long playableUntil() {
		if (failed || terminal) return 0;
		return retention == null ? Long.MAX_VALUE : retention.playableUntil(computerRole != null, reactionDeadline);
	}

	boolean waitingForHuman(String role, long now) {
		String human = "home".equals(role) ? "away" : "home";
		return role.equals(computerRole) && !failed && !terminal && !"FULL_TIME".equals(board.getString("phase", null)) && reactionDeadline < 0
			&& human.equals(actor) && (promptActor == null || human.equals(promptActor))
			&& (retention == null || retention.certifiesComputerWait(now));
	}

	String encode() {
		return json().toString();
	}

	JsonObject json() {
		return new JsonObject().add("matchId", matchId).add("revision", revision).add("board", board)
			.add("computerRole", computerRole).add("actor", actor).add("promptActor", promptActor)
			.add("terminal", terminal).add("failed", failed).add("reactionDeadline", reactionDeadline)
			.add("retention", retention == null ? JsonValue.NULL : retention.summaryJson());
	}
}
