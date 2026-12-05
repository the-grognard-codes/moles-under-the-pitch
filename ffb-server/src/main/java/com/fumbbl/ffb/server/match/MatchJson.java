package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.SkillCategory;
import com.fumbbl.ffb.server.team.SavedTeamService;
import com.fumbbl.ffb.server.team.TeamColorPalette;
import com.fumbbl.ffb.server.team.TeamColors;
import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;
import com.fumbbl.ffb.server.team.bb2025.SkillDefinitions;
import com.fumbbl.ffb.server.team.bb2025.TeamFormations;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

/** Versioned match requests, public projection and private frozen persistence. */
public final class MatchJson {
	public JsonObject handle(MatchService service, String owner, String text) {
		String requestId = null;
		String activationMatchId = null;
		try {
			JsonObject request = parse(text, 16384, 8);
			requestId = request.get("requestId").asString();
			if (!requestId.matches("[A-Za-z0-9_-]{1,100}")) throw new IllegalArgumentException();
			if (request.get("version").asInt() != 1 || !"preparedMatch".equals(request.get("type").asString()))
				throw new MatchService.Failure("UNSUPPORTED_VERSION");
			MatchService.Result result;
			switch (request.get("operation").asString()) {
				case "create":
					exact(request, "version", "type", "operation", "requestId", "teamId", "expectedDocumentVersion", "intendedOpponent");
					result = service.create(owner, requestId, uuid(request.get("teamId")), positive(request.get("expectedDocumentVersion")), request.get("intendedOpponent").asString());
					break;
				case "join":
					exact(request, "version", "type", "operation", "requestId", "matchId", "expectedRevision", "teamId", "expectedDocumentVersion");
					result = service.join(owner, requestId, uuid(request.get("matchId")), positive(request.get("expectedRevision")), uuid(request.get("teamId")), positive(request.get("expectedDocumentVersion")));
					break;
				case "activate":
					exact(request, "version", "type", "operation", "requestId", "matchId", "expectedRevision");
				activationMatchId = uuid(request.get("matchId"));
				result = service.activate(owner, requestId, activationMatchId, positive(request.get("expectedRevision")));
					break;
				case "load":
					exact(request, "version", "type", "operation", "requestId", "matchId");
					result = service.load(owner, uuid(request.get("matchId")));
					break;
				default: throw new IllegalArgumentException();
			}
			return response(requestId, "ACCEPTED", result.duplicate, role(result.document, owner), publicDocument(result.document), null);
		} catch (MatchService.OutcomeUnknown failure) {
			return response(requestId, "MATCH_OUTCOME_UNKNOWN", false, null, null, failure.matchId);
		} catch (MatchService.Failure failure) {
			return response(requestId, failure.code, false, null, null, null);
		} catch (SavedTeamService.Failure failure) {
			return response(requestId, failure.code, false, null, null, null);
		} catch (SQLException failure) {
			if (activationMatchId != null) new MatchPersistenceLog().rejected("activate-match", activationMatchId, requestId, failure);
			return response(requestId, "PERSISTENCE_FAILED", false, null, null, null);
		} catch (RuntimeException failure) {
			return response(requestId, "INVALID_REQUEST", false, null, null, null);
		}
	}

	public JsonObject encode(MatchDocument document) {
		JsonObject out = envelope(document);
		if (document.completion != null) out.add("completion", JsonObject.readFrom(document.completion.json()));
		return out;
	}

	/** Embed the already canonical immutable artifact without rebuilding its object graph. */
	String encodeText(MatchDocument document) {
		String envelope = envelope(document).toString();
		if (document.completion == null) return envelope;
		return envelope.substring(0, envelope.length() - 1) + ",\"completion\":" + document.completion.json() + "}";
	}

	/** Validate before writing, using the source-validated immutable completion when available. */
	String storageText(MatchDocument document) {
		try {
			String text = encodeText(document);
			if (document.completion == null) decode(text, document.documentVersion);
			else {
				JsonObject envelope = envelope(document).add("completion", JsonValue.NULL);
				ComputerCoach computer = document.computer;
				envelope.remove("computer");
				MatchDocument activated = completedPreparation(envelope, document.documentVersion, computer);
				validateCompletion(document.completion, activated);
				checkText(text, BoundedJsonStorageCodec.PREPARED_DECODED_LIMIT, 16);
			}
			return text;
		} catch (MatchService.Failure failure) { throw failure; }
		catch (RuntimeException failure) { throw new MatchService.Failure("SNAPSHOT_UNSUPPORTED"); }
	}

	String completionScope(MatchDocument document) {
		MatchDocument activated = new MatchDocument(document.matchId, 3, document.intendedOpponent,
			MatchDocument.Lifecycle.ACTIVATED, document.home, document.away, document.requests, null, document.computer);
		return envelope(activated).toString();
	}

	JsonObject frozenIdentity(MatchDocument document) {
		JsonObject encoded = envelope(document);
		JsonObject frozen = new JsonObject().add("home", encoded.get("home")).add("away", encoded.get("away"))
			.add("homeOwner", document.home.owner).add("awayOwner", document.away.owner);
		if (document.computer != null) frozen.add("computer", document.computer.json());
		return frozen;
	}

	/** Rebuild the activated match's frozen inputs without preparation receipts. */
	MatchDocument readFrozenMatch(String matchId, JsonObject frozen) {
		boolean computerMatch = frozen.get("computer") != null;
		if (computerMatch) exact(frozen, "home", "away", "homeOwner", "awayOwner", "computer");
		else exact(frozen, "home", "away", "homeOwner", "awayOwner");
		String id = uuid(JsonValue.valueOf(matchId));
		String homeOwner = subject(frozen.get("homeOwner")), awayOwner = subject(frozen.get("awayOwner"));
		JsonObject homeTeam = frozen.get("home").asObject(), awayTeam = frozen.get("away").asObject();
		boolean named = homeTeam.get("teamName") != null;
		MatchDocument.Member home = readMember(homeTeam, homeOwner, false, named);
		MatchDocument.Member away = readMember(awayTeam, awayOwner, true, named);
		if (homeOwner.equals(awayOwner) || !"home".equals(home.role) || !"away".equals(away.role)
			|| !home.team.catalogVersion.equals(away.team.catalogVersion) || !home.team.presetId.equals(away.team.presetId)
			|| !home.team.presetVersion.equals(away.team.presetVersion))
			throw new IllegalArgumentException("Invalid frozen match");
		MatchDocument document = new MatchDocument(id, 3, awayOwner, MatchDocument.Lifecycle.ACTIVATED, home, away);
		return computerMatch ? computerIdentity(document, new ComputerCoach(frozen.get("computer").asObject())) : document;
	}

	private JsonObject envelope(MatchDocument document) {
		JsonObject out = publicDocument(document).add("homeOwner", document.home.owner);
        if (document.home.team.formations != null) out.get("home").asObject().add("formations", new TeamFormations().encode(document.home.team.formations));
        if (document.away != null && document.away.team.formations != null) out.get("away").asObject().add("formations", new TeamFormations().encode(document.away.team.formations));
		out.get("home").asObject().add("resolvedCatalog", JsonObject.readFrom(document.home.team.resolvedCatalogJson));
		if (document.away != null) out.get("away").asObject().add("owner", document.away.owner)
			.add("resolvedCatalog", JsonObject.readFrom(document.away.team.resolvedCatalogJson));
		// Presentation is frozen privately; public preparation documents keep their existing schema.
		if (document.away != null && document.away.team.coachName != null)
			out.get("away").asObject().add("coachName", document.away.team.coachName);
		JsonArray requests = new JsonArray();
		for (Map.Entry<String, MatchDocument.Request> entry : document.requests.entrySet())
			requests.add(new JsonObject().add("key", entry.getKey()).add("fingerprint", entry.getValue().fingerprint));
		out.add("requests", requests);
		if (document.computer != null) out.add("computer", document.computer.json());
		if (document.completion != null) out.set("formatVersion", document.home.team.teamName.isEmpty() ? 2 : 4);
		return out;
	}

	/** Inspect persisted membership before reporting a format incompatibility to a caller. */
	private void authorizePersisted(String owner, JsonObject object) {
		try {
			String creator = object.get("homeOwner").asString();
			String invited = object.get("invitation").asObject().get("intendedOpponent").asString();
			if (!owner.equals(creator) && !owner.equals(invited)) throw new IllegalArgumentException();
		} catch (RuntimeException failure) { throw new MatchService.Failure("NOT_FOUND"); }
	}

	MatchDocument decodeAuthorized(String owner, String text, int persistedVersion) {
		return decodeAuthorized(owner, text, persistedVersion, false);
	}

