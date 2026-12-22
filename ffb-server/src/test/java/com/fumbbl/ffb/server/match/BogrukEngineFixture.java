package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.FactoryManager;
import com.fumbbl.ffb.FactoryType;
import com.fumbbl.ffb.FieldCoordinateBounds;
import com.fumbbl.ffb.factory.INamedObjectFactory;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.model.property.NamedProperties;
import com.fumbbl.ffb.server.DebugLog;
import com.fumbbl.ffb.server.FantasyFootballServer;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.net.ServerCommunication;
import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;
import com.fumbbl.ffb.server.team.bb2025.TeamDraft;
import com.fumbbl.ffb.server.team.bb2025.TeamValidation;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.framework;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;
/** Real BB2025 engine and synthetic exhibition rosters; only external server services are mocked. */
final class BogrukEngineFixture implements AutoCloseable {

	enum Mode {
		MOCKED, MEASURED, FORMAT4;

		boolean realCommunication() { return this != MOCKED; }
	}

	private static final String DEFAULT_TEAM_PREFIX = "Acceptance ";

	final FantasyFootballServer server;
	private final DebugLog debugLog;
	private final ServerCommunication communication;
	private final boolean simulation;
	final MatchDocument document;
	CompactSessionFixture session;
	private final Random dice;
	private JsonArray trainingRolls;
	private RecoveryDice openingProbe;
	private GameState gameState;

	BogrukEngineFixture(String homeRoster, String awayRoster, long seed) throws Exception {
		this(homeRoster, awayRoster, seed, false);
	}

	BogrukEngineFixture(String homeRoster, String awayRoster, long seed, boolean simulation) throws Exception {
		this(homeRoster, awayRoster, seed, simulation, Mode.MOCKED);
	}

	BogrukEngineFixture(String homeRoster, String awayRoster, long seed, boolean simulation, Mode mode) throws Exception {
		this(homeRoster, awayRoster, seed, "00000000-0000-0000-0000-000000000021", DEFAULT_TEAM_PREFIX, simulation, mode);
	}

	BogrukEngineFixture(String homeRoster, String awayRoster, long seed, String id) throws Exception {
		this(homeRoster, awayRoster, seed, id, DEFAULT_TEAM_PREFIX);
	}

	BogrukEngineFixture(String homeRoster, String awayRoster, long seed, String id, String teamPrefix) throws Exception {
		this(homeRoster, awayRoster, seed, id, teamPrefix, false, Mode.MOCKED);
	}

	private BogrukEngineFixture(String homeRoster, String awayRoster, long seed, String id, String teamPrefix,
		boolean simulation, Mode mode) throws Exception {
		this(homeRoster, awayRoster, seed, id, teamPrefix, simulation, mode, ComputerOpponentService.BOGRUK_ID);
	}

	static BogrukEngineFixture randomCoach(long seed) throws Exception {
		return new BogrukEngineFixture("human", "orc", seed, "00000000-0000-0000-0000-000000000021",
			DEFAULT_TEAM_PREFIX, false, Mode.MOCKED, ComputerOpponentService.BUGMAN_ID);
	}

	private BogrukEngineFixture(String homeRoster, String awayRoster, long seed, String id, String teamPrefix,
		boolean simulation, Mode mode, String opponentId) throws Exception {
		this(homeRoster, awayRoster, seed, id, teamPrefix, simulation, mode, opponentId, null);
	}

	static BogrukEngineFixture fuzz(long seed, JsonObject squads) throws Exception {
		return new BogrukEngineFixture("human", "orc", seed, "00000000-0000-0000-0000-000000000021",
			DEFAULT_TEAM_PREFIX, true, Mode.MOCKED, ComputerOpponentService.BOGRUK_ID, squads);
	}

