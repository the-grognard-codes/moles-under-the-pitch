package com.fumbbl.ffb.server.engine.bb2025;

import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.FieldCoordinateBounds;
import com.fumbbl.ffb.PlayerAction;
import com.fumbbl.ffb.PlayerState;
import com.fumbbl.ffb.TurnMode;
import com.fumbbl.ffb.mechanics.Mechanic;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.model.property.NamedProperties;
import com.fumbbl.ffb.net.commands.ClientCommand;
import com.fumbbl.ffb.net.commands.ClientCommandActingPlayer;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.engine.Action;
import com.fumbbl.ffb.server.engine.DecisionRejected;
import com.fumbbl.ffb.server.engine.DecisionRules.Move;
import com.fumbbl.ffb.server.engine.DecisionRules.Plan;
import com.fumbbl.ffb.server.engine.DecisionRules;
import com.fumbbl.ffb.server.engine.JumpUpBlockDeclaration;
import com.fumbbl.ffb.server.engine.MovementWaypoint;
import com.fumbbl.ffb.server.net.ReceivedCommand;
import com.fumbbl.ffb.server.step.StepId;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

/** Validates routes without dispatch. Rechecks each native choice after an interruption. */
final class Bb2025Movement implements DecisionRules.Movement {
	private final GameState state;
	private PendingActivation pendingActivation;
	private PendingRoute pendingRoute;

	Bb2025Movement(GameState state) { this.state = state; }

	public JsonObject budget() { return new RoutePlanner(state, true).budget(); }
	public JsonObject adjacent(List<Action> offered) { return new RoutePlanner(state, true).adjacent(offered); }

	public Move pending() {
		return pendingRoute == null ? null : new Move(pendingRoute.declaredRevision, pendingRoute.playerId, pendingRoute.origin);
	}

	public JsonValue routeCheckpoint() { return pendingRoute == null ? JsonValue.NULL : pendingRoute.json(); }
	public JsonObject activationCheckpoint() { return pendingActivation == null ? null : pendingActivation.json(); }

	public void restore(JsonValue route, JsonValue activation, int revision) {
		if (!route.isNull()) pendingRoute = new PendingRoute(route.asObject());
		if (activation != null) pendingActivation = new PendingActivation(activation.asObject(), state.getGame());
		// Older checkpoints could retain a route when its last native command ended the match.
		// A terminal engine has no continuation, even when that stored route is well-formed.
		clearTerminalContinuations();
		if (pendingRoute != null) {
			Player<?> active = pendingActivation == null ? state.getGame().getActingPlayer().getPlayer()
				: state.getGame().getPlayerById(pendingActivation.command.getPlayerId());
			if (pendingRoute.declaredRevision >= revision || active == null
				|| !pendingRoute.playerId.equals(active.getId())
				|| !pendingRoute.expectedPosition().equals(state.getGame().getFieldModel().getPlayerCoordinate(active)))
				throw new IllegalArgumentException("Pending route does not match native state");
		}
	}

	void clear() {
		pendingActivation = null;
		pendingRoute = null;
	}

	void activate(String role, ClientCommand command) {
		if (!new PlayerActivation(state).handle(command, role))
			pendingActivation = new PendingActivation(role, (ClientCommandActingPlayer) command, state.getGame());
	}

	void resume(Supplier<List<Action>> offers) {
		continueActivation(offers);
		if (pendingRoute != null && pendingActivation == null) continueRoute(offers);
		clearTerminalContinuations();
	}

	private boolean isComplete() { return state.getGame().getFinished() != null; }
	private StepId step() { return state.getCurrentStep() == null ? StepId.END_GAME : state.getCurrentStep().getId(); }

	void follow(String role, int revision, JsonObject preview) {
		pendingRoute = new PendingRoute(role, revision, preview);
	}

