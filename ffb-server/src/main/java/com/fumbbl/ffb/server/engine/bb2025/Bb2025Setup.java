package com.fumbbl.ffb.server.engine.bb2025;

import com.fumbbl.ffb.FactoryType;
import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.FieldCoordinateBounds;
import com.fumbbl.ffb.TurnMode;
import com.fumbbl.ffb.factory.MechanicsFactory;
import com.fumbbl.ffb.mechanics.Mechanic;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.model.Team;
import com.fumbbl.ffb.model.property.NamedProperties;
import com.fumbbl.ffb.net.commands.ClientCommand;
import com.fumbbl.ffb.net.commands.ClientCommandEndTurn;
import com.fumbbl.ffb.net.commands.ClientCommandSetupPlayer;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.engine.DecisionRejected;
import com.fumbbl.ffb.server.engine.DecisionRules.Assignment;
import com.fumbbl.ffb.server.engine.DecisionRules;
import com.fumbbl.ffb.server.mechanic.SetupMechanic;
import com.fumbbl.ffb.server.net.ReceivedCommand;
import com.fumbbl.ffb.server.step.StepId;
import com.fumbbl.ffb.server.util.UtilServerSetup;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.eclipsesource.json.JsonObject;

/** Applies frozen jersey assignments to eligible players, preserving native command order. */
final class Bb2025Setup implements DecisionRules.Setup {
	private final GameState state;

	Bb2025Setup(GameState state) { this.state = state; }

	public boolean pending() {
		return state.getCurrentStep() != null && state.getCurrentStep().getId() == StepId.SETUP;
	}

	public boolean allowsFormations() { return pending() && state.getGame().getTurnMode() == TurnMode.SETUP; }

	public ClientCommand confirm() {
		if (!pending()) throw new DecisionRejected("WRONG_PHASE");
		return new ClientCommandEndTurn(TurnMode.SETUP, null);
	}

	public List<String> errors(int swarmers) {
		MechanicsFactory factory = state.getGame().getFactory(FactoryType.Factory.MECHANIC);
		SetupMechanic mechanic = (SetupMechanic) factory.forName(Mechanic.Type.SETUP.name());
		return mechanic.setupErrors(state, state.getGame().isHomePlaying(), swarmers);
	}

	public void place(String role, JsonObject request) {
		if (!allowsFormations()) throw new DecisionRejected("WRONG_PHASE");
		new SetupPlayerPlacement(state.getGame(), role, request).applyStaged(state);
	}

	public void deploy(boolean home, Map<String, Integer> jerseys, List<Assignment> formation,
		boolean completeFormation, boolean staged) {
		if (!allowsFormations()) throw new DecisionRejected("WRONG_PHASE");
		Game game = state.getGame();
		Team team = home ? game.getTeamHome() : game.getTeamAway();
		List<Player<?>> available = new ArrayList<>();
		for (Player<?> player : team.getPlayers())
			if (game.getFieldModel().getPlayerState(player).canBeMovedDuringSetup()) available.add(player);
		available.sort(Comparator.comparingInt(player -> jersey(jerseys, player)));
		Map<Player<?>, FieldCoordinate> plan = new LinkedHashMap<>();
		if (formation != null) for (Assignment assignment : formation) {
			available.stream().filter(player -> jersey(jerseys, player) == assignment.jersey()).findFirst()
				.ifPresent(player -> plan.put(player, new FieldCoordinate(12 - assignment.depth(), assignment.column())));
		}
		if (completeFormation) complete(plan, available);
		// Clear this side only. Ineligible players retain their KO/casualty/sent-off boxes.
		for (Player<?> player : available) {
			FieldCoordinate current = game.getFieldModel().getPlayerCoordinate(player);
			if (!FieldCoordinateBounds.FIELD.isInBounds(current)) continue;
			int box = home ? FieldCoordinate.RSV_HOME_X : FieldCoordinate.RSV_AWAY_X;
			int row = 0;
			while (game.getFieldModel().getPlayer(new FieldCoordinate(box, row)) != null) row++;
			FieldCoordinate reserve = new FieldCoordinate(box, row);
			place(state, home, player, home ? reserve : reserve.transform(), staged);
		}
		for (Map.Entry<Player<?>, FieldCoordinate> assignment : plan.entrySet()) {
			// Native away commands mirror x only; rotate template columns to keep the coach's own perspective.
			FieldCoordinate square = assignment.getValue();
			FieldCoordinate commandSquare = home ? square : new FieldCoordinate(square.getX(), 14 - square.getY());
			place(state, home, assignment.getKey(), commandSquare, staged);
		}
	}

    private void place(GameState state, boolean home, Player<?> player, FieldCoordinate square, boolean staged) {
        if (staged) UtilServerSetup.setupPlayer(state, player.getId(), square);
        else state.handleCommand(new ReceivedCommand(new ClientCommandSetupPlayer(player.getId(), square), home));
    }

	private void complete(Map<Player<?>, FieldCoordinate> plan, List<Player<?>> available) {
		int required = Math.min(11, available.size());
        if (required <= 3) plan.clear();
		int minimumLos = Math.min(3, required);
		// Captains must be fielded even when the saved eleven predate their recruitment.
		List<Player<?>> priority = new ArrayList<>(available);
		priority.sort(Comparator.comparing(player -> !player.hasSkillProperty(NamedProperties.needsToBeSetUp)));
		for (Player<?> player : priority) {
			if (plan.containsKey(player)) continue;
			if (plan.size() >= required) {
				if (!player.hasSkillProperty(NamedProperties.needsToBeSetUp)) continue;
				Player<?> replacement = plan.keySet().stream().filter(candidate -> !candidate.hasSkillProperty(NamedProperties.needsToBeSetUp)).findFirst().orElse(null);
				if (replacement == null) continue;
				plan.put(player, plan.remove(replacement));
			} else {
				boolean needsLos = lineCount(plan) < minimumLos;
				plan.put(player, freeSquare(plan, needsLos ? 12 : 11));
			}
		}
		while (lineCount(plan) < minimumLos) {
			// Prefer the wide front row so the backfield keeps its shape.
			Player<?> move = plan.keySet().stream().filter(player -> !FieldCoordinateBounds.LOS_HOME.isInBounds(plan.get(player)))
				.max(Comparator.comparingInt(player -> plan.get(player).getX())).orElseThrow();
			plan.put(move, freeSquare(plan, 12));
		}
	}

	private long lineCount(Map<Player<?>, FieldCoordinate> plan) {
		// Plans use home coordinates until placement mirrors the away side.
		return plan.values().stream().filter(FieldCoordinateBounds.LOS_HOME::isInBounds).count();
	}

	private FieldCoordinate freeSquare(Map<Player<?>, FieldCoordinate> plan, int x) {
		for (int depth = 0; depth < 12; depth++) for (int y : new int[] { 7, 6, 8, 5, 9, 4, 10 }) {
			FieldCoordinate square = new FieldCoordinate(x - depth, y);
			if (!plan.containsValue(square)) return square;
		}
		throw new IllegalStateException("No free formation square");
	}

	private int jersey(Map<String, Integer> jerseys, Player<?> player) {
		if (jerseys.isEmpty()) return player.getNr();
		Integer number = jerseys.get(player.getId());
		if (number == null) throw new IllegalStateException("Unrecognized frozen player");
		return number;
	}
}