	private BogrukEngineFixture(String homeRoster, String awayRoster, long seed, String id, String teamPrefix,
		boolean simulation, Mode mode, String opponentId, JsonObject squads) throws Exception {
		this.simulation = simulation;
		server = mock(FantasyFootballServer.class, simulation ? withSettings().stubOnly() : withSettings());
		debugLog = mock(DebugLog.class, simulation ? withSettings().stubOnly() : withSettings());
		communication = mode.realCommunication() ? new ServerCommunication(server)
			: mock(ServerCommunication.class, simulation ? withSettings().stubOnly() : withSettings());
		ComputerOpponentService computers = new ComputerOpponentService(null);
		FrozenTeam home = frozen(homeRoster, "home", "00000000-0000-0000-0000-000000000011", teamPrefix, squads);
		FrozenTeam away = frozen(awayRoster, "away", "00000000-0000-0000-0000-000000000012", teamPrefix, squads)
			.copyForMatch(computers.cloneTeamId(id, opponentId), "away", computers.teamName(opponentId));
		Map<String, MatchDocument.Request> history = new LinkedHashMap<>();
		history.put("home\ncreate", new MatchDocument.Request("create|" + home.sourceTeamId + "|1|away"));
		history.put("away\ncomputer", new MatchDocument.Request("join|" + id + "|1|" + away.sourceTeamId + "|1"));
		history.put("home\nactivate", new MatchDocument.Request("activate|" + id + "|2"));
		document = new MatchDocument(id, 3, "away", MatchDocument.Lifecycle.ACTIVATED,
			new MatchDocument.Member("home", "home", home), new MatchDocument.Member("away", "away", away), history)
			.withComputer(new ComputerCoach(opponentId, computers.identity(id, opponentId).policyVersion, seed));
		FactoryManager manager = new FactoryManager();
		when(server.getFactoryManager()).thenReturn(manager);
		when(server.getFactorySource()).thenReturn(server);
		when(server.forContext(any())).thenReturn(server);
		Map<FactoryType.Factory, INamedObjectFactory> factories = manager.getFactoriesForContext(FactoryType.FactoryContext.APPLICATION, server);
		when(server.getFactory(any())).thenAnswer(invocation -> factories.get(invocation.getArgument(0)));
		when(server.getDebugLog()).thenReturn(debugLog);
		when(server.getCommunication()).thenReturn(communication);
		dice = new Random(seed);
		if (simulation && mode == Mode.MOCKED) {
			// Activation rolls fan factors and weather before pinDice installs the play stream.
			var opening = trainingOpening(seed);
			session = new CompactSessionFixture(server, document, new SetupSession(server, document, -2, true, true, opening));
		} else {
			session = new CompactSessionFixture(server, document, -2, true, true, mode != Mode.FORMAT4);
		}
		session.recordPlayerActivity("home", System.currentTimeMillis());
		if (mode.realCommunication()) seedRecoveryDice(seed);
		else pinDice();
	}

	@Override
	public void close() {
		if (simulation) {
			if (openingProbe != null) framework().clearInlineMock(openingProbe);
			if (mockingDetails(communication).isMock()) framework().clearInlineMock(communication);
			framework().clearInlineMock(debugLog);
			framework().clearInlineMock(server);
		}
		session = null;
		gameState = null;
	}

	void restore() throws Exception {
		session = session.restart();
		pinDice();
	}

	/** Drives committed native decisions without adding staged placement requests. */
	JsonObject recordedDecision(JsonObject view, String requestId, int sequence) {
		return recordedDecision(document.matchId, view, requestId, sequence % 16 == 0);
	}

	static JsonObject recordedDecision(String matchId, JsonObject view, String requestId, boolean endTurn) {
		JsonObject request = new JsonObject().add("version", 1).add("type", "setup").add("requestId", requestId)
			.add("matchId", matchId).add("expectedRevision", view.getInt("revision", -1));
		if (!view.get("prompt").isNull()) {
			JsonObject prompt = view.get("prompt").asObject();
			return request.add("operation", "choice").add("promptId", prompt.get("id"))
				.add("optionId", prompt.get("options").asArray().get(0));
		}
		if ("SETUP".equals(view.getString("phase", null))) return request.add("operation", "confirm");

		JsonObject action = view.get("actions").asArray().get(0).asObject();
		for (JsonValue option : view.get("actions").asArray()) {
			JsonObject candidate = option.asObject();
			String kind = candidate.getString("kind", "");
			String id = candidate.getString("id", "");
			if (id.endsWith(":decline-event") || id.endsWith(":end-event")
				|| id.endsWith(":confirm-solid-defence") || kind.equals("endTurn") && endTurn) {
				action = candidate;
				break;
			}
			JsonValue target = candidate.get("target");
			if (kind.equals("select") && target != null && target.isObject()
				&& !view.get("activePlayerId").equals(target.asObject().get("playerId"))) action = candidate;
		}
		return request.add("operation", "action").add("actionId", action.get("id"));
	}

