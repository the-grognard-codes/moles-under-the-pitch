package com.fumbbl.ffb.server.local;

import com.fumbbl.ffb.server.match.MatchRequests;
import com.fumbbl.ffb.server.match.MatchResultJson;
import com.fumbbl.ffb.server.match.PreparationResult;
import com.fumbbl.ffb.server.match.command.PreparationCommand;

import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.util.HashSet;
import java.util.Set;

/** V2 field selection only. Roles and receipt owners are never read from the message. */
final class BrowserMatchCommands {
	PreparationCommand preparation(JsonObject request) {
		String key = request.get("requestId").asString();
		String operation = request.getString("operation", "");
		return switch (operation) {
			case "create" -> {
				fields(request, "teamId", "expectedDocumentVersion");
				yield new PreparationCommand.Create(key, team(request));
			}
			case "createComputer" -> {
				fields(request, "teamId", "expectedDocumentVersion", "computerId", "computerTeamId", "expectedComputerDocumentVersion");
				var opponent = new PreparationCommand.Team(request.get("computerTeamId").asString(),
					request.get("expectedComputerDocumentVersion").asInt());
				yield new PreparationCommand.CreateComputer(key, team(request), request.get("computerId").asString(), opponent);
			}
			case "join" -> {
				fields(request, "teamId", "expectedDocumentVersion", "invitationCode");
				yield new PreparationCommand.Join(key, team(request), request.get("invitationCode").asString());
			}
			case "reissue", "revoke", "load", "release" -> {
				fields(request, "matchId");
				String id = request.get("matchId").asString();
				yield switch (operation) {
					case "load" -> new PreparationCommand.Load(key, id);
					case "release" -> new PreparationCommand.Release(key, id);
					default -> new PreparationCommand.Invitation(key, id, "revoke".equals(operation));
				};
			}
			case "activate" -> {
				fields(request, "matchId", "expectedRevision");
				yield new PreparationCommand.Activate(key, request.get("matchId").asString(), request.get("expectedRevision").asInt());
			}
			default -> throw new IllegalArgumentException();
		};
	}

	private PreparationCommand.Team team(JsonObject request) {
		return new PreparationCommand.Team(request.get("teamId").asString(), request.get("expectedDocumentVersion").asInt());
	}

	JsonObject prepared(PreparationResult result, boolean invitation) {
		var reply = new JsonObject().add("type", "preparedMatch").add("requestId", result.requestId())
			.add("code", result.code()).add("duplicate", result.duplicate()).add("callerRole", result.role())
			.add("document", result.document() == null ? JsonValue.NULL : result.document())
			.add("recoveryMatchId", result.recoveryMatchId());
		if (invitation) reply.add("invitationCode", result.invitationCode());
		return reply;
	}

	MatchRequests.Play play(JsonObject request) {
		var arguments = new JsonObject();
		for (var field : request) {
			switch (field.getName()) {
				case "version", "type", "requestId", "matchId", "operation", "expectedRevision" -> { }
				default -> arguments.add(field.getName(), field.getValue());
			}
		}
		// A duplicate envelope field must never collapse to a valid decision.
		boolean unique = request.size() == new HashSet<>(request.names()).size();
		String operation = unique && request.get("operation") != null && request.get("operation").isString()
			? request.get("operation").asString() : "";
		return new MatchRequests.Play(request.get("requestId").asString(), request.get("matchId").asString(),
			operation, request.get("expectedRevision"), arguments);
	}

	MatchResultJson.Query result(JsonObject request) {
		boolean replay = "replay".equals(request.getString("operation", null));
		boolean history = request.get("includeHistory") != null;
		if (replay) fields(request, "matchId", "index");
		else {
			if (!"load".equals(request.getString("operation", null))) throw new IllegalArgumentException();
			if (history) {
				fields(request, "matchId", "includeHistory");
				if (!JsonValue.TRUE.equals(request.get("includeHistory"))) throw new IllegalArgumentException();
			} else fields(request, "matchId");
		}
		return new MatchResultJson.Query(request.get("requestId").asString(), request.get("matchId").asString(),
			replay ? MatchResultJson.Kind.RETIRED_REPLAY : history ? MatchResultJson.Kind.WITH_HISTORY : MatchResultJson.Kind.METADATA);
	}

	JsonObject resultReply(MatchResultJson.Result result) {
		var reply = new JsonObject().add("type", "matchResult").add("requestId", result.requestId())
			.add("code", result.code()).add("result", result.metadata()).add("event", JsonValue.NULL);
		if (result.history() != null) reply.add("history", result.history());
		return reply;
	}

	private void fields(JsonObject request, String... names) {
		var expected = new HashSet<>(Set.of("version", "type", "requestId", "operation"));
		expected.addAll(Set.of(names));
		if (request.size() != expected.size() || !expected.equals(new HashSet<>(request.names())))
			throw new IllegalArgumentException();
	}
}
