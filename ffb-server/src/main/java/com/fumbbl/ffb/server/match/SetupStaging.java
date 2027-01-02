package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.engine.Action;
import com.fumbbl.ffb.server.engine.DecisionRules;
import com.fumbbl.ffb.server.engine.StagingRules;
import com.fumbbl.ffb.server.engine.StagingRules.Adjustment;
import com.fumbbl.ffb.server.engine.StagingRules.Ending;
import com.fumbbl.ffb.server.engine.StagingRules.Kind;
import com.fumbbl.ffb.server.engine.StagingRules.Outcome;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;

/** Owns the transient board, request identities and technical limits on the match worker. */
final class SetupStaging {
	static final int SETUP_ADJUSTMENT_LIMIT = 100;
	private static final int KICKOFF_ADJUSTMENT_LIMIT = 50;

	private final GameState state;
	private final MatchDocument document;
	private final DecisionRules decisions;
	private final SavedFormationDeployment formations;
	private final StagedPlacements overlay = new StagedPlacements();
	private final Map<String, String> requests = new LinkedHashMap<>();
	private final Set<String> selection = new LinkedHashSet<>();
	private StagingRules pending;

	SetupStaging(GameState state, MatchDocument document, DecisionRules decisions) {
		this.state = state;
		this.document = document;
		this.decisions = decisions;
		formations = new SavedFormationDeployment(decisions.setup());
	}

	StagingRules current() { return pending == null ? decisions.staging() : pending; }

	/** Read-only probe for replay and simulation. Dispatch classifies the actual offer once. */
	boolean isStagedRequest(JsonObject request, int revision, Supplier<List<Action>> available) {
		var rules = current();
		if (rules == null) return false;
		String operation = request.getString("operation", "");
		Action offered = null;
		if ("action".equals(operation)) {
			String id = request.getString("actionId", "");
			offered = project(available).stream().filter(action -> id.equals(revision + ":" + action.id)).findFirst().orElse(null);
		}
		return rules.classify(operation, offered) instanceof Adjustment;
	}

	// A retry can arrive after the original offer disappeared, for example on the last adjustment.
	boolean accepted(String fingerprint) { return requests.containsValue(fingerprint); }

	boolean duplicate(String key, String fingerprint) {
		String prior = requests.get(key);
		if (prior == null) return false;
		if (!prior.equals(fingerprint)) throw new MatchService.Failure("REQUEST_ID_REUSED");
		return true;
	}

	void stage(StagingRules rules, Adjustment adjustment, Action offered, String role, JsonObject request,
		String key, String fingerprint) {
		if (exhausted(rules, sequence()) || request.get("playerIds") != null
			|| !rules.endings().contains(adjustment.confirmation())) throw new MatchService.Failure("INVALID_OPTION");
		boolean home = "home".equals(role);
		if (adjustment.edit() == StagingRules.Edit.TOGGLE) {
			String player = offered.targetPlayerId;
			if (!rules.basePositions().containsKey(player)) throw new MatchService.Failure("INVALID_OPTION");
			if (!selection.remove(player)) selection.add(player);
		} else {
			adjust(rules, () -> {
				switch (adjustment.edit()) {
					case PLACE -> decisions.setup().place(role, request);
					case FORMATION -> formations.applyStaged(state, home, frozenTeam(home), request.getInt("formationIndex", -1));
					case MOVE -> rules.place(offered);
					default -> throw new MatchService.Failure("INVALID_OPTION");
				}
			});
		}
		pending = rules;
		requests.put(key, fingerprint);
		if (exhausted(rules, sequence())) ensureLegal(rules, role, false);
	}

	private void adjust(StagingRules rules, Runnable adjustment) {
		var game = state.getGame();
		overlay.adjust(game.getFieldModel(), game.getActingTeam(), rules.basePositions(), adjustment);
	}

	JsonArray errors(StagingRules rules) {
		JsonArray errors = new JsonArray();
		project(() -> rules.errors(Set.copyOf(selection))).forEach(errors::add);
		return errors;
	}

	private void ensureLegal(StagingRules rules, String role, boolean forced) {
		if (errors(rules).isEmpty()) return;
		overlay.revert();
		selection.clear();
		// At the cap prefer the legal base. On expiry deploy the coach's preferred setup first.
		if (rules.kind() == Kind.SETUP && (forced || !errors(rules).isEmpty()))
			adjust(rules, () -> deployDefault(role, true));
		if (!errors(rules).isEmpty()) throw new MatchService.Failure("INVALID_OPTION");
	}

	void deployDefault(String role, boolean quiet) {
		boolean home = "home".equals(role);
		formations.applyDefault(state, home, frozenTeam(home), quiet);
	}

	/** Controlled worker entry only. Display clocks and disconnects do not call this. */
	JsonObject forcedConfirmation(String role, int revision, Supplier<List<Action>> available) {
		var rules = current();
		if (rules == null) throw new MatchService.Failure("WRONG_PHASE");
		ensureLegal(rules, role, true);
		List<Action> offers = project(available);
		String id = "stage-timeout-" + revision;
		while (requests.containsKey(role + "\n" + id)) id += "-";
		for (Ending end : rules.endings()) {
			JsonObject request = new JsonObject().add("requestId", id)
				.add("expectedRevision", revision).add("operation", end.operation());
			if (end.actionId() == null) return request;
			if (offers.stream().anyMatch(action -> action.id.equals(end.actionId()) && action.role.equals(role)))
				return request.add("actionId", revision + ":" + end.actionId());
		}
		throw new MatchService.Failure("WRONG_PHASE");
	}

	<T> T project(Supplier<T> projection) {
		return overlay.project(state.getGame().getFieldModel(), projection);
	}

	void finish(StagingRules rules, Ending end) {
		if (end == null) return;
		if (end.outcome() == Outcome.COMMIT_POSITIONS) {
			overlay.commit(state.getGame().getFieldModel());
			rules.committed(movedCount());
		}
		overlay.clear();
		requests.clear();
		selection.clear();
		pending = null;
	}

	JsonObject message(String matchId, int revision) {
		boolean selecting = pending != null && pending.endings().stream().anyMatch(end -> end.outcome() == Outcome.CONFIRM_SELECTION);
		return new StagedPlacementMessage().encode(matchId, revision, sequence(), overlay.squares(), selecting ? selection : Set.of());
	}

	int sequence() { return requests.size(); }
	int movedCount() { return overlay.movedCount(); }
	Set<String> selection() { return selection; }

	boolean setupExhausted() {
		return pending != null && pending.kind() == Kind.SETUP && exhausted(pending, sequence());
	}

	boolean exhausted(StagingRules rules, int adjustments) {
		if (rules == null) return false;
		int limit = rules.kind() == Kind.SETUP ? SETUP_ADJUSTMENT_LIMIT : KICKOFF_ADJUSTMENT_LIMIT;
		return adjustments >= limit || rules.committedAdjustments() >= limit - adjustments;
	}

	private FrozenTeam frozenTeam(boolean home) { return home ? document.home.team : document.away.team; }
}