	Action declare(String role, int revision, JsonObject plan, Supplier<List<Action>> offers) {
		PendingRoute proposed = new PendingRoute(role, revision, plan.get("route").asObject(), plan.getString("kind", "move"),
			nullableString(plan, "targetPlayerId"), plan.get("targetSquare") == null ? null : squareTarget(plan.get("targetSquare").asObject()));
		Player<?> active = state.getGame().getActingPlayer().getPlayer();
		if (active != null && active.getId().equals(proposed.playerId) && "move".equals(proposed.kind)
			&& state.getGame().getTurnMode() == TurnMode.SELECT_BLITZ_TARGET) throw new DecisionRejected("ROUTE_UNAVAILABLE");
		Action declaration = null;
		if (active == null || !active.getId().equals(proposed.playerId)) {
			String id = movementDeclaration(proposed.kind) + proposed.playerId;
			declaration = offers.get().stream().filter(action -> id.equals(action.id) && role.equals(action.role))
				.findFirst().orElseThrow(() -> new DecisionRejected("ROUTE_UNAVAILABLE"));
		}
		pendingRoute = proposed;
		return declaration;
	}

	public JsonObject route(String role, int revision, JsonArray points, List<Action> offered) {
		if (offered.stream().noneMatch(action -> role.equals(action.role) && ("move".equals(action.kind) || "jump".equals(action.kind))))
			throw new DecisionRejected("ROUTE_UNAVAILABLE");
		if (points.size() < 1 || points.size() > 20) throw new DecisionRejected("INVALID_ROUTE");
		List<FieldCoordinate> waypoints = new ArrayList<>();
		for (JsonValue value : points) {
			JsonObject point = value.asObject();
			if (point.size() != 2 || !point.names().contains("x") || !point.names().contains("y"))
				throw new DecisionRejected("INVALID_ROUTE");
			waypoints.add(new FieldCoordinate(point.get("x").asInt(), point.get("y").asInt()));
		}
		return new RoutePlanner(state).preview(waypoints).add("revision", revision).add("actor", role);
	}

	public JsonObject range(int revision, String playerId) {
		Game game = state.getGame();
		Player<?> player = game.getPlayerById(playerId);
		if (player == null) throw new DecisionRejected("WRONG_PLAYER");
		FieldCoordinate from = game.getFieldModel().getPlayerCoordinate(player);
		if (!FieldCoordinateBounds.FIELD.isInBounds(from)) throw new DecisionRejected("ROUTE_UNAVAILABLE");
		boolean activeTeam = (game.isHomePlaying() ? game.getTeamHome() : game.getTeamAway()).hasPlayer(player);
		PlayerState status = game.getFieldModel().getPlayerState(player);
		boolean capable = (status.getBase() == PlayerState.STANDING || status.getBase() == PlayerState.MOVING
			|| status.getBase() == PlayerState.PRONE) && !status.isPinned()
			&& !player.hasSkillProperty(NamedProperties.movesRandomly);
		boolean active = game.getActingPlayer().getPlayer() == player;
		TurnMode mode = game.getTurnMode();
		boolean supported = mode == TurnMode.REGULAR || mode == TurnMode.BLITZ || mode == TurnMode.SELECT_BLITZ_TARGET && active
			|| mode == TurnMode.KICKOFF_RETURN || mode == TurnMode.PASS_BLOCK;
		boolean special = mode == TurnMode.KICKOFF_RETURN || mode == TurnMode.PASS_BLOCK;
		boolean eligible = supported && (!activeTeam || (active
			? game.getActingPlayer().getPlayerAction() != null
				&& (game.getActingPlayer().getPlayerAction().isMoving()
					|| !special && game.getActingPlayer().getPlayerAction().isStandingUp())
				&& !game.getActingPlayer().isHeldInPlace()
			: !special && status.isActive()));
		JsonObject range;
		if (capable && eligible) range = RoutePlanner.forRange(state, player, !activeTeam).range();
		else range = new JsonObject().add("rangeVersion", 2).add("playerId", playerId)
			.add("from", point(from)).add("remaining", 0).add("normalRemaining", 0)
			.add("normal", new JsonArray()).add("full", new JsonArray());
		return range.add("revision", revision);
	}

