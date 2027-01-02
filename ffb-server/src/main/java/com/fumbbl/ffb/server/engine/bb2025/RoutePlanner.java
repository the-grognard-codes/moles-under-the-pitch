package com.fumbbl.ffb.server.engine.bb2025;

import com.fumbbl.ffb.Constant;
import com.fumbbl.ffb.FactoryType;
import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.FieldCoordinateBounds;
import com.fumbbl.ffb.MoveSquare;
import com.fumbbl.ffb.PlayerState;
import com.fumbbl.ffb.TurnMode;
import com.fumbbl.ffb.factory.DodgeModifierFactory;
import com.fumbbl.ffb.factory.JumpModifierFactory;
import com.fumbbl.ffb.factory.common.GoForItModifierFactory;
import com.fumbbl.ffb.mechanics.AgilityMechanic;
import com.fumbbl.ffb.mechanics.JumpMechanic;
import com.fumbbl.ffb.mechanics.Mechanic;
import com.fumbbl.ffb.model.ActingPlayer;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.model.property.NamedProperties;
import com.fumbbl.ffb.modifiers.DodgeContext;
import com.fumbbl.ffb.modifiers.DodgeModifier;
import com.fumbbl.ffb.modifiers.GoForItContext;
import com.fumbbl.ffb.modifiers.JumpContext;
import com.fumbbl.ffb.modifiers.JumpModifier;
import com.fumbbl.ffb.modifiers.ModifierType;
import com.fumbbl.ffb.server.DiceInterpreter;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.engine.Action;
import com.fumbbl.ffb.server.engine.DecisionRejected;
import com.fumbbl.ffb.server.engine.MovementWaypoint;
import com.fumbbl.ffb.util.UtilCards;
import com.fumbbl.ffb.util.UtilPlayer;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;

/** Read-only route forecast. Each step is checked again by the native engine when committed. */
public final class RoutePlanner {
	private final GameState state;
	private final Game game;
	private final ActingPlayer acting;
	private final Player<?> player;
	private final FieldCoordinate start;
	private final int allowance;
	private final int currentMove;
	private final TurnMode rangeMode;
	private final AgilityMechanic agility;
	private final MovementChecks movementChecks;

	public RoutePlanner(GameState state) { this(state, false); }

	public RoutePlanner(GameState state, boolean allowJump) {
		this(state, state.getGame().getActingPlayer().getPlayer(), false, allowJump);
	}

	/** A player-specific forecast uses a detached acting context and never selects a player in the game. */
	public RoutePlanner(GameState state, Player<?> selected, boolean nextTurn) {
		this(state, selected, nextTurn, false);
	}

	public static RoutePlanner forRange(GameState state, Player<?> selected, boolean nextTurn) {
		// A selected jump action does not suppress the ordinary movement forecast.
		return new RoutePlanner(state, selected, nextTurn, true);
	}

	private RoutePlanner(GameState state, Player<?> selected, boolean nextTurn, boolean allowJump) {
		this.state = state;
		game = state.getGame();
		ActingPlayer active = game.getActingPlayer();
		player = selected;
		acting = selected != null && active.getPlayer() == selected && !nextTurn ? active : new ActingPlayer(game);
		rangeMode = !nextTurn && active.getPlayer() == selected ? game.getTurnMode() : TurnMode.REGULAR;
		if (acting != active && selected != null) acting.setPlayerId(selected.getId());
		movementChecks = new MovementChecks(state, selected);
		if (player == null || (acting.isJumping() && !allowJump) || player.hasSkillProperty(NamedProperties.movesRandomly))
			throw new DecisionRejected("ROUTE_UNAVAILABLE");
		start = game.getFieldModel().getPlayerCoordinate(player);
		if (!FieldCoordinateBounds.FIELD.isInBounds(start)) throw new DecisionRejected("ROUTE_UNAVAILABLE");
		PlayerState status = game.getFieldModel().getPlayerState(player);
		int standing = status.getBase() == PlayerState.PRONE && !player.hasSkillProperty(NamedProperties.canStandUpForFree)
			? Math.min(Constant.MINIMUM_MOVE_TO_STAND_UP, player.getMovementWithModifiers()) : 0;
		currentMove = (acting == active && !nextTurn ? active.getCurrentMove() : 0) + standing;
		allowance = onTheBallMovement() ? 3 : player.getMovementWithModifiers() + 2
			+ (player.hasSkillProperty(NamedProperties.canMakeAnExtraGfi) ? 1 : 0)
			+ (UtilCards.hasUnusedSkillWithProperty(acting, NamedProperties.canMakeAnExtraGfiOnce) ? 1 : 0);
		agility = (AgilityMechanic) game.getRules().getFactory(FactoryType.Factory.MECHANIC)
			.forName(Mechanic.Type.AGILITY.name());
	}