	MatchDocument decodeAuthorized(String owner, String text, int persistedVersion, boolean deferCompletionValidation) {
		JsonObject object;
		try {
			if (!deferCompletionValidation || persistedVersion != 4) {
				object = parse(text, BoundedJsonStorageCodec.PREPARED_DECODED_LIMIT, 16);
			} else {
				checkText(text, BoundedJsonStorageCodec.PREPARED_DECODED_LIMIT, 16);
				object = JsonObject.readFrom(text);
				if (new HashSet<>(object.names()).size() != object.size()) throw new IllegalArgumentException();
				for (JsonObject.Member member : object)
					if (!"completion".equals(member.getName())) unique(member.getValue());
			}
		}
		catch (RuntimeException failure) { throw new MatchService.Failure("NOT_FOUND"); }
		authorizePersisted(owner, object);
		return decode(object, persistedVersion, deferCompletionValidation);
	}

	public MatchDocument decode(String text, int persistedVersion) {
		try { return decode(parse(text, BoundedJsonStorageCodec.PREPARED_DECODED_LIMIT, 16), persistedVersion); }
		catch (MatchService.Failure failure) { throw failure; }
		catch (RuntimeException failure) { throw new MatchService.Failure("SNAPSHOT_UNSUPPORTED"); }
	}

	private MatchDocument decode(JsonObject object, int persistedVersion) {
		return decode(object, persistedVersion, false);
	}

	private MatchDocument decode(JsonObject object, int persistedVersion, boolean deferCompletionValidation) {
		try {
			// Independently versioned private extension; old preparation/public formats retain their shape.
			ComputerCoach computer = object.get("computer") == null ? null : new ComputerCoach(object.get("computer").asObject());
			object.remove("computer");
			if (object.getInt("formatVersion", -1) == 2 || object.getInt("formatVersion", -1) == 4)
				return decodeCompleted(object, persistedVersion, computer, deferCompletionValidation);
			exact(object, "formatVersion", "matchId", "documentVersion", "lifecycle", "invitation", "home", "away", "homeOwner", "requests");
			int format = object.get("formatVersion").asInt();
			if ((format != 1 && format != 3) || positive(object.get("documentVersion")) != persistedVersion) throw new IllegalArgumentException();
			String id = uuid(object.get("matchId")), creator = subject(object.get("homeOwner"));
			JsonObject invitation = object.get("invitation").asObject(); exact(invitation, "intendedOpponent");
			String invited = subject(invitation.get("intendedOpponent"));
			if (creator.equals(invited)) throw new IllegalArgumentException();
			MatchDocument.Member home = readMember(object.get("home").asObject(), creator, false, format == 3);
			MatchDocument.Member away = object.get("away").isNull() ? null : readMember(object.get("away").asObject(), invited, true, format == 3);
			MatchDocument.Lifecycle lifecycle = MatchDocument.Lifecycle.valueOf(object.get("lifecycle").asString());
			if (!"home".equals(home.role) || (away != null && !"away".equals(away.role))
				|| persistedVersion != (away == null ? 1 : lifecycle == MatchDocument.Lifecycle.AWAITING_SETUP ? 2 : lifecycle == MatchDocument.Lifecycle.ACTIVATED ? 3 : -1)
				|| lifecycle != (away == null ? MatchDocument.Lifecycle.WAITING_FOR_OPPONENT : persistedVersion == 2 ? MatchDocument.Lifecycle.AWAITING_SETUP : MatchDocument.Lifecycle.ACTIVATED)) throw new IllegalArgumentException();
			if (away != null && (!home.team.catalogVersion.equals(away.team.catalogVersion) || !home.team.presetId.equals(away.team.presetId)
				|| !home.team.presetVersion.equals(away.team.presetVersion) || !home.team.ruleset.equals(away.team.ruleset))) throw new IllegalArgumentException();
			JsonArray history = object.get("requests").asArray();
			if (history.size() != persistedVersion) throw new IllegalArgumentException();
			Map<String, MatchDocument.Request> requests = new LinkedHashMap<>();
			for (JsonValue value : history) {
				JsonObject request = value.asObject(); exact(request, "key", "fingerprint");
				String key = request.get("key").asString(), fingerprint = request.get("fingerprint").asString();
				int index = requests.size();
				String expectedOwner = index == 0 ? creator : index == 1 ? invited : null;
				String uuid = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
				boolean valid = index == 0 && key.matches(expectedOwner + "\n[A-Za-z0-9_-]{1,100}")
					&& fingerprint.matches("create\\|" + uuid + "\\|[1-9][0-9]*\\|" + invited)
					|| index == 1 && key.matches(expectedOwner + "\n[A-Za-z0-9_-]{1,100}")
					&& fingerprint.matches("join\\|" + id + "\\|1\\|" + uuid + "\\|[1-9][0-9]*")
					|| index == 2 && key.matches("(" + creator + "|" + invited + ")\n[A-Za-z0-9_-]{1,100}")
					&& fingerprint.equals("activate|" + id + "|2");
				if (!valid || requests.containsKey(key)) throw new IllegalArgumentException();
				requests.put(key, new MatchDocument.Request(fingerprint));
			}
			return computerIdentity(new MatchDocument(id, persistedVersion, invited, lifecycle, home, away, requests), computer);
		} catch (MatchService.Failure failure) { throw failure;
		} catch (RuntimeException failure) { throw new MatchService.Failure("SNAPSHOT_UNSUPPORTED"); }
	}

	private MatchDocument computerIdentity(MatchDocument document, ComputerCoach computer) {
		if (computer == null) return document;
		MatchDocument result = document.withComputer(computer);
		if (new ComputerOpponentService(null).coach(result) == null || !"BB2025".equals(document.home.team.ruleset))
			throw new IllegalArgumentException("Computer identity differs from frozen team");
		return result;
	}

	private MatchDocument decodeCompleted(JsonObject object, int persistedVersion, ComputerCoach computer, boolean deferValidation) {
		MatchDocument activated = completedPreparation(object, persistedVersion, computer);
		CompletedMatch completed = deferValidation ? new CompletedMatch(activated, object.get("completion").asObject())
			: new CompletedMatch(object.get("completion").asObject(), activated);
		return activated.completed(completed);
	}

	private MatchDocument completedPreparation(JsonObject object, int persistedVersion, ComputerCoach computer) {
		if (persistedVersion != 4) throw new IllegalArgumentException();
		exact(object, "formatVersion", "matchId", "documentVersion", "lifecycle", "invitation", "home", "away", "homeOwner", "requests", "completion");
		if (object.getInt("documentVersion", -1) != 4 || !"COMPLETED".equals(object.getString("lifecycle", null))) throw new IllegalArgumentException();
		JsonObject prior = new JsonObject();
		for (JsonObject.Member member : object) if (!"completion".equals(member.getName())) prior.add(member.getName(), member.getValue());
		prior.set("formatVersion", object.getInt("formatVersion", -1) == 4 ? 3 : 1); prior.set("documentVersion", 3); prior.set("lifecycle", "ACTIVATED");
		return computerIdentity(decode(prior, 3), computer);
	}

	/** Verifies the small, stable terminal envelope without interpreting game state. */
	void validateCompletion(CompletedMatch completed, MatchDocument document) {
		if (completed.validatedFor(completionScope(document))) return;
		try { validateCompletion(JsonObject.readFrom(completed.json()), document); }
		catch (RuntimeException failure) { throw new MatchService.Failure("REPLAY_UNSUPPORTED"); }
	}