	public Plan preview(String role, int revision, String playerId, String kind, String targetPlayerId,
		JsonObject targetSquareValue, JsonArray points, Supplier<List<Action>> offers) {
		if (pendingActivation != null
			|| !("move".equals(kind) || "blitz".equals(kind) || "foul".equals(kind) || ballTransfer(kind)))
			throw new DecisionRejected("ROUTE_UNAVAILABLE");
		Game game = state.getGame();
		Player<?> player = game.getPlayerById(playerId);
		if (player == null || !("home".equals(role) ? game.getTeamHome() : game.getTeamAway()).hasPlayer(player))
			throw new DecisionRejected("WRONG_PLAYER");
		Player<?> active = game.getActingPlayer().getPlayer();
		PlayerAction currentAction = game.getActingPlayer().getPlayerAction();
		FieldCoordinate targetSquare = targetSquareValue == null ? null : squareTarget(targetSquareValue);
		boolean squarePass = targetSquare != null;
		if (squarePass && (!"pass".equals(kind) || targetPlayerId != null)) throw new DecisionRejected("INVALID_TARGET");
		if (squarePass && (active != player || game.getTurnMode() != TurnMode.REGULAR
			|| currentAction != PlayerAction.PASS_MOVE && currentAction != PlayerAction.PASS
			|| game.getActingPlayer().isHailMaryPassMode() || game.getActingPlayer().hasPassed()))
			throw new DecisionRejected("ROUTE_UNAVAILABLE");
		if (ballTransfer(kind) && active == player && !squarePass) throw new DecisionRejected("ROUTE_UNAVAILABLE");
		boolean selectingBlitzTarget = active == player && game.getTurnMode() == TurnMode.SELECT_BLITZ_TARGET;
		if (active == player && (!("move".equals(kind) && currentAction != null
				&& (currentAction.isMoving() || currentAction.isStandingUp() || selectingBlitzTarget)
			|| "blitz".equals(kind) && (currentAction == PlayerAction.BLITZ_MOVE || selectingBlitzTarget)
			|| squarePass && (currentAction == PlayerAction.PASS_MOVE || currentAction == PlayerAction.PASS)
			|| "foul".equals(kind) && currentAction == PlayerAction.FOUL_MOVE)
			|| "blitz".equals(kind) && game.getActingPlayer().hasBlocked()
			|| "foul".equals(kind) && game.getActingPlayer().hasFouled()))
			throw new DecisionRejected("ROUTE_UNAVAILABLE");
		List<Action> offered = offers.get();
		boolean reactionMovement = (game.getTurnMode() == TurnMode.PASS_BLOCK || game.getTurnMode() == TurnMode.KICKOFF_RETURN)
			&& active == player && "move".equals(kind);
		if (active == player && offered.stream().noneMatch(action -> role.equals(action.role)
			&& ("move".equals(action.kind) || "jump".equals(action.kind)
				|| reactionMovement && "reactionMove".equals(action.kind)
				|| squarePass && points.isEmpty() && "pass".equals(action.kind)
				|| ("blitz".equals(kind) || selectingBlitzTarget) && ("blitzTarget".equals(action.kind) || "block".equals(action.kind))
				|| "foul".equals(kind) && "foul".equals(action.kind))))
			throw new DecisionRejected("ROUTE_UNAVAILABLE");
		if (active != player && offered.stream().noneMatch(action ->
			(movementDeclaration(kind) + playerId).equals(action.id)))
			throw new DecisionRejected("ROUTE_UNAVAILABLE");
		boolean jumpPlanning = game.getMechanic(Mechanic.Type.JUMP) instanceof com.fumbbl.ffb.mechanics.bb2025.JumpMechanic;
		List<MovementWaypoint> waypoints = routePoints(points, !"move".equals(kind) || jumpPlanning);
		RoutePlanner planner = new RoutePlanner(state, player, false);
		Player<?> target = null;
		if (!"move".equals(kind) && !ballTransfer(kind)) {
			target = game.getPlayerById(targetPlayerId);
			if (target == null || !game.getOtherTeam(player.getTeam()).hasPlayer(target)
				|| !("blitz".equals(kind) ? game.getFieldModel().getPlayerState(target).canBeBlocked()
					: game.getFieldModel().getPlayerState(target).canBeFouled()
						&& !target.hasSkillProperty(NamedProperties.preventBeingFouled)))
				throw new DecisionRejected("INVALID_TARGET");
			FieldCoordinate at = game.getFieldModel().getPlayerCoordinate(target);
			if (!FieldCoordinateBounds.FIELD.isInBounds(at)) throw new DecisionRejected("INVALID_TARGET");
			FieldCoordinate end = waypoints.isEmpty() ? game.getFieldModel().getPlayerCoordinate(player) : waypoints.get(waypoints.size() - 1).coordinate();
			if (!end.isAdjacent(at)) {
				if (waypoints.size() >= 20) throw new DecisionRejected("INVALID_ROUTE");
				waypoints.add(new MovementWaypoint(planner.approachWaypoints(at, "blitz".equals(kind), waypoints), false));
			}
		} else if ("move".equals(kind) && targetPlayerId != null) throw new DecisionRejected("INVALID_ROUTE");
		JsonObject route = waypoints.isEmpty() ? planner.emptyPreview() : planner.previewWaypoints(waypoints);
		if (ballTransfer(kind)) new PlannedBallTransfer().validate(state, playerId, targetPlayerId, kind, role, route, targetSquare);
		if ("blitz".equals(kind) && planner.cost(route) > planner.blitzApproachSteps())
			throw new DecisionRejected("NO_ROUTE");
		route.add("revision", revision).add("actor", role);
		JsonArray canonicalPoints = new JsonArray();
		for (MovementWaypoint waypoint : waypoints) canonicalPoints.add(waypoint.json());
		JsonObject plan = new JsonObject().add("planVersion", 1).add("kind", kind)
			.add("targetPlayerId", targetPlayerId == null ? JsonValue.NULL : JsonValue.valueOf(targetPlayerId))
			.add("waypoints", canonicalPoints).add("route", route);
		if (targetSquare != null) plan.add("targetSquare", point(targetSquare));
		plan.add("range", planner.rangeAfter(route).add("revision", revision));
		if (game.getMechanic(Mechanic.Type.JUMP) instanceof com.fumbbl.ffb.mechanics.bb2025.JumpMechanic)
			plan.add("jumpOptions", planner.jumpOptions(route));
		if ("blitz".equals(kind)) {
			FieldCoordinate end = waypoints.isEmpty() ? game.getFieldModel().getPlayerCoordinate(player)
				: waypoints.get(waypoints.size() - 1).coordinate();
			return new Plan(plan, end, active == player);
		}
		return new Plan(plan, null, active == player);
	}

