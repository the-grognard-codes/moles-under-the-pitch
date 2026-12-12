package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonObject;

/** Terminal metadata sealed by the same transaction as the final record. */
public final class CompletedMatch {
	public static final String ENGINE_VERSION = "ffb-3.4.0-bb2025-m3d.1";
	private final String matchId;
	private final int finalRevision;
	private final String digest;
	private final long completedAt;
	private final int homeScore;
	private final int awayScore;

	CompletedMatch(JsonObject seal, MatchDocument match) {
		new MatchJson().validateCompletion(seal, match);
		matchId = match.matchId;
		finalRevision = seal.get("finalRevision").asInt();
		digest = seal.get("digest").asString();
		completedAt = seal.get("completedAt").asLong();
		homeScore = seal.get("homeScore").asInt();
		awayScore = seal.get("awayScore").asInt();
	}

	int finalRevision() { return finalRevision; }
	int recordCount() { return finalRevision + 1; }
	String digest() { return digest; }
	long completedAt() { return completedAt; }
	int homeScore() { return homeScore; }
	int awayScore() { return awayScore; }

	void requireMatch(MatchDocument match) {
		if (!matchId.equals(match.matchId)) throw new MatchService.Failure("REPLAY_UNSUPPORTED");
	}

	JsonObject seal() {
		return new JsonObject().add("formatVersion", 4).add("matchId", matchId)
			.add("finalRevision", finalRevision).add("recordCount", recordCount()).add("digest", digest)
			.add("completedAt", completedAt).add("homeScore", homeScore).add("awayScore", awayScore);
	}

	public String json() { return seal().toString(); }
}