	void validateCompletion(JsonObject artifact, MatchDocument document) {
		try {
			unique(artifact);
			int format = artifact.getInt("formatVersion", -1);
			if (format == 4) {
				exact(artifact, "formatVersion", "matchId", "finalRevision", "recordCount", "digest", "completedAt", "homeScore", "awayScore");
				int revision = artifact.get("finalRevision").asInt();
				if (!document.matchId.equals(artifact.getString("matchId", null)) || revision < 1
					|| artifact.get("recordCount").asInt() != Math.incrementExact(revision) || artifact.get("completedAt").asLong() < 0
					|| !artifact.get("digest").asString().matches("[0-9a-f]{64}")) throw new IllegalArgumentException();
				bounded(artifact.get("homeScore"), 0, 100);
				bounded(artifact.get("awayScore"), 0, 100);
				return;
			}
			if (format == 3) exact(artifact, "formatVersion", "engineVersion", "ruleset", "catalogVersion", "presetId", "presetVersion", "matchId", "homeScore", "awayScore", "finalRevision", "events", "transcript", "chat");
			else if (format == 2) exact(artifact, "formatVersion", "engineVersion", "ruleset", "catalogVersion", "presetId", "presetVersion", "matchId", "homeScore", "awayScore", "finalRevision", "events", "transcript");
			else exact(artifact, "formatVersion", "engineVersion", "ruleset", "catalogVersion", "presetId", "presetVersion", "matchId", "homeScore", "awayScore", "finalRevision", "events");
			if ((format != 1 && format != 2 && format != 3) || !CompletedMatch.ENGINE_VERSION.equals(artifact.getString("engineVersion", null))
				|| !"BB2025".equals(artifact.getString("ruleset", null)) || !document.matchId.equals(artifact.getString("matchId", null))
				|| !document.home.team.catalogVersion.equals(artifact.getString("catalogVersion", null)) || !document.home.team.presetId.equals(artifact.getString("presetId", null))
				|| !document.home.team.presetVersion.equals(artifact.getString("presetVersion", null))) throw new IllegalArgumentException();
			int home = artifact.getInt("homeScore", -1), away = artifact.getInt("awayScore", -1), finalRevision = artifact.getInt("finalRevision", -1);
			if (home < 0 || away < 0 || home > 100 || away > 100 || finalRevision < 0) throw new IllegalArgumentException();
			JsonArray events = artifact.get("events").asArray(); if (events.size() == 0 || events.size() > 8193) throw new IllegalArgumentException();
			int prior = -1;
			for (JsonValue value : events) {
				JsonObject event = value.asObject(); exact(event, "revision", "kind", "state"); int revision = event.getInt("revision", -1);
				if (revision != prior + 1 || revision > finalRevision || !("START".equals(event.getString("kind", null)) || "ACTION".equals(event.getString("kind", null)) || "SELECTION".equals(event.getString("kind", null)) || "TOUCHDOWN".equals(event.getString("kind", null)) || "HALFTIME".equals(event.getString("kind", null)) || "FULL_TIME".equals(event.getString("kind", null)))) throw new IllegalArgumentException(); prior = revision;
				JsonObject state = event.get("state").asObject();
				boolean versionedArt = state.get("projectionVersion") != null;
				if (versionedArt) {
					int version = state.getInt("projectionVersion", -1);
					if (version != 2 && version != 3 && version != 4) throw new IllegalArgumentException();
					if (version == 4) {
						exactPublicProjection(state, "projectionVersion", "half", "drive", "homeScore", "awayScore", "homeTurn", "awayTurn", "actions", "turn", "turnMode", "activePlayerId", "ball", "matchId", "revision", "callerRole", "phase", "actor", "prompt", "players", "weather", "homeRerolls", "awayRerolls", "homeTeamName", "awayTeamName", "homeResources", "awayResources");
						if (state.get("homeTeamArt") != null) {
							validateTeamArt(state.get("homeTeamArt"), document.home.team);
							validateTeamArt(state.get("awayTeamArt"), document.away.team);
						}
						String homeName = document.home.team.teamName.isEmpty() ? "Home" : document.home.team.teamName;
						String awayName = document.away.team.teamName.isEmpty() ? "Away" : document.away.team.teamName;
						if (!homeName.equals(state.getString("homeTeamName", null)) || !awayName.equals(state.getString("awayTeamName", null))) throw new IllegalArgumentException();
					} else exact(state, "projectionVersion", "half", "drive", "homeScore", "awayScore", "homeTurn", "awayTurn", "actions", "turn", "turnMode", "activePlayerId", "ball", "matchId", "revision", "callerRole", "phase", "actor", "prompt", "players", "weather", "homeRerolls", "awayRerolls");
				} else exact(state, "half", "drive", "homeScore", "awayScore", "homeTurn", "awayTurn", "actions", "turn", "turnMode", "activePlayerId", "ball", "matchId", "revision", "callerRole", "phase", "actor", "prompt", "players", "weather", "homeRerolls", "awayRerolls");
				if (state.get("actions").asArray().size() != 0 || !state.get("prompt").isNull() || !"home".equals(state.getString("callerRole", null)) || !document.matchId.equals(state.getString("matchId", null)) || state.getInt("revision", -1) != revision) throw new IllegalArgumentException();
                validateReplayState(state);
                if (event.toString().getBytes(StandardCharsets.UTF_8).length > 65536) throw new IllegalArgumentException();
			}
			JsonObject terminal = events.get(events.size() - 1).asObject().get("state").asObject();
			if (prior != finalRevision || !"FULL_TIME".equals(events.get(events.size() - 1).asObject().getString("kind", null)) || !"FULL_TIME".equals(terminal.getString("phase", null)) || terminal.getInt("homeScore", -1) != home || terminal.getInt("awayScore", -1) != away) throw new IllegalArgumentException();
			if (format == 2 || format == 3) {
				JsonObject transcript = artifact.get("transcript").asObject();
				if (new MatchTranscript(transcript).size() != events.size()) throw new IllegalArgumentException();
				JsonArray records = transcript.get("records").asArray();
				for (int index = 0; index < records.size(); index++) {
					JsonObject record = records.get(index).asObject();
					JsonObject event = events.get(index).asObject();
					if (!record.get("kind").equals(event.get("kind")) || !sameJson(record.get("state"), event.get("state"))) throw new IllegalArgumentException();
				}
			}
			if (format == 3) {
				MatchChat chat = new MatchChat(artifact.get("chat").asObject());
				JsonArray messages = chat.json().get("messages").asArray();
				for (JsonValue value : messages) if (value.asObject().getInt("revision", -1) > finalRevision)
					throw new IllegalArgumentException("Chat after final revision");
			}
		} catch (RuntimeException failure) { throw new MatchService.Failure("REPLAY_UNSUPPORTED"); }
	}

	/** Canonical equality for resident graphs whose object fields may have different insertion orders. */
	private boolean sameJson(JsonValue left, JsonValue right) {
		if (left == right) return true;
		if (left == null || right == null) return false;
		if (left.isObject() && right.isObject()) {
			if (left.asObject().size() != right.asObject().size()) return false;
			for (JsonObject.Member member : left.asObject()) if (!sameJson(member.getValue(), right.asObject().get(member.getName()))) return false;
			return true;
		}
		if (left.isArray() && right.isArray()) {
			if (left.asArray().size() != right.asArray().size()) return false;
			for (int index = 0; index < left.asArray().size(); index++) if (!sameJson(left.asArray().get(index), right.asArray().get(index))) return false;
			return true;
		}
		return left.equals(right);
	}