	private boolean onTheBallMovement() {
		return rangeMode == TurnMode.KICKOFF_RETURN || rangeMode == TurnMode.PASS_BLOCK;
	}

	private boolean inMovementBounds(FieldCoordinate square) {
		return onTheBallMovement() && rangeMode == TurnMode.KICKOFF_RETURN
			? (game.isHomePlaying() ? FieldCoordinateBounds.HALF_HOME : FieldCoordinateBounds.HALF_AWAY).isInBounds(square)
			: FieldCoordinateBounds.FIELD.isInBounds(square);
	}

	public JsonObject range() {
		return range(start, 0);
	}

	public JsonObject budget() {
		boolean special = rangeMode == TurnMode.KICKOFF_RETURN || rangeMode == TurnMode.PASS_BLOCK;
		int remaining = Math.max(0, (special ? 3 : allowance) - currentMove);
		int normalRemaining = special ? remaining : Math.max(0, player.getMovementWithModifiers() - currentMove);
		return new JsonObject().add("normalRemaining", normalRemaining).add("remaining", remaining);
	}

	public JsonObject rangeAfter(JsonObject preview) {
		JsonArray steps = preview.get("steps").asArray();
		JsonObject endpoint = steps.isEmpty() ? preview.get("from").asObject() : steps.get(steps.size() - 1).asObject();
		return range(new FieldCoordinate(endpoint.getInt("x", -1), endpoint.getInt("y", -1)), cost(preview));
	}

