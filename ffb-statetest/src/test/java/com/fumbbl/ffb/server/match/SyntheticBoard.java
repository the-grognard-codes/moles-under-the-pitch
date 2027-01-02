package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.engine.RulesSession;

import java.lang.reflect.Field;

/** The state tests inject native boards. Replace all bindings to the original board together. */
public final class SyntheticBoard {
    private final SetupSession engine;

    public SyntheticBoard(CompactSessionFixture session) {
        engine = session.engine();
    }

    public void attach(GameState state) throws ReflectiveOperationException {
        var rules = (RulesSession) field("rules").get(engine);
        var document = (MatchDocument) field("document").get(engine);
        var decisions = rules.decisions().bind(state);
        field("state").set(engine, state);
        field("decisions").set(engine, decisions);
        field("movementRules").set(engine, decisions.movement());
        field("reactiveDecision").set(engine, decisions.reaction());
        field("staging").set(engine, new SetupStaging(state, document, decisions.setup()));
    }

    private Field field(String name) throws NoSuchFieldException {
        var field = SetupSession.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