    private void validateReplayState(JsonObject state) {
        boolean detailsV4 = state.getInt("projectionVersion", 1) == 4;
        if (detailsV4) {
            shortText(state.get("homeTeamName")); shortText(state.get("awayTeamName"));
            for (String field : Arrays.asList("homeResources", "awayResources")) {
                JsonObject resources = state.get(field).asObject();
                if (resources.get("bribes") == null) exact(resources, "apothecaries", "assistantCoaches", "cheerleaders");
                else {
                    exact(resources, "apothecaries", "assistantCoaches", "cheerleaders", "bribes");
                    bounded(resources.get("bribes"), 0, 100);
                }
                bounded(resources.get("apothecaries"), 0, 20);
                bounded(resources.get("assistantCoaches"), 0, 20);
                bounded(resources.get("cheerleaders"), 0, 20);
            }
        }
        if (state.get("playerActionMenu") != null) {
            if (!detailsV4 || !"PLAY".equals(state.getString("phase", null))) throw new IllegalArgumentException();
            JsonArray menu = state.get("playerActionMenu").asArray();
            if (menu.size() > 1024) throw new IllegalArgumentException();
            Set<String> entries = new HashSet<>();
            Set<String> playerIds = new HashSet<>();
            for (JsonValue value : state.get("players").asArray()) playerIds.add(value.asObject().getString("id", ""));
            for (JsonValue value : menu) {
                JsonObject entry = value.asObject(); exact(entry, "playerId", "kind", "spent");
                String playerId = entry.getString("playerId", ""), kind = entry.getString("kind", "");
                if (!playerIds.contains(playerId) || kind.isEmpty() || kind.length() > 60
                    || !entries.add(playerId + "\n" + kind) || !entry.get("spent").isBoolean()) throw new IllegalArgumentException();
            }
        }
        if (state.get("activePlayerAction") != null) {
            if (!detailsV4) throw new IllegalArgumentException();
            shortText(state.get("activePlayerAction"));
        }
        for (String field : Arrays.asList("homeScore", "awayScore", "homeRerolls", "awayRerolls")) bounded(state.get(field), 0, 100);
        bounded(state.get("half"), 1, 2); bounded(state.get("drive"), 1, 100);
        bounded(state.get("homeTurn"), 0, 8); bounded(state.get("awayTurn"), 0, 8); bounded(state.get("turn"), 0, 8);
        if (!Arrays.asList("PRE_MATCH", "SETUP", "READY_FOR_KICKOFF", "PLAY", "FULL_TIME").contains(state.getString("phase", null))) throw new IllegalArgumentException();
        subject(state.get("actor")); shortText(state.get("turnMode")); shortText(state.get("weather"));
        if (!state.get("activePlayerId").isNull()) shortText(state.get("activePlayerId"));
        if (!state.get("ball").isNull()) {
            JsonObject ball = state.get("ball").asObject(); exact(ball, "x", "y");
            bounded(ball.get("x"), 0, 25); bounded(ball.get("y"), 0, 14);
        }
        JsonArray players = state.get("players").asArray(); if (players.size() > 32) throw new IllegalArgumentException();
        if (state.get("passing") != null) {
            if (!detailsV4 || !"PLAY".equals(state.getString("phase", null))) throw new IllegalArgumentException();
            JsonObject passing = state.get("passing").asObject();
            int version = passing.getInt("version", -1);
            if (version == 2) exact(passing, "version", "playerId", "from", "weatherPenalty", "rangeLimited", "ranges", "action", "targets");
            else exact(passing, "version", "playerId", "from", "weatherPenalty", "rangeLimited", "ranges");
            if (version != 1 && version != 2) throw new IllegalArgumentException();
            JsonObject from = passing.get("from").asObject(); exact(from, "x", "y");
            bounded(from.get("x"), 0, 25); bounded(from.get("y"), 0, 14);
            bounded(passing.get("weatherPenalty"), 0, 1); passing.get("rangeLimited").asBoolean();
            boolean found = false;
            for (JsonValue value : players) {
                JsonObject player = value.asObject();
                if (passing.get("playerId").equals(player.get("id")) && passing.get("playerId").equals(state.get("activePlayerId"))
                    && from.get("x").equals(player.get("x")) && from.get("y").equals(player.get("y"))) found = true;
            }
            JsonArray ranges = passing.get("ranges").asArray();
            if (!found || ranges.size() != 26) throw new IllegalArgumentException();
            for (JsonValue row : ranges) if (!row.asString().matches(version == 2 ? "[QS-]{15}" : "[QSLBR-]{15}")) throw new IllegalArgumentException();
            if (ranges.get(from.getInt("x", -1)).asString().charAt(from.getInt("y", -1)) != '-') throw new IllegalArgumentException();
            if (version == 2) {
                if (!Arrays.asList("throwTeamMate", "kickMateTo").contains(passing.getString("action", null))) throw new IllegalArgumentException();
                JsonArray targets = passing.get("targets").asArray();
                if (targets.size() != 26) throw new IllegalArgumentException();
                for (int x = 0; x < 26; x++) {
                    JsonArray row = targets.get(x).asArray();
                    if (row.size() != 15) throw new IllegalArgumentException();
                    for (int y = 0; y < 15; y++) {
                        JsonValue target = row.get(y);
                        if ((ranges.get(x).asString().charAt(y) == '-') != target.isNull()) throw new IllegalArgumentException();
                        if (!target.isNull()) bounded(target, 2, 64);
                    }
                }
            }
        }
        if (state.get("blockPreview") != null) {
            if (!detailsV4 || !"PLAY".equals(state.getString("phase", null))) throw new IllegalArgumentException();
            JsonObject preview = state.get("blockPreview").asObject();
            if (preview.get("multiple") == null) exact(preview, "version", "rolls");
            else exact(preview, "version", "rolls", "multiple");
            if (preview.getInt("version", -1) != 1) throw new IllegalArgumentException();
            JsonArray rolls = preview.get("rolls").asArray();
            if (rolls.isEmpty() && preview.get("multiple") == null || rolls.size() > 256) throw new IllegalArgumentException();
            Set<String> pairs = new HashSet<>();
            for (JsonValue item : rolls) {
                JsonObject roll = item.asObject();
                if (roll.get("highlight") == null) exact(roll, "playerId", "targetPlayerId", "dice");
                else {
                    exact(roll, "playerId", "targetPlayerId", "dice", "highlight");
                    new BlockHighlightJson().highlight(roll.get("highlight").asObject());
                }
                shortText(roll.get("playerId")); shortText(roll.get("targetPlayerId"));
                int dice = roll.get("dice").asInt();
                if (dice != 1 && dice != 2 && dice != 3 && dice != -2 && dice != -3
                    || !pairs.add(roll.getString("playerId", "") + "\n" + roll.getString("targetPlayerId", "")))
                    throw new IllegalArgumentException();
            }
            if (preview.get("multiple") != null) {
                JsonArray multiple = preview.get("multiple").asArray();
                if (multiple.isEmpty() || multiple.size() > 120) throw new IllegalArgumentException();
                Set<String> options = new HashSet<>();
                for (JsonValue item : multiple) {
                    JsonObject option = item.asObject(); exact(option, "actionId", "context"); shortText(option.get("actionId"));
                    if (!options.add(option.getString("actionId", ""))) throw new IllegalArgumentException();
                    new BlockHighlightJson().context(option.get("context").asObject(), state.get("players").asArray());
                }
            }
        }
        if (state.get("blockContext") != null) {
            if (!detailsV4 || !"PLAY".equals(state.getString("phase", null))) throw new IllegalArgumentException();
            new BlockHighlightJson().context(state.get("blockContext").asObject(), state.get("players").asArray());
        }
        if (state.get("kickoff") != null) {
            if (!detailsV4 || !"PLAY".equals(state.getString("phase", null))) throw new IllegalArgumentException();
            JsonObject kickoff = state.get("kickoff").asObject();
            if (kickoff.get("participantIds") == null) exact(kickoff, "version", "event", "actor", "stage", "allowed", "completed", "selected");
            else {
                exact(kickoff, "version", "event", "actor", "stage", "allowed", "completed", "selected", "participantIds");
                JsonArray ids = kickoff.get("participantIds").asArray();
                if (ids.size() > 16) throw new IllegalArgumentException();
                java.util.Set<String> unique = new java.util.HashSet<>();
                for (JsonValue id : ids) {
                    shortText(id);
                    if (!unique.add(id.asString())) throw new IllegalArgumentException();
                }
            }
            if (kickoff.getInt("version", -1) != 1
                || !Arrays.asList("HIGH_KICK", "SOLID_DEFENCE", "QUICK_SNAP", "CHARGE").contains(kickoff.getString("event", null))
                || !("home".equals(kickoff.getString("actor", null)) || "away".equals(kickoff.getString("actor", null)))
                || !Arrays.asList("selection", "movement").contains(kickoff.getString("stage", null))) throw new IllegalArgumentException();
            bounded(kickoff.get("allowed"), 0, 16);
            bounded(kickoff.get("completed"), 0, 16);
            bounded(kickoff.get("selected"), 0, 16);
        }
        if (state.get("driveTracker") != null) {
            if (!detailsV4 || "PRE_MATCH".equals(state.getString("phase", null))
                || "FULL_TIME".equals(state.getString("phase", null))) throw new IllegalArgumentException();
            JsonObject tracker = state.get("driveTracker").asObject();
            exact(tracker, "version", "receivingRole", "phase", "secretWeapons", "knockouts", "event", "eventComplete");
            if (tracker.getInt("version", -1) != 1
                || !("home".equals(tracker.getString("receivingRole", null)) || "away".equals(tracker.getString("receivingRole", null)))
                || !Arrays.asList("KICKING_SETUP", "RECEIVING_SETUP", "KICK_TARGET", "KICKOFF")
                    .contains(tracker.getString("phase", null))) throw new IllegalArgumentException();
            String trackerPhase = tracker.getString("phase", null), publicPhase = state.getString("phase", null);
            if (!("SETUP".equals(publicPhase) && ("KICKING_SETUP".equals(trackerPhase) || "RECEIVING_SETUP".equals(trackerPhase))
                || "READY_FOR_KICKOFF".equals(publicPhase) && "KICK_TARGET".equals(trackerPhase)
                || "PLAY".equals(publicPhase) && "KICKOFF".equals(trackerPhase))) throw new IllegalArgumentException();
            tracker.get("secretWeapons").asBoolean(); tracker.get("knockouts").asBoolean();
            boolean complete = tracker.get("eventComplete").asBoolean();
            if (tracker.get("event").isNull()) {
                if (complete) throw new IllegalArgumentException();
            } else if (!Arrays.asList("HIGH_KICK", "SOLID_DEFENCE", "QUICK_SNAP", "CHARGE")
                .contains(tracker.getString("event", null)) || !"KICKOFF".equals(tracker.getString("phase", null)))
                throw new IllegalArgumentException();
        }
        if (state.get("kickPreview") != null) {
            if (!detailsV4) throw new IllegalArgumentException();
            JsonObject preview = state.get("kickPreview").asObject(); exact(preview, "deviation", "withKick");
            for (String key : new String[] {"deviation", "withKick"}) {
                JsonObject square = preview.get(key).asObject(); exact(square, "x", "y");
                int x = square.getInt("x", -100), y = square.getInt("y", -100);
                if (x < -6 || x > 31 || y < -6 || y > 20) throw new IllegalArgumentException();
            }
        }
        if (state.get("ballState") != null) {
            if (!detailsV4) throw new IllegalArgumentException();
            JsonObject ballState = state.get("ballState").asObject(); exact(ballState, "version", "carrierPlayerId", "inPlay", "moving");
            if (ballState.getInt("version", -1) != 1) throw new IllegalArgumentException();
            boolean inPlay = ballState.get("inPlay").asBoolean(), moving = ballState.get("moving").asBoolean();
            if (!ballState.get("carrierPlayerId").isNull()) {
                if (!inPlay || moving) throw new IllegalArgumentException();
                String carrier = ballState.get("carrierPlayerId").asString(); shortText(ballState.get("carrierPlayerId"));
                JsonObject ball = state.get("ball").asObject();
                boolean found = false;
                for (JsonValue value : players) {
                    JsonObject player = value.asObject();
                    if (carrier.equals(player.getString("id", null)) && ball.get("x").equals(player.get("x")) && ball.get("y").equals(player.get("y"))) found = true;
                }
                if (!found) throw new IllegalArgumentException();
            }
        }
        if (state.get("movementForecast") != null) {
            if (!detailsV4 || !"PLAY".equals(state.getString("phase", null))) throw new IllegalArgumentException();
            JsonObject forecast = state.get("movementForecast").asObject(); exact(forecast, "version", "playerId", "steps");
            int forecastVersion = forecast.getInt("version", -1);
            if ((forecastVersion != 1 && forecastVersion != 2) || !forecast.get("playerId").equals(state.get("activePlayerId"))) throw new IllegalArgumentException();
            JsonObject mover = null;
            for (JsonValue value : players) if (value.asObject().get("id").equals(forecast.get("playerId"))) mover = value.asObject();
            if (mover == null || mover.get("x").isNull()) throw new IllegalArgumentException();
            JsonArray steps = forecast.get("steps").asArray();
            if (steps.size() < 1 || steps.size() > (forecastVersion == 2 ? 24 : 8)) throw new IllegalArgumentException();
            Set<String> squares = new HashSet<>();
            for (JsonValue value : steps) {
                JsonObject step = value.asObject();
                if (forecastVersion == 2) { exact(step, "x", "y", "dodge", "rush", "dodgeModifier", "reactions", "checks"); movementChecks(step.get("checks")); }
                else exact(step, "x", "y", "dodge", "rush", "dodgeModifier", "reactions");
                bounded(step.get("x"), 0, 25); bounded(step.get("y"), 0, 14);
                bounded(step.get("dodge"), 0, 6); bounded(step.get("rush"), 0, 6); bounded(step.get("dodgeModifier"), -64, 64);
                int x = step.getInt("x", -1), y = step.getInt("y", -1);
                if (!squares.add(x + ":" + y)) throw new IllegalArgumentException();
                int distance = Math.max(Math.abs(x - mover.getInt("x", -1)), Math.abs(y - mover.getInt("y", -1)));
                boolean offered = false;
                for (JsonValue option : state.get("actions").asArray()) {
                    JsonObject action = option.asObject();
                    boolean jumping = forecastVersion == 2 && "jump".equals(action.getString("kind", null));
                    if (("move".equals(action.getString("kind", null)) || jumping) && distance == (jumping ? 2 : 1)
                        && forecast.get("playerId").equals(action.get("sourcePlayerId"))
                        && action.get("target").isObject() && step.get("x").equals(action.get("target").asObject().get("x"))
                        && step.get("y").equals(action.get("target").asObject().get("y"))) {
                        boolean jumpCheck = forecastVersion == 2 && step.get("checks").asArray().values().stream()
                            .anyMatch(check -> "Jump".equals(check.asObject().getString("name", null)));
                        if (jumping != jumpCheck) throw new IllegalArgumentException();
                        offered = true;
                    }
                }
                if (!offered) throw new IllegalArgumentException();
                JsonArray reactions = step.get("reactions").asArray();
                if (reactions.size() > 3) throw new IllegalArgumentException();
                for (JsonValue reaction : reactions) if (!Arrays.asList("Diving Tackle", "Tentacles", "Shadowing").contains(reaction.asString())) throw new IllegalArgumentException();
                if (forecastVersion == 2) {
                    Set<String> names = new HashSet<>(), possible = new HashSet<>();
                    for (JsonValue item : step.get("checks").asArray()) {
                        JsonObject check = item.asObject(); names.add(check.getString("name", null));
                        if ("possible".equals(check.getString("condition", null))) possible.add(check.getString("name", null));
                    }
                    Set<String> reactionNames = new HashSet<>(); for (JsonValue reaction : reactions) reactionNames.add(reaction.asString());
                    if (!possible.equals(reactionNames) || reactionNames.size() != reactions.size()
                        || (names.contains("Pickup") && names.contains("Ball scatter"))
                        || (names.contains("Jump") && (step.getInt("dodge", -1) != 0 || step.getInt("dodgeModifier", -1) != 0))
                        || (names.contains("Steady Footing") && step.getInt("dodge", 0) == 0 && step.getInt("rush", 0) == 0 && !names.contains("Jump"))) throw new IllegalArgumentException();
                    if (names.contains("Pickup") || names.contains("Ball scatter")) {
                        JsonObject ball = state.get("ball").asObject(), flags = state.get("ballState").asObject();
                        if (!step.get("x").equals(ball.get("x")) || !step.get("y").equals(ball.get("y"))
                            || !flags.getBoolean("inPlay", false) || !flags.getBoolean("moving", false)) throw new IllegalArgumentException();
                    }
                }
            }
        }
        Set<String> ids = new HashSet<>();
        for (JsonValue value : players) {
			JsonObject player = value.asObject();
			if (state.get("projectionVersion") != null) {
				if (detailsV4) {
					List<String> fields = new ArrayList<>(Arrays.asList("id", "name", "slot", "art", "role", "state", "x", "y", "number", "position", "ma", "st", "ag", "pa", "av", "skills", "offPitch"));
					if (player.get("status") != null) {
						fields.add("status");
						shortText(player.get("status"));
					}
					if (player.get("positionRace") != null || player.get("positionRole") != null) {
						fields.add("positionRace"); fields.add("positionRole");
						shortText(player.get("positionRace")); shortText(player.get("positionRole"));
					}
					if (player.get("skillMarkers") != null) fields.add("skillMarkers");
					if (player.get("conditions") != null) {
						fields.add("conditions");
						JsonArray conditions = player.get("conditions").asArray();
						if (conditions.size() > 6) throw new IllegalArgumentException();
						Set<String> uniqueConditions = new HashSet<>();
						for (JsonValue condition : conditions) {
							String kind = condition.asString();
							if (!Arrays.asList("distracted", "chomped", "rooted", "dodgySnack", "greasyCleats", "eyeGouged").contains(kind)
								|| !uniqueConditions.add(kind)) throw new IllegalArgumentException();
						}
					}
					if (player.get("limitedAction") != null) {
						fields.add("limitedAction");
						if (!Arrays.asList("blitz", "pass", "handOff", "foul", "bomb", "throwMate", "kickMate", "punt", "secure")
							.contains(player.get("limitedAction").asString()) || player.get("x").isNull()
							|| !"PLAY".equals(state.getString("phase", null))) throw new IllegalArgumentException();
					}
					exact(player, fields.toArray(new String[0]));
					bounded(player.get("number"), 1, 99); shortText(player.get("position"));
					for (String stat : Arrays.asList("ma", "st", "ag", "pa", "av")) bounded(player.get(stat), 0, 30);
					JsonArray skills = player.get("skills").asArray(); if (skills.size() > 64) throw new IllegalArgumentException();
					for (JsonValue skill : skills) shortText(skill);
					if (player.get("skillMarkers") != null) {
						validateSkillMarkers(player.get("skillMarkers").asObject());
					}
					String offPitch = player.getString("offPitch", null);
					if (!Arrays.asList("pitch", "reserve", "knockedOut", "casualty", "sentOff", "other").contains(offPitch)
						|| player.get("x").isNull() == "pitch".equals(offPitch)) throw new IllegalArgumentException();
				} else exact(player, "id", "name", "slot", "art", "role", "state", "x", "y");
				if (!player.get("art").isNull()) {
					JsonObject art = player.get("art").asObject(); exact(art, "rosterId", "positionId");
					shortText(art.get("rosterId")); shortText(art.get("positionId"));
					if (art.getString("rosterId", "").length() > 60 || art.getString("positionId", "").length() > 60) throw new IllegalArgumentException();
				}
			} else exact(player, "id", "name", "slot", "role", "state", "x", "y");
            shortText(player.get("id")); shortText(player.get("name")); shortText(player.get("state"));
            if (!ids.add(player.get("id").asString())) throw new IllegalArgumentException();
            bounded(player.get("slot"), 1, 16); subject(player.get("role"));
            if (player.get("x").isNull() != player.get("y").isNull()) throw new IllegalArgumentException();
            if (!player.get("x").isNull()) { bounded(player.get("x"), 0, 25); bounded(player.get("y"), 0, 14); }
        }
    }
    private void validateSkillMarkers(JsonObject markers) {
        exact(markers, "version", "entries", "details");
        if (markers.getInt("version", -1) != 1 || markers.get("entries").asArray().size() > 108
            || markers.get("details").asArray().size() > 128) throw new IllegalArgumentException();
        Set<String> ids = new HashSet<>();
        for (JsonValue value : markers.get("entries").asArray()) {
            JsonObject entry = value.asObject(); exact(entry, "id", "category", "origin");
            SkillDefinitions.Definition definition =
                SkillDefinitions.forId(entry.getString("id", null));
            if (definition == null || !ids.add(definition.id) || !definition.category.name().equals(entry.getString("category", null))
                || !Arrays.asList("base", "acquired").contains(entry.getString("origin", null))) throw new IllegalArgumentException();
        }
        for (JsonValue detail : markers.get("details").asArray())
            if (detail.asString().isEmpty() || detail.asString().length() > 300) throw new IllegalArgumentException();
    }

