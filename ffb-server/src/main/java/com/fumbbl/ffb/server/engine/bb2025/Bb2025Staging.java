package com.fumbbl.ffb.server.engine.bb2025;

import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.FieldCoordinateBounds;
import com.fumbbl.ffb.PlayerChoiceMode;
import com.fumbbl.ffb.TurnMode;
import com.fumbbl.ffb.dialog.DialogPlayerChoiceParameter;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.net.commands.ClientCommandSetupPlayer;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.engine.Action;
import com.fumbbl.ffb.server.engine.DecisionRejected;
import com.fumbbl.ffb.server.engine.StagingRules;
import com.fumbbl.ffb.server.step.bb2025.kickoff.StepApplyKickoffResult;
import com.fumbbl.ffb.server.util.UtilServerSetup;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Staging is available only at the native procedure itself, never on a nested decision. */
final class Bb2025Staging implements StagingRules {
    private enum Procedure { SETUP, SELECTION, SOLID_DEFENCE, QUICK_SNAP, HIGH_KICK }

    private final GameState state;
    private final Bb2025Setup setup;
    private final Procedure procedure;
    private final StepApplyKickoffResult kickoff;
    private final Map<String, FieldCoordinate> base;
    private final List<Ending> endings;

    static StagingRules current(GameState state, Bb2025Setup setup) {
        if (setup.allowsFormations()) return new Bb2025Staging(state, setup, Procedure.SETUP, null);
        if (!(state.getCurrentStep() instanceof StepApplyKickoffResult kickoff)) return null;
        Game game = state.getGame();
        if (game.getTurnMode() != TurnMode.SOLID_DEFENCE && game.getDialogParameter() instanceof DialogPlayerChoiceParameter dialog
            && (dialog.getPlayerChoiceMode() == PlayerChoiceMode.CHARGE || dialog.getPlayerChoiceMode() == PlayerChoiceMode.QUICK_SNAP
                || dialog.getPlayerChoiceMode() == PlayerChoiceMode.SOLID_DEFENCE))
            return new Bb2025Staging(state, setup, Procedure.SELECTION, kickoff);
        return switch (game.getTurnMode()) {
            case SOLID_DEFENCE -> new Bb2025Staging(state, setup, Procedure.SOLID_DEFENCE, kickoff);
            case QUICK_SNAP -> new Bb2025Staging(state, setup, Procedure.QUICK_SNAP, kickoff);
            case HIGH_KICK -> new Bb2025Staging(state, setup, Procedure.HIGH_KICK, kickoff);
            default -> null;
        };
    }

    private Bb2025Staging(GameState state, Bb2025Setup setup, Procedure procedure, StepApplyKickoffResult kickoff) {
        this.state = state;
        this.setup = setup;
        this.procedure = procedure;
        this.kickoff = kickoff;
        Game game = state.getGame();
        var field = game.getFieldModel();
        Map<String, FieldCoordinate> positions = new HashMap<>();
        var ids = switch (procedure) {
            case SELECTION -> Set.of(((DialogPlayerChoiceParameter) game.getDialogParameter()).getPlayerIds());
            case SOLID_DEFENCE, QUICK_SNAP -> Set.copyOf(kickoff.selectedParticipantIds());
            default -> Set.<String>of();
        };
        for (Player<?> player : game.getActingTeam().getPlayers()) {
            FieldCoordinate from = field.getPlayerCoordinate(player);
            if (from == null) continue;
            boolean active = FieldCoordinateBounds.FIELD.isInBounds(from) && field.getPlayerState(player).isActive();
            boolean eligible = switch (procedure) {
                case SETUP -> field.getPlayerState(player).canBeMovedDuringSetup();
                case SELECTION -> ids.contains(player.getId());
                case SOLID_DEFENCE -> !kickoff.usesPitchRedeployment() || ids.contains(player.getId());
                case QUICK_SNAP -> active && ids.contains(player.getId());
                case HIGH_KICK -> active;
            };
            if (eligible) positions.put(player.getId(), from);
        }
        base = Map.copyOf(positions);
        endings = switch (procedure) {
            case SETUP -> List.of(new Ending("confirm", null, Outcome.COMMIT_POSITIONS));
            case SELECTION -> List.of(new Ending("action", "event-confirm", Outcome.CONFIRM_SELECTION),
                new Ending("action", "decline-event", Outcome.DISCARD));
            case SOLID_DEFENCE -> List.of(new Ending("action", "confirm-solid-defence", Outcome.COMMIT_POSITIONS));
            case HIGH_KICK, QUICK_SNAP -> List.of(new Ending("action", "end-event", Outcome.COMMIT_POSITIONS));
        };
    }

