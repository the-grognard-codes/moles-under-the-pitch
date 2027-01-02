package com.fumbbl.ffb.server.engine;

import com.fumbbl.ffb.FieldCoordinate;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** A single native pause. The keys of the base board are the eligible participants. */
public interface StagingRules {
    enum Kind { SETUP, KICKOFF }
    enum Outcome { COMMIT_POSITIONS, CONFIRM_SELECTION, DISCARD }
    enum Edit { PLACE, FORMATION, MOVE, TOGGLE }
    enum Effect { POSITION, SELECTION, ROLL, HIDDEN_INFORMATION, OPPONENT_DECISION, REACTION }

    sealed interface Change permits Adjustment, Ending { }

    /** An action ID is local to this offer. A null ID denotes a protocol operation. */
    record Ending(String operation, String actionId, Outcome outcome) implements Change {
        public Ending {
            if (operation == null || operation.isBlank() || outcome == null
                || ("action".equals(operation) && (actionId == null || actionId.isBlank())))
                throw new IllegalArgumentException("Missing stage ending");
        }
    }

    record Adjustment(Edit edit, Set<Effect> effects, Ending confirmation) implements Change {
        public Adjustment {
            effects = Set.copyOf(effects);
            if (edit == null || confirmation == null || confirmation.outcome() == Outcome.DISCARD
                || edit != Edit.TOGGLE && confirmation.outcome() != Outcome.COMMIT_POSITIONS
                || !effects.equals(Set.of(edit == Edit.TOGGLE ? Effect.SELECTION : Effect.POSITION)))
                throw new IllegalArgumentException("Unsafe or unconfirmed staged adjustment");
        }
    }

    Kind kind();
    int committedAdjustments();
    Map<String, FieldCoordinate> basePositions();
    /** In forced-confirmation preference order. */
    List<Ending> endings();
    /** Only a current, server-offered action can be classified as an event adjustment. */
    Change classify(String operation, Action offered);
    /** Called on the visible board. An empty result means the full layout or selection is legal. */
    List<String> errors(Set<String> selection);
    void place(Action offered);
    /** Account for already applied safe moves before continuing through a durable entry. */
    void committed(int moved);
}