	private void shortText(JsonValue value) {
        String text = value.asString(); if (text.isEmpty() || text.length() > 100) throw new IllegalArgumentException();
    }
    private void bounded(JsonValue value, int min, int max) {
        int number = value.asInt(); if (number < min || number > max) throw new IllegalArgumentException();
    }

	private MatchDocument.Member readMember(JsonObject object, String owner, boolean away, boolean named) {
        object = JsonObject.readFrom(object.toString());
        TeamColors colors = object.get("colors") == null ? null : new TeamColorPalette().decode(object.get("colors").asObject());
        object.remove("colors");
        TeamFormations.FormationSet formations = object.get("formations") == null ? null : new TeamFormations().decode(object.get("formations").asObject());
        object.remove("formations");
		String coachName = null;
		if (away && object.get("coachName") != null) {
			coachName = object.get("coachName").asString();
			if (!plainName(coachName, 100)) throw new IllegalArgumentException();
			object.remove("coachName");
		}
		if (away) {
			if (named) exact(object, "role", "sourceTeamId", "sourceDocumentVersion", "ruleset", "catalogVersion", "rosterId", "presetId", "presetVersion", "teamName", "validation", "roster", "resolvedCatalog", "owner");
			else exact(object, "role", "sourceTeamId", "sourceDocumentVersion", "ruleset", "catalogVersion", "rosterId", "presetId", "presetVersion", "validation", "roster", "resolvedCatalog", "owner");
			if (!owner.equals(subject(object.get("owner")))) throw new IllegalArgumentException();
		} else if (named) exact(object, "role", "sourceTeamId", "sourceDocumentVersion", "ruleset", "catalogVersion", "rosterId", "presetId", "presetVersion", "teamName", "validation", "roster", "resolvedCatalog");
		else exact(object, "role", "sourceTeamId", "sourceDocumentVersion", "ruleset", "catalogVersion", "rosterId", "presetId", "presetVersion", "validation", "roster", "resolvedCatalog");
		String teamName = named ? object.get("teamName").asString() : "";
		if (named && !plainName(teamName, 50)) throw new IllegalArgumentException();
		String ruleset = object.get("ruleset").asString(), catalogVersion = object.get("catalogVersion").asString();
		String rosterId = object.get("rosterId").asString(), presetId = object.get("presetId").asString(), presetVersion = object.get("presetVersion").asString();
		boolean current = RosterCatalog.VERSION.equals(catalogVersion) && RosterCatalog.supports(rosterId) && RosterCatalog.PRESET.equals(presetId);
		boolean historicalHuman = "human".equals(rosterId) && "human-exhibition-1150".equals(presetId)
			&& (RosterCatalog.HUMAN_SKILLS_VERSION.equals(catalogVersion) || RosterCatalog.PREVIOUS_VERSION.equals(catalogVersion) || RosterCatalog.LEGACY_VERSION.equals(catalogVersion));
		if (!"BB2025".equals(ruleset) || !(current || historicalHuman) || !catalogVersion.equals(presetVersion)) throw new IllegalArgumentException();
		JsonObject resolved = object.get("resolvedCatalog").asObject();
		checkCatalog(resolved, catalogVersion, rosterId, presetId);
		JsonObject validation = object.get("validation").asObject(); exact(validation, "valid", "total", "budget", "skillPoints", "messages");
		if (!validation.get("valid").asBoolean() || validation.get("messages").asArray().size() != 0) throw new IllegalArgumentException();
		int total = amount(validation.get("total")), budget = amount(validation.get("budget")), points = amount(validation.get("skillPoints"));
		if (total > budget || budget != resolved.get("budget").asInt() || points > resolved.get("skillPoints").asInt()) throw new IllegalArgumentException();
		JsonObject roster = object.get("roster").asObject(); exact(roster, "captainId", "resources", "players");
		String captain = roster.get("captainId").isNull() ? null : identifier(roster.get("captainId"));
		JsonObject resources = roster.get("resources").asObject(); exact(resources, "rerolls", "assistantCoaches", "cheerleaders", "apothecary", "dedicatedFans");
		Map<String, Integer> quantities = new LinkedHashMap<>();
		for (String key : resources.names()) {
			int value = amount(resources.get(key));
			if (value > find(resolved.get("resources").asArray(), key).get("maximum").asInt()) throw new IllegalArgumentException();
			quantities.put(key, value);
		}
		JsonArray selections = roster.get("players").asArray();
		if (selections.size() < resolved.get("minPlayers").asInt() || selections.size() > resolved.get("maxPlayers").asInt()) throw new IllegalArgumentException();
		List<FrozenTeam.Player> players = new ArrayList<>(); Set<String> ids = new HashSet<>(); Set<Integer> slots = new HashSet<>(), jerseys = new HashSet<>();
		for (JsonValue value : selections) {
			JsonObject player = value.asObject();
			if (named) exact(player, "id", "slot", "jerseyNumber", "playerName", "positionId", "skillIds", "position");
			else exact(player, "id", "slot", "positionId", "skillIds", "position");
			String playerId = identifier(player.get("id")), positionId = identifier(player.get("positionId"));
			int jersey = named ? player.get("jerseyNumber").asInt() : 0;
			String playerName = named ? player.get("playerName").asString() : "";
			if (named && (jersey < 1 || jersey > 99 || !jerseys.add(jersey) || !plainName(playerName, 30))) throw new IllegalArgumentException();
			int slot = positive(player.get("slot"));
			if (slot > 16 || !ids.add(playerId) || !slots.add(slot)) throw new IllegalArgumentException();
			List<String> skills = strings(player.get("skillIds").asArray());
			if (skills.size() > 1) throw new IllegalArgumentException();
			for (String skill : skills) if (!find(resolved.get("skills").asArray(), skill).get("selectable").asBoolean()) throw new IllegalArgumentException();
			JsonObject position = player.get("position").asObject();
			exact(position, "name", "role", "race", "maximum", "cost", "ma", "st", "ag", "pa", "av", "primary", "secondary", "baseSkillIds", "parameters");
			JsonObject catalogPosition = find(resolved.get("positions").asArray(), positionId);
			for (String key : new String[] { "name", "role", "race", "maximum", "cost", "ma", "st", "ag", "pa", "av", "primary", "secondary" })
				if (!position.get(key).equals(catalogPosition.get(key))) throw new IllegalArgumentException();
			List<String> base = strings(position.get("baseSkillIds").asArray());
			Map<String, Integer> parameters = new LinkedHashMap<>();
			for (JsonValue skill : catalogPosition.get("baseSkills").asArray()) parameters.put(skill.asObject().get("id").asString(), skill.asObject().get("value").asInt());
			if (!base.equals(new ArrayList<>(parameters.keySet()))) throw new IllegalArgumentException();
			JsonObject suppliedParameters = position.get("parameters").asObject();
			if (!suppliedParameters.names().equals(new ArrayList<>(parameters.keySet()))) throw new IllegalArgumentException();
			for (String key : parameters.keySet()) if (parameters.get(key) != suppliedParameters.get(key).asInt()) throw new IllegalArgumentException();
			players.add(new FrozenTeam.Player(playerId, slot, jersey, playerName, positionId, skills, base, position.get("name").asString(), position.get("role").asString(),
				position.get("race").asString(), position.get("primary").asString(), position.get("secondary").asString(), amount(position.get("maximum")),
				amount(position.get("cost")), amount(position.get("ma")), amount(position.get("st")), amount(position.get("ag")), amount(position.get("pa")), amount(position.get("av")), parameters));
		}
		if (captain != null && !ids.contains(captain)) throw new IllegalArgumentException();
		FrozenTeam team = new FrozenTeam(uuid(object.get("sourceTeamId")), positive(object.get("sourceDocumentVersion")), owner, ruleset,
			catalogVersion, rosterId, presetId, presetVersion, captain, teamName, total, budget, points, players, quantities, resolved.toString(), coachName, colors, formations);
		verifyFrozenEvaluation(team, resolved);
		return new MatchDocument.Member(object.get("role").asString(), owner, team);
	}
	private boolean plainName(String name, int maximum) {
		if (name == null || !name.equals(Normalizer.normalize(name.trim(), Normalizer.Form.NFC))
			|| name.codePointCount(0, name.length()) < 1 || name.codePointCount(0, name.length()) > maximum) return false;
		for (int i = 0; i < name.length();) {
			int point = name.codePointAt(i);
			if (Character.isISOControl(point)) return false;
			i += Character.charCount(point);
		}
		return true;
	}

