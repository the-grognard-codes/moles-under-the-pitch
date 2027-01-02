package com.fumbbl.ffb.test;

import com.fumbbl.ffb.net.commands.ServerCommandModelSync;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.match.CompactSessionFixture;
import com.fumbbl.ffb.server.match.SetupSession;
import com.fumbbl.ffb.server.match.SyntheticBoard;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import com.eclipsesource.json.JsonObject;

/** Keeps injected engine fixtures on the same presentation-observer path as a real session. */
final class SetupSessionFixtureState extends GameState {
    private Object blockPresentation;
    private Method observeBlockSync;

    SetupSessionFixtureState() throws IOException {
        super(new TestServer().getServer());
    }

    static JsonObject actingView(CompactSessionFixture session) {
        String actor = session.spectatorView().getString("actor", null);
        return session.reply("inspect", "ACCEPTED", false, actor).get("state").asObject();
    }

    void attachTo(CompactSessionFixture session) throws ReflectiveOperationException {
        Field presentation = SetupSession.class.getDeclaredField("blockPresentation");
        presentation.setAccessible(true);
        blockPresentation = presentation.get(session.engine());
        observeBlockSync = blockPresentation.getClass().getDeclaredMethod("observe", GameState.class, ServerCommandModelSync.class);
        observeBlockSync.setAccessible(true);
        replaceState(session, this);
    }

    static void replaceState(CompactSessionFixture session, GameState replacement) throws ReflectiveOperationException {
        Field engine = SetupSession.class.getDeclaredField("state");
        engine.setAccessible(true);
        // GameStateBuilder supplies the synthetic board. Retain the session's frozen play options for restart.
        GameState original = (GameState) engine.get(session.engine());
        replacement.getGame().getOptions().init(original.getGame().getOptions());
        new SyntheticBoard(session).attach(replacement);
    }

    @Override public void observeModelSync(ServerCommandModelSync sync) {
        if (blockPresentation == null) return;
        try {
            observeBlockSync.invoke(blockPresentation, this, sync);
        } catch (IllegalAccessException | InvocationTargetException failure) {
            throw new IllegalStateException("Cannot observe fixture block presentation", failure);
        }
    }
}
