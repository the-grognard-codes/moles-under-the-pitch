package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.local.PreparationExchange;
import com.fumbbl.ffb.server.team.SavedTeamService;

import com.eclipsesource.json.JsonObject;

import java.sql.SQLException;

/** Direct service calls for the role-based storage fixtures. V2 wire checks belong at the adapter. */
final class MatchServiceFixture {
	private final PreparationExchange exchange = new PreparationExchange();

	JsonObject invoke(MatchService service, String owner, JsonObject input) {
		String key = input.get("requestId").asString();
		try {
			var result = switch (input.get("operation").asString()) {
				case "create" -> service.create(owner, key, input.get("teamId").asString(),
					input.get("expectedDocumentVersion").asInt(), input.get("intendedOpponent").asString());
				case "join" -> service.join(owner, key, input.get("matchId").asString(),
					input.get("expectedRevision").asInt(), input.get("teamId").asString(), input.get("expectedDocumentVersion").asInt());
				case "activate" -> service.activate(owner, key, input.get("matchId").asString(), input.get("expectedRevision").asInt());
				case "load" -> service.load(owner, input.get("matchId").asString());
				default -> throw new AssertionError(input);
			};
			return exchange.reply(PreparationResult.accepted(key, owner, result));
		} catch (MatchService.OutcomeUnknown failure) {
			return exchange.reply(new PreparationResult(key, "MATCH_OUTCOME_UNKNOWN", false, null, null, null, failure.matchId));
		} catch (MatchService.Failure failure) {
			return exchange.reply(PreparationResult.rejected(key, failure.code));
		} catch (SavedTeamService.Failure failure) {
			return exchange.reply(PreparationResult.rejected(key, failure.code));
		} catch (SQLException failure) {
			return exchange.reply(PreparationResult.rejected(key, "PERSISTENCE_FAILED"));
		}
	}
}