	/** Verify stored acceptance against stored facts, without reading or adopting a current catalog. */
	private void verifyFrozenEvaluation(FrozenTeam team, JsonObject catalog) {
		JsonObject policy = catalog.get("validationPolicy").asObject();
		Map<String, Integer> counts = new LinkedHashMap<>(), elites = new LinkedHashMap<>();
		long total = 0; int points = 0, secondary = 0;
		for (FrozenTeam.Player player : team.players) {
			if (!player.id.matches("[A-Za-z0-9_-]{1,40}")) throw new IllegalArgumentException();
			JsonObject position = find(catalog.get("positions").asArray(), player.positionId);
			int count = counts.getOrDefault(player.positionId, 0) + 1; counts.put(player.positionId, count);
			if (count > player.maximum || player.skillIds.size() > policy.get("maximumPurchasesPerPlayer").asInt()) throw new IllegalArgumentException();
			total += player.cost;
			boolean captain = player.id.equals(team.captainId);
			if (captain && !position.get("canCaptain").asBoolean()) throw new IllegalArgumentException();
			for (String id : player.skillIds) {
				JsonObject skill = find(catalog.get("skills").asArray(), id); String category = skill.get("category").asString();
				boolean primary = player.primary.contains(category);
				if (!skill.get("selectable").asBoolean() || (!primary && !player.secondary.contains(category))
					|| player.baseSkillIds.contains(id) || (captain && policy.get("captainSkillId").asString().equals(id))) throw new IllegalArgumentException();
				points += policy.get(primary ? "primarySkillPoints" : "secondarySkillPoints").asInt();
				total += policy.get("purchasedSkillGold").asInt();
				if (!primary) secondary++;
				if (skill.get("elite").asBoolean()) {
					int copies = elites.getOrDefault(id, 0) + 1; elites.put(id, copies);
					if (copies > catalog.get("maxElite").asInt()) throw new IllegalArgumentException();
				}
			}
		}
		for (Map.Entry<String, Integer> resource : team.resources.entrySet())
			total += (long) resource.getValue() * find(catalog.get("resources").asArray(), resource.getKey()).get("cost").asInt();
		if (total != team.total || points != team.skillPoints || secondary > catalog.get("maxSecondary").asInt()) throw new IllegalArgumentException();
	}