	private static FieldCoordinate squareTarget(JsonObject value) {
		if (value.size() != 2 || !value.names().containsAll(java.util.Arrays.asList("x", "y")))
			throw new DecisionRejected("INVALID_TARGET");
		FieldCoordinate square = new FieldCoordinate(value.get("x").asInt(), value.get("y").asInt());
		if (!FieldCoordinateBounds.FIELD.isInBounds(square)) throw new DecisionRejected("INVALID_TARGET");
		return square;
	}

	private String movementDeclaration(String kind) {
		return "blitz".equals(kind) ? "blitz-" : "foul".equals(kind) ? "declareFoul-"
			: "pass".equals(kind) ? "declarePass-" : "handOff".equals(kind) ? "declareHandOff-" : "select-";
	}

	private boolean ballTransfer(String kind) { return "pass".equals(kind) || "handOff".equals(kind); }

	private List<MovementWaypoint> routePoints(JsonArray points, boolean allowEmpty) {
		if (points.size() > 20 || !allowEmpty && points.isEmpty()) throw new DecisionRejected("INVALID_ROUTE");
		List<MovementWaypoint> result = new ArrayList<>();
		for (JsonValue value : points) {
			JsonObject point = value.asObject();
			try { result.add(new MovementWaypoint(point)); }
			catch (IllegalArgumentException failure) { throw new DecisionRejected("INVALID_ROUTE"); }
		}
		return result;
	}
	private static JsonObject point(FieldCoordinate coordinate) {
		return new JsonObject().add("x", coordinate.getX()).add("y", coordinate.getY());
	}
	private static String nullableString(JsonObject source, String key) {
		JsonValue value = source.get(key);
		return value == null || value.isNull() ? null : value.asString();
	}