    JsonObject choose(JsonObject view, int sequence, int decisionsInTurn, Random random, boolean seekPass) {
        String id = "step-" + sequence;
        if (!view.get("prompt").isNull() || "SETUP".equals(view.getString("phase", null)))
            return recordedDecision(view, id, sequence);

        List<JsonObject> choices = new ArrayList<>();
        if (seekPass && decisionsInTurn < 20 && "REGULAR".equals(view.getString("turnMode", ""))) {
            JsonObject possession = seekPass(view, random);
            if (possession != null) return actionRequest(id, possession);
        }
        for (JsonValue value : view.get("actions").asArray()) {
            JsonObject action = value.asObject();
            JsonObject request = actionRequest(id, action);
            if (session.isStagedRequest(request)) continue;
            String kind = action.getString("kind", "");
            if ("endTurn".equals(kind) && decisionsInTurn >= 20) return request;
            int weight = switch (kind) {
                case "block", "pass", "move", "jump", "pickup", "reroll" -> 10;
                case "selectBlock", "declarePass", "kick" -> 4;
                default -> 1;
            };
            for (int i = 0; i < weight; i++) choices.add(request);
        }
        if (choices.isEmpty()) return recordedDecision(view, id, sequence);
        return choices.get(random.nextInt(choices.size()));
    }

    private JsonObject actionRequest(String id, JsonObject action) {
        return new JsonObject().add("expectedRevision", session.revision()).add("requestId", id)
            .add("operation", "action").add("actionId", action.get("id"));
    }

    private JsonObject seekPass(JsonObject view, Random random) {
        List<JsonObject> passes = offeredActions(view, "pass").toList();
        if (!passes.isEmpty()) return passes.get(random.nextInt(passes.size()));
        JsonValue ball = view.get("ball");
        JsonObject state = view.get("ballState").asObject();
        JsonValue carrier = state.get("carrierPlayerId");
        if (carrier.isString()) {
            return offeredActions(view, "declarePass")
                .filter(option -> carrier.equals(option.get("sourcePlayerId"))).findFirst().orElse(null);
        }
        if (!ball.isObject() || !state.getBoolean("inPlay", false)) return null;
        JsonObject position = ball.asObject();
        List<JsonObject> players = view.get("players").asArray().values().stream().map(JsonValue::asObject).toList();
        JsonValue active = view.get("activePlayerId");
        JsonObject mover = players.stream().filter(player -> active.equals(player.get("id"))).findFirst().orElse(null);
        if (mover != null && mover.get("x").isNumber()) {
            int current = distance(mover, position);
            JsonObject toward = offeredActions(view, "move").filter(option -> option.get("target").isObject())
                .filter(option -> distance(option.get("target").asObject(), position) < current)
                .min(Comparator.comparingInt(option -> distance(option.get("target").asObject(), position))).orElse(null);
            if (toward != null) return toward;
        }
        return offeredActions(view, "select")
            .filter(option -> option.get("sourcePlayerId") != null && !active.equals(option.get("sourcePlayerId")))
            .min(Comparator.comparingInt(option -> players.stream()
                .filter(player -> player.get("id").equals(option.get("sourcePlayerId")) && player.get("x").isNumber())
                .mapToInt(player -> distance(player, position)).findFirst().orElse(Integer.MAX_VALUE))).orElse(null);
    }

    private int distance(JsonObject from, JsonObject to) {
        return Math.max(Math.abs(from.getInt("x", 0) - to.getInt("x", 0)),
            Math.abs(from.getInt("y", 0) - to.getInt("y", 0)));
    }

    private java.util.stream.Stream<JsonObject> offeredActions(JsonObject view, String kind) {
        return view.get("actions").asArray().values().stream().map(JsonValue::asObject)
            .filter(action -> kind.equals(action.getString("kind", null)));
    }

	private RecoveryDice trainingOpening(long seed) {
		String control = System.getProperty("ffb.training.opening");
		var opening = "legacy".equals(control) ? new RecoveryDice()
			: EngineComparison.seededDice(control == null ? seed : Long.parseLong(control), true);
		if (!Boolean.getBoolean("ffb.training.trace")) return opening;
		trainingRolls = new JsonArray();
		openingProbe = mock(RecoveryDice.class, withSettings().stubOnly().defaultAnswer(delegatesTo(opening)));
		doAnswer(call -> {
			int sides = call.getArgument(0);
			return observeRoll(sides, opening.roll(sides));
		}).when(openingProbe).roll(anyInt());
		return openingProbe;
	}

	private int observeRoll(int sides, int value) {
		if (trainingRolls != null) trainingRolls.add(new JsonObject().add("sides", sides).add("value", value));
		return value;
	}

	private void pinDice() throws Exception {
		gameState = nativeState();
		gameState.getDiceRoller().setRecoveryRoll(sides -> observeRoll(sides, dice.nextInt(sides) + 1));
	}

	GameState nativeState() throws ReflectiveOperationException {
		Field field = SetupSession.class.getDeclaredField("state");
		field.setAccessible(true);
		return (GameState) field.get(session.engine());
	}

	void seedRecoveryDice(long seed) throws ReflectiveOperationException {
		gameState = nativeState();
		Field diceField = SetupSession.class.getDeclaredField("recoveryDice");
		diceField.setAccessible(true);
		RecoveryDice recovery = EngineComparison.seededDice(seed, false);
		diceField.set(session.engine(), recovery);
		gameState.getDiceRoller().setRecoveryRoll(recovery::roll);
	}