	private void checkCatalog(JsonObject catalog, String version, String roster, String preset) {
		exact(catalog, "version", "type", "requestId", "catalogVersion", "ruleset", "rosterId", "name", "presetId", "budget", "minPlayers", "maxPlayers", "skillPoints", "maxSecondary", "maxElite", "league", "specialRule", "positions", "skills", "resources", "unsupported", "validationPolicy");
		JsonObject policy = catalog.get("validationPolicy").asObject();
		exact(policy, "formatVersion", "primarySkillPoints", "secondarySkillPoints", "maximumPurchasesPerPlayer", "purchasedSkillGold", "captainSkillId", "captainGold", "captainSkillPoints", "unspentBudgetLost");
		if (policy.get("formatVersion").asInt() != 1 || policy.get("primarySkillPoints").asInt() != 1 || policy.get("secondarySkillPoints").asInt() != 2
			|| policy.get("maximumPurchasesPerPlayer").asInt() != 1 || policy.get("purchasedSkillGold").asInt() != 0
			|| !"pro".equals(policy.get("captainSkillId").asString()) || policy.get("captainGold").asInt() != 0 || policy.get("captainSkillPoints").asInt() != 0
			|| !policy.get("unspentBudgetLost").asBoolean()) throw new IllegalArgumentException();
		if (catalog.get("version").asInt() != 1 || !"catalog".equals(catalog.get("type").asString()) || !catalog.get("requestId").isNull()
			|| !version.equals(catalog.get("catalogVersion").asString()) || !"BB2025".equals(catalog.get("ruleset").asString())
			|| !roster.equals(catalog.get("rosterId").asString()) || !preset.equals(catalog.get("presetId").asString())) throw new IllegalArgumentException();
		for (String key : new String[] { "budget", "minPlayers", "maxPlayers", "skillPoints", "maxSecondary", "maxElite" }) amount(catalog.get(key));
		for (String key : new String[] { "name", "league", "specialRule", "unsupported" }) catalog.get(key).asString();
		Set<String> supported = new HashSet<>(Arrays.asList("block", "dodge", "catch", "pass", "sure-hands", "tackle", "pro", "right-stuff", "stunty", "bone-head", "loner", "mighty-blow", "thick-skull", "throw-team-mate"));
		if (RosterCatalog.PREVIOUS_VERSION.equals(version)) supported.addAll(Arrays.asList("guard", "wrestle", "sidestep", "sure-feet"));
		if (RosterCatalog.VERSION.equals(version) || RosterCatalog.HUMAN_SKILLS_VERSION.equals(version)) {
			supported.clear();
			supported.addAll(SkillDefinitions.all().keySet());
		}
		Set<String> skillIds = new HashSet<>();
		for (JsonValue value : catalog.get("skills").asArray()) {
			JsonObject skill = value.asObject(); exact(skill, "id", "name", "category", "selectable", "elite");
			String id = identifier(skill.get("id")); if (!supported.contains(id) || !skillIds.add(id)) throw new IllegalArgumentException();
			skill.get("name").asString(); skill.get("category").asString(); skill.get("selectable").asBoolean(); skill.get("elite").asBoolean();
			if (RosterCatalog.VERSION.equals(version) || RosterCatalog.HUMAN_SKILLS_VERSION.equals(version)) {
				SkillDefinitions.Definition definition = SkillDefinitions.forId(id);
				String category = definition.category == SkillCategory.TRAIT ? "T" : definition.category.name().substring(0, 1);
				if (!definition.name.equals(skill.get("name").asString()) || !category.equals(skill.get("category").asString())
					|| (definition.category != SkillCategory.TRAIT) != skill.get("selectable").asBoolean()
					|| definition.elite != skill.get("elite").asBoolean()) throw new IllegalArgumentException();
			}
		}
		if (!skillIds.equals(supported)) throw new IllegalArgumentException();
		Set<String> positionIds = new HashSet<>();
		for (JsonValue value : catalog.get("positions").asArray()) {
			JsonObject position = value.asObject(); exact(position, "id", "name", "maximum", "cost", "ma", "st", "ag", "pa", "av", "role", "race", "primary", "secondary", "baseSkills", "canCaptain");
			if (!positionIds.add(identifier(position.get("id")))) throw new IllegalArgumentException();
			for (String key : new String[] { "name", "role", "race", "primary", "secondary" }) position.get(key).asString();
			for (String key : new String[] { "maximum", "cost", "ma", "st", "ag", "pa", "av" }) amount(position.get(key));
			position.get("canCaptain").asBoolean(); Set<String> bases = new HashSet<>();
			for (JsonValue base : position.get("baseSkills").asArray()) {
				JsonObject skill = base.asObject(); exact(skill, "id", "value"); String id = identifier(skill.get("id"));
				if (!supported.contains(id) || !bases.add(id) || skill.get("value").asInt() != ("loner".equals(id) ? "orc".equals(roster) ? 4 : 3 : "mighty-blow".equals(id) ? 1 : 0)) throw new IllegalArgumentException();
			}
		}
		Set<String> expectedPositions = "orc".equals(roster)
			? new HashSet<>(Arrays.asList("orc-lineman", "goblin-lineman", "orc-thrower", "orc-blitzer", "big-un-blocker", "troll"))
			: new HashSet<>(Arrays.asList("lineman", "halfling", "catcher", "thrower", "blitzer", "ogre"));
		if (!positionIds.equals(expectedPositions)) throw new IllegalArgumentException();
		Set<String> resourceIds = new HashSet<>();
		for (JsonValue value : catalog.get("resources").asArray()) {
			JsonObject resource = value.asObject(); exact(resource, "id", "name", "cost", "maximum");
			if (!resourceIds.add(identifier(resource.get("id")))) throw new IllegalArgumentException();
			resource.get("name").asString(); amount(resource.get("cost")); amount(resource.get("maximum"));
		}
		if (!resourceIds.equals(new HashSet<>(Arrays.asList("rerolls", "assistantCoaches", "cheerleaders", "apothecary", "dedicatedFans")))) throw new IllegalArgumentException();
	}

