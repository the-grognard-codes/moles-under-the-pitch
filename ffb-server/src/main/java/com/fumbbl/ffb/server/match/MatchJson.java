package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.SkillCategory;
import com.fumbbl.ffb.server.team.SavedTeamService;
import com.fumbbl.ffb.server.team.TeamColorPalette;
import com.fumbbl.ffb.server.team.TeamColors;
import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;
import com.fumbbl.ffb.server.team.bb2025.SkillDefinitions;
import com.fumbbl.ffb.server.team.bb2025.TeamFormations;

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
		if (document.completion != null) out.add("completion", document.completion.seal());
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
				document.completion.requireMatch(activated);
				checkText(text, BoundedJsonStorageCodec.PREPARED_DECODED_LIMIT, 16);
			}
			return text;
		} catch (MatchService.Failure failure) { throw failure; }
		catch (RuntimeException failure) { throw new MatchService.Failure("SNAPSHOT_UNSUPPORTED"); }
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
		JsonObject out = preparation(document).add("homeOwner", document.home.owner);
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
		JsonObject object;
		try { object = parse(text, BoundedJsonStorageCodec.PREPARED_DECODED_LIMIT, 16); }
		catch (RuntimeException failure) { throw new MatchService.Failure("NOT_FOUND"); }
		authorizePersisted(owner, object);
		return decode(object, persistedVersion);
	}

	public MatchDocument decode(String text, int persistedVersion) {
		try { return decode(parse(text, BoundedJsonStorageCodec.PREPARED_DECODED_LIMIT, 16), persistedVersion); }
		catch (MatchService.Failure failure) { throw failure; }
		catch (RuntimeException failure) { throw new MatchService.Failure("SNAPSHOT_UNSUPPORTED"); }
	}

	private MatchDocument decode(JsonObject object, int persistedVersion) {
		try {
			// Independently versioned private extension; old preparation/public formats retain their shape.
			ComputerCoach computer = object.get("computer") == null ? null : new ComputerCoach(object.get("computer").asObject());
			object.remove("computer");
			if (object.getInt("formatVersion", -1) == 2 || object.getInt("formatVersion", -1) == 4)
				return decodeCompleted(object, persistedVersion, computer);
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

	private MatchDocument decodeCompleted(JsonObject object, int persistedVersion, ComputerCoach computer) {
		MatchDocument activated = completedPreparation(object, persistedVersion, computer);
		return activated.completed(new CompletedMatch(object.get("completion").asObject(), activated));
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
	void validateCompletion(JsonObject artifact, MatchDocument document) {
		try {
			unique(artifact);
			if (artifact.getInt("formatVersion", -1) != 4) throw new MatchService.Failure("RECOVERY_UNSUPPORTED");
			exact(artifact, "formatVersion", "matchId", "finalRevision", "recordCount", "digest", "completedAt", "homeScore", "awayScore");
			int revision = artifact.get("finalRevision").asInt();
			if (!document.matchId.equals(artifact.getString("matchId", null)) || revision < 1
				|| artifact.get("recordCount").asInt() != Math.incrementExact(revision) || artifact.get("completedAt").asLong() < 0
				|| !artifact.get("digest").asString().matches("[0-9a-f]{64}")) throw new IllegalArgumentException();
			bounded(artifact.get("homeScore"), 0, 100);
			bounded(artifact.get("awayScore"), 0, 100);
		} catch (MatchService.Failure failure) { throw failure;
		} catch (RuntimeException failure) { throw new MatchService.Failure("REPLAY_UNSUPPORTED"); }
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
		return preparation(document);
	}

	/** Canonical preparation fields. Response-only additions belong in publicDocument. */
	private JsonObject preparation(MatchDocument document) {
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