	/** Same visible movement budget as the away computer projection, for the synthetic home coach. */
	JsonValue homeMovement() {
		Game game = gameState.getGame();
		Player<?> mover = game.getActingPlayer().getPlayer();
		if (mover != null && game.getTeamHome().hasPlayer(mover)
			&& FieldCoordinateBounds.FIELD.isInBounds(game.getFieldModel().getPlayerCoordinate(mover))
			&& !mover.hasSkillProperty(NamedProperties.movesRandomly)) return new RoutePlanner(gameState, true).budget();
		return JsonValue.NULL;
	}

	JsonObject reply(String role) {
		return decorate(session.decorateSaveResume(session.reply("load", "ACCEPTED", false, role)), role);
	}

	JsonObject apply(String role, JsonObject request) {
		if ("away".equals(role)) session.validateComputerDecision(request);
		JsonObject response = session.apply(role, request);
		if ("away".equals(role) && "ACCEPTED".equals(response.getString("code", null)) && !response.getBoolean("duplicate", false))
			session.acceptComputerDecision(request);
		return decorate(session.decorateSaveResume(response), role);
	}

	JsonObject decorate(JsonObject response, String role) {
		if (trainingRolls != null) {
			response.add("trainingRolls", trainingRolls);
			trainingRolls = new JsonArray();
		}
		JsonValue view = response.get("state");
		if ("away".equals(role) && view != null && view.isObject()) view.asObject().add("computer", session.computerProjection());
		return response.set("version", 2);
	}

	private static List<TeamDraft.Player> fuzzPlayers(JsonArray squad) {
		List<TeamDraft.Player> players = new ArrayList<>();
		for (JsonValue value : squad) {
			int slot = players.size() + 1;
			JsonObject player = value.asObject();
			String skill = player.getString("skill", null);
			players.add(new TeamDraft.Player("player" + slot, slot, slot, "Player " + slot,
				player.getString("position", null), skill == null ? List.of() : List.of(skill)));
		}
		return players;
	}

	private List<TeamDraft.Player> fixedPlayers(String roster) {
		List<String> positions = "orc".equals(roster)
			? java.util.Arrays.asList("orc-lineman", "orc-lineman", "orc-lineman", "orc-lineman", "orc-lineman",
				"orc-blitzer", "orc-blitzer", "big-un-blocker", "big-un-blocker", "troll", "orc-thrower")
			: java.util.Arrays.asList("lineman", "lineman", "lineman", "lineman", "catcher", "catcher",
				"blitzer", "blitzer", "thrower", "ogre", "halfling");
		List<TeamDraft.Player> players = new ArrayList<>();
		for (int slot = 1; slot <= positions.size(); slot++) players.add(new TeamDraft.Player("player" + slot, slot, slot,
			"Player " + slot, positions.get(slot - 1), Collections.emptyList()));
		return players;
	}

	private FrozenTeam frozen(String roster, String role, String id, String teamPrefix, JsonObject squads) {
		RosterCatalog catalog = new RosterCatalog(roster.toLowerCase(java.util.Locale.ROOT));
		List<TeamDraft.Player> players = squads == null ? fixedPlayers(catalog.getRosterId())
			: fuzzPlayers(squads.get(role).asArray());
		TeamDraft draft = draft(catalog, teamPrefix + role, players);
		TeamValidation.Evaluation result = validate(catalog, draft);
		return new FrozenTeam(id, 1, role, draft, result.total, result.skillPoints, catalog);
	}

	static void validateSquad(RosterCatalog catalog, String role, JsonArray squad) {
		validate(catalog, draft(catalog, DEFAULT_TEAM_PREFIX + role, fuzzPlayers(squad)));
	}

	private static TeamDraft draft(RosterCatalog catalog, String name, List<TeamDraft.Player> players) {
		Map<String, Integer> resources = new LinkedHashMap<>();
		for (String resource : catalog.getResources().keySet()) resources.put(resource, 0);
		resources.put("rerolls", 2);
		return new TeamDraft(TeamDraft.FORMAT_VERSION, name, RosterCatalog.VERSION,
			"BB2025", catalog.getRosterId(), RosterCatalog.PRESET, "player1", players, resources);
	}

	private static TeamValidation.Evaluation validate(RosterCatalog catalog, TeamDraft draft) {
		TeamValidation.Evaluation result = new TeamValidation(catalog).evaluate(draft);
		if (!result.isValid()) throw new IllegalArgumentException("Invalid acceptance roster");
		return result;
	}
}