	/** Remaining canonical squares after a route commit, retained through native prompts and recovery. */
	private static final class PendingRoute {
		final String actor, playerId, kind, targetPlayerId;
		final FieldCoordinate targetSquare;
		final int declaredRevision;
		final FieldCoordinate origin;
		final List<MovementWaypoint> steps = new ArrayList<>();
		int next;
		boolean targetSelected;

		PendingRoute(String actor, int revision, JsonObject preview) {
			this(actor, revision, preview, "move", null);
		}

		PendingRoute(String actor, int revision, JsonObject preview, String kind, String targetPlayerId) {
			this(actor, revision, preview, kind, targetPlayerId, null);
		}

		PendingRoute(String actor, int revision, JsonObject preview, String kind, String targetPlayerId, FieldCoordinate targetSquare) {
			this.actor = actor;
			this.kind = kind;
			this.targetPlayerId = targetPlayerId;
			this.targetSquare = targetSquare;
			playerId = preview.get("playerId").asString();
			declaredRevision = revision;
			origin = coordinate(preview.get("from").asObject()).coordinate();
			int version = preview.getInt("routeVersion", 1);
			if (version != 1 && version != 2 && version != 3 && version != 4) throw new IllegalArgumentException("Unsupported route version");
			for (JsonValue value : preview.get("steps").asArray()) {
				JsonObject step = value.asObject();
				if (step.size() != (version >= 3 ? 7 : version == 2 ? 6 : 5) || !step.names().containsAll(java.util.Arrays.asList(
					"x", "y", "dodge", "rush", "reactions")) || (version >= 2 && !step.names().contains("dodgeModifier")) || (version >= 3 && !step.names().contains("checks"))) throw new IllegalArgumentException("Invalid route step");
				JsonObject square = new JsonObject().add("x", step.get("x")).add("y", step.get("y"));
				FieldCoordinate previous = steps.isEmpty() ? origin : steps.getLast().coordinate();
				if (version == 4 && previous.distanceInSteps(coordinate(square).coordinate()) == 2) square.add("jump", true);
				steps.add(new MovementWaypoint(square));
			}
			check();
		}

		PendingRoute(JsonObject saved) {
			if ((saved.size() != 6 && saved.size() != 8 && saved.size() != 9 && saved.size() != 10) || !saved.names().containsAll(java.util.Arrays.asList(
				"actor", "playerId", "declaredRevision", "origin", "steps", "next")))
				throw new IllegalArgumentException("Invalid pending route shape");
			actor = saved.get("actor").asString();
			playerId = saved.get("playerId").asString();
			kind = saved.size() >= 8 ? saved.get("kind").asString() : "move";
			targetPlayerId = saved.size() >= 8 && !saved.get("targetPlayerId").isNull()
				? saved.get("targetPlayerId").asString() : null;
			targetSelected = saved.size() >= 9 && saved.get("targetSelected").asBoolean();
			targetSquare = saved.size() == 10 ? squareTarget(saved.get("targetSquare").asObject()) : null;
			declaredRevision = saved.get("declaredRevision").asInt();
			origin = coordinate(saved.get("origin").asObject()).coordinate();
			for (JsonValue value : saved.get("steps").asArray()) steps.add(coordinate(value.asObject()));
			next = saved.get("next").asInt();
			check();
		}

		FieldCoordinate expectedPosition() { return next == 0 ? origin : steps.get(next - 1).coordinate(); }
		FieldCoordinate nextSquare() { return steps.get(next).coordinate(); }
		boolean complete() { return next >= steps.size(); }