    public Kind kind() { return procedure == Procedure.SETUP ? Kind.SETUP : Kind.KICKOFF; }
    public int committedAdjustments() { return kickoff == null ? 0 : kickoff.committedAdjustments(); }
    public Map<String, FieldCoordinate> basePositions() { return base; }
    public List<Ending> endings() { return endings; }

    public Change classify(String operation, Action offered) {
        if ("concede".equals(operation)) return new Ending(operation, null, Outcome.DISCARD);
        for (Ending end : endings)
            if (end.operation().equals(operation) && (end.actionId() == null || offered != null && end.actionId().equals(offered.id)))
                return end;
        if (procedure == Procedure.SETUP) {
            if ("place".equals(operation)) return adjustment(Edit.PLACE);
            if ("formation".equals(operation)) return adjustment(Edit.FORMATION);
        }
        if (offered == null) return null;
        if (offered.id.startsWith("event-pick:") && base.containsKey(offered.targetPlayerId)) return adjustment(Edit.TOGGLE);
        if (!(offered.command instanceof ClientCommandSetupPlayer move) || !base.containsKey(move.getPlayerId())) return null;
        if (procedure == Procedure.QUICK_SNAP && trapDoor(offered.targetSquare))
            return new Ending(operation, offered.id, Outcome.COMMIT_POSITIONS);
        return adjustment(Edit.MOVE);
    }

    private Adjustment adjustment(Edit edit) {
        return new Adjustment(edit, Set.of(edit == Edit.TOGGLE ? Effect.SELECTION : Effect.POSITION), endings.getFirst());
    }

    private boolean trapDoor(FieldCoordinate to) {
        return state.getGame().getFieldModel().getTrapDoors().stream().anyMatch(trap -> to.equals(trap.getCoordinate()));
    }

    public List<String> errors(Set<String> selection) {
        if (procedure == Procedure.SETUP) return setup.errors(0);
        if (procedure == Procedure.SOLID_DEFENCE) return setup.errors(state.getKickingSwarmers());
        if (procedure == Procedure.SELECTION) {
            var dialog = (DialogPlayerChoiceParameter) state.getGame().getDialogParameter();
            return base.keySet().containsAll(selection) && selection.size() >= dialog.getMinSelects()
                && selection.size() <= dialog.getMaxSelects() ? List.of() : List.of("INVALID_OPTION");
        }
        Game game = state.getGame();
        var field = game.getFieldModel();
        int moved = 0;
        for (var entry : base.entrySet()) {
            Player<?> player = game.getPlayerById(entry.getKey());
            FieldCoordinate to = field.getPlayerCoordinate(player);
            if (entry.getValue().equals(to)) continue;
            moved++;
            if (!FieldCoordinateBounds.FIELD.isInBounds(to) || field.getPlayer(to) != player
                || (procedure == Procedure.QUICK_SNAP
                    ? !entry.getValue().isAdjacent(to) || trapDoor(to) || field.getPlayerState(player).isActive()
                    : !to.equals(field.getBallCoordinate()))) return List.of("INVALID_OPTION");
        }
        int allowed = procedure == Procedure.HIGH_KICK ? 1 : kickoff.allowedParticipants();
        return moved + kickoff.completedParticipants() <= allowed ? List.of() : List.of("INVALID_OPTION");
    }

    public void place(Action offered) {
        var move = (ClientCommandSetupPlayer) offered.command;
        Game game = state.getGame();
        var field = game.getFieldModel();
        Player<?> player = game.getPlayerById(move.getPlayerId());
        if (procedure == Procedure.QUICK_SNAP && trapDoor(offered.targetSquare)) throw new DecisionRejected("INVALID_OPTION");
        if (procedure == Procedure.SOLID_DEFENCE && FieldCoordinateBounds.FIELD.isInBounds(field.getPlayerCoordinate(player))) {
            Player<?> occupant = field.getPlayer(offered.targetSquare);
            if (occupant != null) field.setPlayerCoordinate(occupant, field.getPlayerCoordinate(player));
            field.setPlayerCoordinate(player, offered.targetSquare);
        } else {
            UtilServerSetup.setupPlayer(state, move.getPlayerId(), move.getCoordinate());
        }
    }

    public void committed(int moved) {
        if (procedure == Procedure.QUICK_SNAP && moved > 0) kickoff.commitQuickSnapMoves(moved);
    }
}
