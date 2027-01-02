package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.sql.SQLException;

/** Participant-only format-4 result and optional turn index. */
public final class MatchResultJson {
	public enum Kind { METADATA, WITH_HISTORY, RETIRED_REPLAY }
	public record Query(String requestId, String matchId, Kind kind) { }
	public record Result(String requestId, String code, JsonValue metadata, JsonValue history) { }

	Result read(SetupApplication setup, String owner, Query query) {
		String id = query.requestId();
		try {
			if (owner == null) throw new MatchService.Failure("AUTHENTICATION_REQUIRED");
			if (query.kind() == Kind.RETIRED_REPLAY) throw new MatchService.Failure("REPLAY_UNSUPPORTED");
			JsonObject result = setup.result(owner, query.matchId());
			if (result == null) throw new MatchService.Failure("NOT_COMPLETED");
			if (query.kind() == Kind.WITH_HISTORY && result.get("history") == null)
				throw new MatchService.Failure(result.getString("historyFailure", "RECOVERY_CORRUPT"));
			return new Result(id, "ACCEPTED", result.get("result"),
				query.kind() == Kind.WITH_HISTORY ? result.get("history") : null);
		} catch (MatchService.Failure failure) {
			MatchRecovery.Contract.RESULT.rejected(failure);
			return new Result(id, failure.code, JsonValue.NULL, null);
		} catch (SQLException failure) {
			new MatchPersistenceLog().rejected("result-load", query.matchId(), id, failure);
			return new Result(id, "PERSISTENCE_FAILED", JsonValue.NULL, null);
		} catch (RuntimeException failure) {
			return new Result(id, "INVALID_REQUEST", JsonValue.NULL, null);
		}
	}
}