		JsonObject json() {
			JsonArray path = new JsonArray();
			for (MovementWaypoint coordinate : steps) path.add(coordinate.json());
			JsonObject result = new JsonObject().add("actor", actor).add("playerId", playerId)
				.add("declaredRevision", declaredRevision).add("origin", point(origin))
				.add("steps", path).add("next", next);
			if (!"move".equals(kind)) result.add("kind", kind).add("targetPlayerId", targetPlayerId)
				.add("targetSelected", targetSelected);
			if (targetSquare != null) result.add("targetSquare", point(targetSquare));
			return result;
		}

		private void check() {
			if (!("home".equals(actor) || "away".equals(actor)) || playerId.isEmpty()
				|| declaredRevision < 0 || !FieldCoordinateBounds.FIELD.isInBounds(origin)
				|| steps.size() > 20 || next < 0 || next > steps.size()
				|| steps.isEmpty() && "move".equals(kind)
				|| !"move".equals(kind) && !"blitz".equals(kind) && !"foul".equals(kind)
					&& !"pass".equals(kind) && !"handOff".equals(kind)
				|| !"move".equals(kind) && targetSquare == null && (targetPlayerId == null || targetPlayerId.isEmpty())
				|| targetSquare != null && (!"pass".equals(kind) || targetPlayerId != null))
				throw new IllegalArgumentException("Invalid pending route");
			FieldCoordinate previous = origin;
			for (MovementWaypoint instruction : steps) {
				FieldCoordinate coordinate = instruction.coordinate();
				boolean jump = instruction.isJump();
				if (!FieldCoordinateBounds.FIELD.isInBounds(coordinate) || (jump ? coordinate.distanceInSteps(previous) != 2 : !coordinate.isAdjacent(previous)))
					throw new IllegalArgumentException("Invalid pending route step");
				previous = coordinate;
			}
		}
		private static MovementWaypoint coordinate(JsonObject point) {
			return new MovementWaypoint(point);
		}
		private static JsonObject point(FieldCoordinate coordinate) {
			return new JsonObject().add("x", coordinate.getX()).add("y", coordinate.getY());
		}
	}

	/** Resume the confirmed next player only after the old activation's native decisions finish. */
	private void continueActivation(Supplier<List<Action>> offers) {
		if (pendingActivation == null) return;
		Game game = state.getGame();
		if (isComplete() || !pendingActivation.sameTurn(game)) {
			pendingActivation = null; pendingRoute = null; return;
		}
		if (game.getActingPlayer().getPlayer() != null || game.getDialogParameter() != null) return;
		PendingActivation next = pendingActivation;
		pendingActivation = null;
		boolean offered = offers.get().stream().anyMatch(action -> action.command instanceof ClientCommandActingPlayer
			&& next.command.getPlayerId().equals(((ClientCommandActingPlayer) action.command).getPlayerId())
			&& next.command.getPlayerAction() == ((ClientCommandActingPlayer) action.command).getPlayerAction()
			&& (!(next.command instanceof JumpUpBlockDeclaration) || action.command instanceof JumpUpBlockDeclaration
				&& ((JumpUpBlockDeclaration) next.command).targetPlayerId.equals(((JumpUpBlockDeclaration) action.command).targetPlayerId)));
		if (offered) new PlayerActivation(state).handle(next.command, next.role);
		else pendingRoute = null;
	}

	private void clearTerminalContinuations() {
		if (isComplete()) {
			pendingRoute = null;
			pendingActivation = null;
		}
	}