	public JsonObject publicDocument(MatchDocument document) {
		return new JsonObject().add("formatVersion", document.home.team.teamName.isEmpty()
			? document.lifecycle == MatchDocument.Lifecycle.COMPLETED ? 2 : 1
			: document.lifecycle == MatchDocument.Lifecycle.COMPLETED ? 4 : 3).add("matchId", document.matchId).add("documentVersion", document.documentVersion)
			.add("lifecycle", document.lifecycle.name()).add("invitation", new JsonObject().add("intendedOpponent", document.intendedOpponent))
			.add("home", member(document.home)).add("away", document.away == null ? JsonValue.NULL : member(document.away));
	}
	private JsonObject member(MatchDocument.Member member) {
		FrozenTeam team = member.team; JsonArray players = new JsonArray();
		for (FrozenTeam.Player player : team.players) {
			JsonObject parameters = new JsonObject(); for (Map.Entry<String, Integer> parameter : player.parameters.entrySet()) parameters.add(parameter.getKey(), parameter.getValue());
			JsonObject position = new JsonObject().add("name", player.name).add("role", player.role).add("race", player.race).add("maximum", player.maximum)
				.add("cost", player.cost).add("ma", player.ma).add("st", player.st).add("ag", player.ag).add("pa", player.pa).add("av", player.av)
				.add("primary", player.primary).add("secondary", player.secondary).add("baseSkillIds", array(player.baseSkillIds)).add("parameters", parameters);
			JsonObject choice = new JsonObject().add("id", player.id).add("slot", player.slot).add("positionId", player.positionId).add("skillIds", array(player.skillIds)).add("position", position);
			if (!team.teamName.isEmpty()) choice.add("jerseyNumber", player.jerseyNumber).add("playerName", player.playerName);
			players.add(choice);
		}
		JsonObject resources = new JsonObject(); for (Map.Entry<String, Integer> resource : team.resources.entrySet()) resources.add(resource.getKey(), resource.getValue());
		JsonObject result = new JsonObject().add("role", member.role).add("sourceTeamId", team.sourceTeamId).add("sourceDocumentVersion", team.sourceDocumentVersion)
			.add("ruleset", team.ruleset).add("catalogVersion", team.catalogVersion).add("rosterId", team.rosterId).add("presetId", team.presetId).add("presetVersion", team.presetVersion)
			.add("validation", new JsonObject().add("valid", true).add("total", team.total).add("budget", team.budget).add("skillPoints", team.skillPoints).add("messages", new JsonArray()))
			.add("roster", new JsonObject().add("captainId", team.captainId).add("resources", resources).add("players", players));
		if (!team.teamName.isEmpty()) result.add("teamName", team.teamName);
		if (team.colors != null) result.add("colors", team.colors.encode());
		return result;
	}
	private JsonObject response(String id, String code, boolean duplicate, String role, JsonObject document, String recovery) {
		return new JsonObject().add("version", 1).add("type", "preparedMatch").add("requestId", id).add("code", code).add("duplicate", duplicate)
			.add("callerRole", role).add("document", document == null ? JsonValue.NULL : document).add("recoveryMatchId", recovery);
	}
	private String role(MatchDocument document, String owner) { return owner.equals(document.home.owner) ? "home" : document.away != null && owner.equals(document.away.owner) ? "away" : null; }
	private JsonObject find(JsonArray array, String id) { for (JsonValue value : array) if (id.equals(value.asObject().getString("id", null))) return value.asObject(); throw new IllegalArgumentException(); }
	private JsonArray array(List<String> values) { JsonArray result = new JsonArray(); for (String value : values) result.add(value); return result; }
	private List<String> strings(JsonArray array) { List<String> result = new ArrayList<>(); for (JsonValue value : array) { String id = identifier(value); if (result.contains(id)) throw new IllegalArgumentException(); result.add(id); } return result; }
	private String identifier(JsonValue value) { String id = value.asString(); if (!id.matches("[A-Za-z0-9_.-]{1,80}")) throw new IllegalArgumentException(); return id; }
	private String uuid(JsonValue value) { String id = value.asString(); if (!id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) throw new IllegalArgumentException(); return id; }
	private String subject(JsonValue value) { String subject = value.asString(); if (!"home".equals(subject) && !"away".equals(subject)) throw new IllegalArgumentException(); return subject; }
	private int positive(JsonValue value) { int number = value.asInt(); if (number < 1 || number > 2147483646) throw new IllegalArgumentException(); return number; }
	private int amount(JsonValue value) { int number = value.asInt(); if (number < 0 || number > 5000000) throw new IllegalArgumentException(); return number; }
	private void validateTeamArt(JsonValue value, FrozenTeam team) {
        JsonObject art = value.asObject();
        if (art.get("colors") == null) exact(art, "rosterId", "league");
        else { exact(art, "rosterId", "league", "colors"); new TeamColorPalette().decode(art.get("colors").asObject()); }
        JsonObject expected = new MatchTeamArt().project(team);
        if (team.colors == null ? art.get("colors") != null
            : art.get("colors") == null || !team.colors.equals(new TeamColorPalette().decode(art.get("colors").asObject())))
            throw new IllegalArgumentException("Frozen colors differ");
        if (!expected.get("rosterId").equals(art.get("rosterId"))
            || !expected.get("league").equals(art.get("league"))) throw new IllegalArgumentException();
    }

    private void exactPublicProjection(JsonObject object, String... fields) {
        boolean home = object.get("homeTeamArt") != null;
        if (home != (object.get("awayTeamArt") != null)) throw new IllegalArgumentException();
        List<String> extended = new ArrayList<>(Arrays.asList(fields));
        if (home) { extended.add("homeTeamArt"); extended.add("awayTeamArt"); }
        if (object.get("ballState") != null) extended.add("ballState");
        if (object.get("kickPreview") != null) extended.add("kickPreview");
        if (object.get("movementForecast") != null) extended.add("movementForecast");
        if (object.get("blockPreview") != null) extended.add("blockPreview");
        if (object.get("blockContext") != null) extended.add("blockContext");
        if (object.get("kickoff") != null) extended.add("kickoff");
        if (object.get("driveTracker") != null) extended.add("driveTracker");
        if (object.get("playerActionMenu") != null) extended.add("playerActionMenu");
        if (object.get("activePlayerAction") != null) extended.add("activePlayerAction");
        if (object.get("passing") != null) extended.add("passing");
        if (object.get("decisionKind") != null) {
            extended.add("decisionKind");
            String kind = object.get("decisionKind").asString();
            if (!PublicMatchDecision.isKind(kind) || "none".equals(kind) != "FULL_TIME".equals(object.getString("phase", null))
                || object.get("movementForecast") != null || object.get("blockPreview") != null || object.get("playerActionMenu") != null)
                throw new IllegalArgumentException();
        }
        if (object.get("stopReason") != null) {
            extended.add("stopReason");
            if (!"FULL_TIME".equals(object.getString("phase", null))
                || !MatchStopReason.MATCH_SIZE_LIMIT.name().equals(object.getString("stopReason", null))) throw new IllegalArgumentException();
        }
        exact(object, extended.toArray(new String[0]));
    }

    private void movementChecks(JsonValue value) {
        JsonArray checks = value.asArray();
        if (checks.size() > 7) throw new IllegalArgumentException();
        Set<String> names = new HashSet<>();
        for (JsonValue item : checks) {
            JsonObject check = item.asObject(); exact(check, "name", "target", "condition");
            String name = check.getString("name", null), condition = check.getString("condition", null);
            if (!names.add(name)) throw new IllegalArgumentException();
            if (Arrays.asList("Pickup", "Jump").contains(name)) {
                if (!"entry".equals(condition)) throw new IllegalArgumentException();
                bounded(check.get("target"), 2, 6);
            } else if ("Steady Footing".equals(name)) {
                if (!"fall".equals(condition) || check.getInt("target", -1) != 6) throw new IllegalArgumentException();
            } else if ("Ball scatter".equals(name)) {
                if (!"entry".equals(condition) || !check.get("target").isNull()) throw new IllegalArgumentException();
            } else if (Arrays.asList("Diving Tackle", "Tentacles", "Shadowing").contains(name)) {
                if (!"possible".equals(condition) || !check.get("target").isNull()) throw new IllegalArgumentException();
            } else throw new IllegalArgumentException();
        }
    }

	private void exact(JsonObject object, String... fields) { if (object.size() != fields.length || !new HashSet<>(object.names()).equals(new HashSet<>(Arrays.asList(fields)))) throw new IllegalArgumentException(); }
	JsonObject parse(String text, int bytes, int maximumDepth) {
		checkText(text, bytes, maximumDepth);
		JsonObject object = JsonObject.readFrom(text); unique(object); return object;
	}
	private void checkText(String text, int bytes, int maximumDepth) {
		if (text == null || text.length() > bytes || new Utf8Size().bytes(text) > bytes) throw new IllegalArgumentException();
		boolean quoted = false, escaped = false; int depth = 0;
		for (int index = 0; index < text.length(); index++) {
			char ch = text.charAt(index);
			if (quoted) { if (escaped) escaped = false; else if (ch == '\\') escaped = true; else if (ch == '"') quoted = false; }
			else if (ch == '"') quoted = true;
			else if (ch == '{' || ch == '[') { if (++depth > maximumDepth) throw new IllegalArgumentException(); }
			else if (ch == '}' || ch == ']') depth--;
		}
	}
	private void unique(JsonValue value) {
		if (value.isObject()) { JsonObject object = value.asObject(); if (new HashSet<>(object.names()).size() != object.size()) throw new IllegalArgumentException(); for (JsonObject.Member member : object) unique(member.getValue()); }
		else if (value.isArray()) for (JsonValue item : value.asArray()) unique(item);
	}
}