	private JsonObject range(FieldCoordinate origin, int plannedSteps) {
		boolean special = rangeMode == TurnMode.KICKOFF_RETURN || rangeMode == TurnMode.PASS_BLOCK;
		int remaining = Math.max(0, (special ? 3 : allowance) - currentMove - plannedSteps);
		int normalRemaining = special ? remaining : Math.max(0, player.getMovementWithModifiers() - currentMove - plannedSteps);
		JsonArray normal = new JsonArray(), full = new JsonArray();
		FieldCoordinateBounds bounds = rangeMode == TurnMode.KICKOFF_RETURN
			? (game.isHomePlaying() ? FieldCoordinateBounds.HALF_HOME : FieldCoordinateBounds.HALF_AWAY)
			: FieldCoordinateBounds.FIELD;
		Map<FieldCoordinate, Integer> distance = new HashMap<>();
		ArrayDeque<FieldCoordinate> queue = new ArrayDeque<>();
		distance.put(origin, 0);
		queue.add(origin);
		while (!queue.isEmpty()) {
			FieldCoordinate from = queue.removeFirst();
			int used = distance.get(from);
			if (used >= remaining) continue;
			for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) {
				if (x == 0 && y == 0) continue;
				FieldCoordinate next = from.add(x, y);
				if (!bounds.isInBounds(next) || occupied(next) || distance.containsKey(next)) continue;
				distance.put(next, used + 1);
				queue.addLast(next);
			}
		}
		List<FieldCoordinate> ordered = new ArrayList<>(distance.keySet());
		ordered.remove(origin);
		ordered.sort(Comparator.comparingInt(FieldCoordinate::getY).thenComparingInt(FieldCoordinate::getX));
		for (FieldCoordinate square : ordered) {
			full.add(point(square));
			if (distance.get(square) <= normalRemaining) normal.add(point(square));
		}
		return new JsonObject().add("rangeVersion", 2).add("playerId", player.getId())
			.add("from", point(origin)).add("remaining", remaining).add("normalRemaining", normalRemaining)
			.add("normal", normal).add("full", full);
	}

	public JsonObject preview(List<FieldCoordinate> waypoints) {
		List<MovementWaypoint> points = new ArrayList<>();
		for (FieldCoordinate waypoint : waypoints) points.add(new MovementWaypoint(waypoint, false));
		return previewWaypoints(points);
	}

	public JsonObject previewWaypoints(List<MovementWaypoint> waypoints) {
		if (acting.isJumping()) throw new DecisionRejected("ROUTE_UNAVAILABLE");
		if (waypoints.isEmpty() || waypoints.size() > 20) throw new DecisionRejected("INVALID_ROUTE");
		List<Step> path = new ArrayList<>();
		FieldCoordinate from = start;
		int used = 0;
		for (MovementWaypoint instruction : waypoints) {
			FieldCoordinate waypoint = instruction.coordinate();
			if (!inMovementBounds(waypoint) || waypoint.equals(from)
				|| occupied(waypoint)) throw new DecisionRejected("INVALID_ROUTE");
			boolean jumping = instruction.isJump();
			boolean ballHandled = path.stream().anyMatch(step -> step.checks.ballContact);
			List<Step> segment = jumping ? java.util.Collections.singletonList(jumpStep(from, waypoint, used, ballHandled))
				: waypoint.isAdjacent(from)
				? (currentMove + used < allowance
					? java.util.Collections.singletonList(step(from, waypoint, used, ballHandled, false)) : null)
				: span(from, waypoint, used, ballHandled);
			if (segment == null) throw new DecisionRejected("NO_ROUTE");
			path.addAll(segment);
			used += jumping ? 2 : segment.size();
			from = waypoint;
		}
		JsonArray steps = new JsonArray();
		for (Step step : path) steps.add(step.json());
		return new JsonObject().add("routeVersion", path.stream().anyMatch(step -> step.isJump()) ? 4 : 3).add("playerId", player.getId())
			.add("from", point(start)).add("remaining", Math.max(0, allowance - currentMove))
			.add("steps", steps);
	}

	public JsonObject emptyPreview() {
		return new JsonObject().add("routeVersion", 3).add("playerId", player.getId())
			.add("from", point(start)).add("remaining", Math.max(0, allowance - currentMove))
			.add("steps", new JsonArray());
	}

	public int cost(JsonObject preview) {
		int used = 0;
		JsonObject previous = preview.get("from").asObject();
		for (com.eclipsesource.json.JsonValue step : preview.get("steps").asArray()) {
			JsonObject next = step.asObject();
			used += Math.max(Math.abs(next.get("x").asInt() - previous.get("x").asInt()),
				Math.abs(next.get("y").asInt() - previous.get("y").asInt()));
			previous = next;
		}
		return used;
	}

	/** Legal native jump forecasts at the planned endpoint, without changing the acting player. */
	public JsonArray jumpOptions(JsonObject preview) {
		JsonArray options = new JsonArray();
		if (!jumpPlanningAvailable()) return options;
		JsonArray path = preview.get("steps").asArray();
		JsonObject endpoint = path.isEmpty() ? preview.get("from").asObject() : path.get(path.size() - 1).asObject();
		FieldCoordinate from = new FieldCoordinate(endpoint.getInt("x", -1), endpoint.getInt("y", -1));
		int used = cost(preview);
		if (currentMove + used + 2 > allowance || !((JumpMechanic) game.getMechanic(Mechanic.Type.JUMP)).canJump(game, player, from)) return options;
		for (int y = -2; y <= 2; y++) for (int x = -2; x <= 2; x++) {
			FieldCoordinate to = from.add(x, y);
			if (inMovementBounds(to) && !occupied(to)
				&& ((JumpMechanic) game.getMechanic(Mechanic.Type.JUMP)).isValidJump(game, player, from, to))
				options.add(jumpStep(from, to, used, path.values().stream().anyMatch(value -> value.asObject().get("checks")
					.asArray().values().stream().anyMatch(check -> "Pickup".equals(check.asObject().getString("name", null))
						|| "Ball scatter".equals(check.asObject().getString("name", null))))).json());
		}
		return options;
	}

	private Step jumpStep(FieldCoordinate from, FieldCoordinate to, int used, boolean ballHandled) {
		JumpMechanic mechanic = game.getMechanic(Mechanic.Type.JUMP);
		if (!jumpPlanningAvailable() || currentMove + used + 2 > allowance
			|| !inMovementBounds(to)
			|| !mechanic.canJump(game, player, from) || !mechanic.isValidJump(game, player, from, to))
			throw new DecisionRejected("INVALID_ROUTE");
		JumpModifierFactory factory = game.getFactory(FactoryType.Factory.JUMP_MODIFIER);
		Set<JumpModifier> modifiers = game.getActingPlayer().getPlayer() == player && acting.isJumpsWithoutModifiers()
			? java.util.Collections.emptySet() : factory.findModifiers(new JumpContext(game, player, from, to));
		int modifier = -modifiers.stream().mapToInt(JumpModifier::getModifier).sum();
		int target = DiceInterpreter.getInstance().minimumSuccessfulSkillRoll(agility.minimumRollJump(player, modifiers));
		int rush = 0;
		if (!onTheBallMovement() && currentMove + used + 2 > player.getMovementWithModifiers()) {
			GoForItModifierFactory rushModifiers = game.getFactory(FactoryType.Factory.GO_FOR_IT_MODIFIER);
			rush = DiceInterpreter.getInstance().minimumSuccessfulSkillRoll(DiceInterpreter.getInstance().minimumRollGoingForIt(
				rushModifiers.findModifiers(new GoForItContext(game, player, state.getPrayerState().getMolesUnderThePitch()))));
		}
		MovementChecks.Forecast checks = movementChecks.at(from, to, false, rush, new MoveSquare(to, target, rush), ballHandled);
		if (modifiers.stream().anyMatch(value -> value.getType() == ModifierType.PREHENSILE_TAIL)) checks.reaction("Prehensile Tail");
		return new Step(to, 0, rush, modifier, checks.reactions, checks);
	}

	private boolean jumpPlanningAvailable() {
		return (rangeMode == TurnMode.REGULAR || rangeMode == TurnMode.BLITZ || rangeMode == TurnMode.SELECT_BLITZ_TARGET || onTheBallMovement())
			&& game.getFieldModel().getPlayerState(player).isAbleToMove()
			&& !(game.getActingPlayer().getPlayer() == player && acting.isHeldInPlace());
	}

	public int blitzApproachSteps() {
		return player.getMovementWithModifiers() - currentMove
			+ (player.hasSkillProperty(NamedProperties.canMakeAnExtraGfi) ? 2 : 1);
	}

	/** Choose one reachable adjacent approach with the same ordering as an ordinary route. */
	public FieldCoordinate approach(FieldCoordinate target) {
		return approach(target, true);
	}

	public FieldCoordinate approach(FieldCoordinate target, boolean blitz) {
		return approach(target, blitz, java.util.Collections.emptyList());
	}

	/** Continue after the requested path, charging every earlier square before choosing an approach. */
	public FieldCoordinate approach(FieldCoordinate target, boolean blitz, List<FieldCoordinate> waypoints) {
		List<MovementWaypoint> points = new ArrayList<>();
		for (FieldCoordinate waypoint : waypoints) points.add(new MovementWaypoint(waypoint, false));
		return approachWaypoints(target, blitz, points);
	}

	public FieldCoordinate approachWaypoints(FieldCoordinate target, boolean blitz, List<MovementWaypoint> waypoints) {
		FieldCoordinate origin = waypoints.isEmpty() ? start : waypoints.get(waypoints.size() - 1).coordinate();
		JsonObject route = waypoints.isEmpty() ? emptyPreview() : previewWaypoints(waypoints);
		JsonArray prefix = route.get("steps").asArray();
		int used = cost(route);
		if (origin.isAdjacent(target)) return origin;
		boolean ballHandled = prefix.values().stream().anyMatch(value -> value.asObject().get("checks").asArray().values()
			.stream().anyMatch(check -> "Pickup".equals(check.asObject().getString("name", null))
				|| "Ball scatter".equals(check.asObject().getString("name", null))));
		Node result = preferredPath(origin, target, used, ballHandled, blitz ? blitzApproachSteps() : allowance - currentMove, true);
		if (result != null) return result.at;
		throw new DecisionRejected("NO_ROUTE");
	}

	public JsonObject adjacent(List<Action> actions) { return adjacent(actions, false); }

	/** Regenerate T08 metadata for strict comparison of an older, durable public view. */
	public JsonObject legacyAdjacent(List<Action> actions) { return adjacent(actions, true); }

	private JsonObject adjacent(List<Action> actions, boolean legacy) {
		JsonArray steps = new JsonArray();
		for (Action action : actions) {
			if (("move".equals(action.kind) || "reactionMove".equals(action.kind) && !acting.isJumping()) && action.targetSquare != null && action.targetSquare.isAdjacent(start))
				steps.add(step(start, action.targetSquare, 0, false, legacy).json(legacy));
			else if (!legacy && ("jump".equals(action.kind) || "reactionMove".equals(action.kind) && acting.isJumping())) for (MoveSquare square : game.getFieldModel().getMoveSquares()) {
				if (!square.getCoordinate().equals(action.targetSquare)) continue;
				int rush = square.getMinimumRollGoForIt() > 0 ? DiceInterpreter.getInstance().minimumSuccessfulSkillRoll(square.getMinimumRollGoForIt()) : 0;
				MovementChecks.Forecast checks = movementChecks.at(start, action.targetSquare, false, rush, square, false);
				steps.add(new Step(action.targetSquare, 0, rush, 0, checks.reactions, checks).json());
			}
		}
		return steps.size() == 0 ? null : new JsonObject().add("version", legacy ? 1 : 2).add("playerId", player.getId()).add("steps", steps);
	}

	private List<Step> span(FieldCoordinate from, FieldCoordinate target, int used, boolean ballHandled) {
		Node result = preferredPath(from, target, used, ballHandled, allowance - currentMove, false);
		if (result == null) return null;
		List<Step> path = new ArrayList<>();
		for (Node cursor = result; cursor.step != null; cursor = cursor.previous) path.add(0, cursor.step);
		return path;
	}

	/** Compare ball-free alternatives to the ordinary movement route, without trading checks or distance. */
	private Node preferredPath(FieldCoordinate from, FieldCoordinate target, int used, boolean ballHandled, int limit, boolean approach) {
		Node baseline = findPath(from, target, used, ballHandled, limit, approach, null);
		if (baseline == null || ballHandled || !baseline.ballHandled
			|| !approach && target.equals(game.getFieldModel().getBallCoordinate())) return baseline;
		Node alternate = findPath(from, target, used, false, Math.min(limit, baseline.used), approach, baseline);
		return alternate == null ? baseline : alternate;
	}

	private Node findPath(FieldCoordinate from, FieldCoordinate target, int used, boolean ballHandled, int limit,
		boolean approach, Node baseline) {
		PriorityQueue<Node> queue = new PriorityQueue<>(Comparator.comparing((Node node) -> node, RoutePlanner::compare));
		Map<String, Node> best = new HashMap<>();
		Node root = new Node(from, used, 0, 0, 0, ballHandled, 0, 0, 0, 0, null, null);
		queue.add(root);
		best.put(key(root, baseline != null), root);
		while (!queue.isEmpty()) {
			Node node = queue.remove();
			if (best.get(key(node, baseline != null)) != node) continue;
			if (approach ? node.at.isAdjacent(target) : node.at.equals(target)) return node;
			if (node.used >= limit) continue;
			for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) {
				if (x == 0 && y == 0) continue;
				FieldCoordinate next = node.at.add(x, y);
				if (!inMovementBounds(next) || occupied(next)
					|| baseline != null && next.equals(game.getFieldModel().getBallCoordinate())) continue;
				Step step = step(node.at, next, node.used, node.ballHandled, false);
				int reactions = node.reactions + step.reactions.size();
				int rolls = node.rolls + (step.dodge > 0 ? 1 : 0) + (step.rush > 0 ? 1 : 0);
				double risk = node.risk + loss(step.dodge) + loss(step.rush);
				Node candidate = nextNode(node, next, step, reactions, rolls, risk, from, target);
				if (baseline != null && (candidate.reactions > baseline.reactions || !noHarderChecks(candidate, baseline))) continue;
				String key = key(candidate, baseline != null);
				Node prior = best.get(key);
				if (prior == null || compare(candidate, prior) < 0) { best.put(key, candidate); queue.add(candidate); }
			}
		}
		return null;
	}

	private boolean noHarderChecks(Node candidate, Node baseline) {
		// Cumulative counts match each Dodge/Rush to an equally hard or harder original roll.
		for (int offset = 0; offset < 16; offset += 8) {
			int candidateCount = 0, baselineCount = 0;
			for (int target = 7; target >= 1; target--) {
				candidateCount += candidate.rollTargets[offset + target];
				baselineCount += baseline.rollTargets[offset + target];
				if (candidateCount > baselineCount) return false;
			}
		}
		return true;
	}

	private Step step(FieldCoordinate from, FieldCoordinate to, int used, boolean ballHandled, boolean legacy) {
		Set<String> reactions = new HashSet<>();
		int dodge = 0, dodgeModifier = 0;
		boolean inTackleZone = UtilPlayer.findTacklezones(game, player, from) > 0;
		if (!player.hasSkillProperty(NamedProperties.ignoreTacklezonesWhenMoving) && inTackleZone) {
			DodgeModifierFactory modifiers = game.getFactory(FactoryType.Factory.DODGE_MODIFIER);
			Set<DodgeModifier> applicable = modifiers.findModifiers(new DodgeContext(game, acting, from, to), player);
			dodgeModifier = -applicable.stream().mapToInt(DodgeModifier::getModifier).sum();
			dodge = DiceInterpreter.getInstance().minimumSuccessfulSkillRoll(agility.minimumRollDodge(game, player, applicable));
		}
		if (legacy && inTackleZone) {
			for (Player<?> opponent : game.getOtherTeam(player.getTeam()).getPlayers()) {
				FieldCoordinate at = game.getFieldModel().getPlayerCoordinate(opponent);
				if (!FieldCoordinateBounds.FIELD.isInBounds(at) || !at.isAdjacent(from)
					|| !game.getFieldModel().getPlayerState(opponent).hasTacklezones()) continue;
				if (dodge > 0 && opponent.hasSkillProperty(NamedProperties.canAttemptToTackleDodgingPlayer))
					reactions.add("Diving Tackle");
				if (opponent.hasSkillProperty(NamedProperties.canHoldPlayersLeavingTacklezones)) reactions.add("Tentacles");
				if (opponent.hasSkillProperty(NamedProperties.canFollowPlayerLeavingTacklezones)) reactions.add("Shadowing");
			}
		}
		int rush = 0;
		if (!onTheBallMovement() && currentMove + used >= player.getMovementWithModifiers()) {
			GoForItModifierFactory modifiers = game.getFactory(FactoryType.Factory.GO_FOR_IT_MODIFIER);
			rush = DiceInterpreter.getInstance().minimumSuccessfulSkillRoll(DiceInterpreter.getInstance().minimumRollGoingForIt(modifiers.findModifiers(
				new GoForItContext(game, player, state.getPrayerState().getMolesUnderThePitch()))));
		}
		MovementChecks.Forecast checks = legacy ? new MovementChecks.Forecast() : movementChecks.at(from, to, dodge > 0, rush, null, ballHandled);
		return new Step(to, dodge, rush, dodgeModifier, legacy ? reactions : checks.reactions, checks);
	}

	private boolean occupied(FieldCoordinate coordinate) {
		Player<?> occupant = game.getFieldModel().getPlayer(coordinate);
		return occupant != null && occupant != player;
	}
	private static Node nextNode(Node previous, FieldCoordinate next, Step step, int reactions, int rolls,
		double risk, FieldCoordinate origin, FieldCoordinate target) {
		int dx = next.getX() - previous.at.getX();
		int dy = next.getY() - previous.at.getY();
		int turns = previous.turns + (previous.previous != null && (previous.dx != dx || previous.dy != dy) ? 1 : 0);
		long deviation = previous.deviation + Math.abs((long) (target.getX() - origin.getX()) * (next.getY() - origin.getY())
			- (long) (target.getY() - origin.getY()) * (next.getX() - origin.getX()));
		return new Node(next, previous.used + 1, reactions, rolls, risk,
			previous.ballHandled || step.checks.ballContact, turns, deviation, dx, dy, previous, step);
	}
	private static String key(Node node, boolean includeChecks) {
		return node.at.getX() + ":" + node.at.getY() + ":" + node.used + ":" + node.ballHandled
			+ ":" + node.dx + ":" + node.dy + (includeChecks ? ":" + Arrays.toString(node.rollTargets) : "");
	}
	private static int compare(Node first, Node second) {
		boolean firstSafe = first.rolls == 0 && first.reactions == 0;
		boolean secondSafe = second.rolls == 0 && second.reactions == 0;
		if (firstSafe != secondSafe) return firstSafe ? -1 : 1;
		int risk = Double.compare(first.risk, second.risk);
		if (risk != 0) return risk;
		int reactions = Integer.compare(first.reactions, second.reactions);
		if (reactions != 0) return reactions;
		int rolls = Integer.compare(first.rolls, second.rolls);
		if (rolls != 0) return rolls;
		int distance = Integer.compare(first.used, second.used);
		if (distance != 0) return distance;
		int turns = Integer.compare(first.turns, second.turns);
		if (turns != 0) return turns;
		int deviation = Long.compare(first.deviation, second.deviation);
		if (deviation != 0) return deviation;
		int x = Integer.compare(first.at.getX(), second.at.getX());
		return x != 0 ? x : Integer.compare(first.at.getY(), second.at.getY());
	}
	private static double loss(int target) {
		return target <= 0 ? 0 : -Math.log(Math.max(1, Math.min(5, 7 - target)) / 6.0);
	}
	private static JsonObject point(FieldCoordinate coordinate) {
		return new JsonObject().add("x", coordinate.getX()).add("y", coordinate.getY());
	}
	private static final class Node {
		final FieldCoordinate at;
		final int used, reactions, rolls, turns, dx, dy;
		final int[] rollTargets;
		final long deviation;
		final double risk;
		final boolean ballHandled;
		final Node previous;
		final Step step;
		Node(FieldCoordinate at, int used, int reactions, int rolls, double risk, boolean ballHandled,
			int turns, long deviation, int dx, int dy, Node previous, Step step) {
			this.at = at; this.used = used; this.reactions = reactions; this.rolls = rolls;
			this.risk = risk; this.ballHandled = ballHandled; this.turns = turns; this.deviation = deviation;
			this.dx = dx; this.dy = dy; this.previous = previous; this.step = step;
			int[] targets = previous == null ? new int[16] : previous.rollTargets;
			if (step != null && (step.dodge > 0 || step.rush > 0)) {
				targets = targets.clone();
				if (step.dodge > 0) targets[Math.min(7, step.dodge)]++;
				if (step.rush > 0) targets[8 + Math.min(7, step.rush)]++;
			}
			rollTargets = targets;
		}
	}
	private static final class Step {
		final FieldCoordinate at;
		final int dodge, rush, dodgeModifier;
		final Set<String> reactions;
		final MovementChecks.Forecast checks;
		Step(FieldCoordinate at, int dodge, int rush, int dodgeModifier, Set<String> reactions, MovementChecks.Forecast checks) {
			this.at = at; this.dodge = dodge; this.rush = rush; this.dodgeModifier = dodgeModifier; this.reactions = reactions; this.checks = checks;
		}
		JsonObject json() { return json(false); }
		boolean isJump() { return checks.jumping; }
		JsonObject json(boolean legacy) {
			JsonArray hazards = new JsonArray();
			reactions.stream().sorted().forEach(hazards::add);
			JsonObject json = new JsonObject().add("x", at.getX()).add("y", at.getY())
				.add("dodge", dodge).add("rush", rush).add("dodgeModifier", dodgeModifier).add("reactions", hazards);
			if (!legacy) json.add("checks", checks.checks);
			return json;
		}
	}
}