	/** Native adjacent actions remain the authority at every square and after every resumed prompt. */
	private void continueRoute(Supplier<List<Action>> offers) {
		while (pendingRoute != null) {
			Game game = state.getGame();
			Player<?> active = game.getActingPlayer().getPlayer();
			if (isComplete() || active == null || !pendingRoute.playerId.equals(active.getId())) {
				pendingRoute = null;
				return;
			}
			FieldCoordinate current = game.getFieldModel().getPlayerCoordinate(active);
			if (!pendingRoute.expectedPosition().equals(current)) {
				// A native decision can finish the offered step after its original command returned.
				if (!pendingRoute.complete() && pendingRoute.nextSquare().equals(current)) {
					pendingRoute.next++;
					if (pendingRoute.complete() && "move".equals(pendingRoute.kind)) { pendingRoute = null; return; }
				} else { pendingRoute = null; return; }
			}
			if ("blitz".equals(pendingRoute.kind) && !pendingRoute.targetSelected) {
				Action target = offers.get().stream().filter(action -> "blitzTarget".equals(action.kind)
					&& pendingRoute.actor.equals(action.role)
					&& pendingRoute.targetPlayerId.equals(action.targetPlayerId)).findFirst().orElse(null);
				if (target != null) {
					pendingRoute.targetSelected = true;
					state.handleCommand(new ReceivedCommand(target.command, "home".equals(pendingRoute.actor)));
					continue;
				}
				if (game.getTurnMode() == TurnMode.SELECT_BLITZ_TARGET) { pendingRoute = null; return; }
			}
			if (pendingRoute.complete()) {
				if ("move".equals(pendingRoute.kind)) { pendingRoute = null; return; }
				boolean transfer = ballTransfer(pendingRoute.kind);
				PlannedBallTransfer transfers = new PlannedBallTransfer();
				if (transfer && pendingRoute.targetSquare == null && !transfers.eligibleRecipient(game, active, pendingRoute.targetPlayerId, pendingRoute.kind)) {
					pendingRoute = null; return;
				}
				Action plannedAction = offers.get().stream().filter(action -> transfer
					? pendingRoute.actor.equals(action.role) && transfers.matches(game, action, pendingRoute.targetPlayerId, pendingRoute.kind, pendingRoute.targetSquare)
					: ("foul".equals(pendingRoute.kind) ? "foul" : "block").equals(action.kind)
					&& pendingRoute.actor.equals(action.role)
					&& pendingRoute.targetPlayerId.equals(action.targetPlayerId)).findFirst().orElse(null);
				if (plannedAction == null) {
					if (game.getDialogParameter() != null || step() != StepId.INIT_MOVING && step() != StepId.INIT_SELECTING) return;
					pendingRoute = null; return;
				}
				String actionActor = pendingRoute.actor;
				pendingRoute = null;
				state.handleCommand(new ReceivedCommand(plannedAction.command, "home".equals(actionActor)));
				return;
			}
			Action offered = null;
			boolean jumping = pendingRoute.steps.get(pendingRoute.next).isJump();
			if (game.getActingPlayer().isJumping() != jumping) {
				Action toggle = offers.get().stream().filter(action -> ("jumpMode".equals(action.kind) || "reaction-jump-mode".equals(action.id))
					&& pendingRoute.actor.equals(action.role)).findFirst().orElse(null);
				if (toggle != null) {
					state.handleCommand(new ReceivedCommand(toggle.command, "home".equals(pendingRoute.actor)));
					if (game.getActingPlayer().isJumping() == jumping) continue;
				}
				if (game.getDialogParameter() != null) return;
				pendingRoute = null; return;
			}
			for (Action action : offers.get()) {
				if (((jumping ? "jump" : "move").equals(action.kind) || "reactionMove".equals(action.kind)) && pendingRoute.actor.equals(action.role)
					&& pendingRoute.nextSquare().equals(action.targetSquare)) { offered = action; break; }
			}
			if (offered == null) {
				// An engine prompt may temporarily transfer the decision to the other coach.
				if (game.getDialogParameter() != null || step() != StepId.INIT_MOVING && step() != StepId.INIT_SELECTING) return;
				pendingRoute = null;
				return;
			}
			state.handleCommand(new ReceivedCommand(offered.command, "home".equals(pendingRoute.actor)));
			FieldCoordinate after = game.getFieldModel().getPlayerCoordinate(active);
			if (!pendingRoute.nextSquare().equals(after)) {
				if (game.getDialogParameter() == null) pendingRoute = null;
				return;
			}
			pendingRoute.next++;
			if (pendingRoute.complete() && "move".equals(pendingRoute.kind)) pendingRoute = null;
		}
	}

}
