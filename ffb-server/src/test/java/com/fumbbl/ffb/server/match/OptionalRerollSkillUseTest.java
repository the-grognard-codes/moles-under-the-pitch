package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.CatchScatterThrowInMode;
import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.PlayerAction;
import com.fumbbl.ffb.PlayerState;
import com.fumbbl.ffb.ReRollSource;
import com.fumbbl.ffb.ReRollSources;
import com.fumbbl.ffb.dialog.DialogReRollPropertiesParameter;
import com.fumbbl.ffb.dialog.DialogSkillUseParameter;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.model.RosterPlayer;
import com.fumbbl.ffb.model.skill.Skill;
import com.fumbbl.ffb.net.commands.ClientCommandUseReRoll;
import com.fumbbl.ffb.net.commands.ClientCommandUseSkill;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.net.ReceivedCommand;
import com.fumbbl.ffb.server.skilluse.SkillUsePreferences.Mode;
import com.fumbbl.ffb.server.skilluse.SkillUsePreferences.UseCase;
import com.fumbbl.ffb.server.skilluse.SkillUsePreferences;
import com.fumbbl.ffb.server.step.AbstractStepWithReRoll;
import com.fumbbl.ffb.server.step.StepAction;
import com.fumbbl.ffb.server.step.StepParameter;
import com.fumbbl.ffb.server.step.StepParameterKey;
import com.fumbbl.ffb.server.step.StepParameterSet;
import com.fumbbl.ffb.server.step.bb2025.move.StepGoForIt;
import com.fumbbl.ffb.server.step.bb2025.move.StepMoveDodge;
import com.fumbbl.ffb.server.step.bb2025.move.StepPickUp;
import com.fumbbl.ffb.server.step.bb2025.shared.StepCatchScatterThrowIn;
import com.fumbbl.ffb.util.UtilBox;

import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OptionalRerollSkillUseTest {
    private final UseCase[] cases = {UseCase.DODGE_MOVEMENT, UseCase.SURE_FEET, UseCase.SURE_HANDS, UseCase.CATCH};

    @Test void answeringAnOlderCombinedRerollPromptDoesNotApplyChangedPolicyToItsStaleSkill() throws Exception {
        Fixture fixture = new Fixture(UseCase.DODGE_MOVEMENT, Mode.ALWAYS_ASK);
        fixture.game.getTurnData().setReRolls(1);
        fixture.game.getActingPlayer().markSkillUsed(fixture.skill);
        fixture.state.pushCurrentStepOnStack(); fixture.state.getStepStack().push(fixture.step); fixture.state.startNextStep();
        DialogReRollPropertiesParameter menu = (DialogReRollPropertiesParameter) fixture.game.getDialogParameter();
        JsonObject oldMenu = menu.toJsonValue();
        com.fumbbl.ffb.json.IJsonOption.SKILL.addTo(oldMenu, fixture.skill);
        DialogReRollPropertiesParameter restoredMenu = new DialogReRollPropertiesParameter().initFrom(fixture.game.getRules(), oldMenu);
        fixture.game.setDialogParameter(restoredMenu);
        fixture.configure(Mode.ALWAYS_USE);
        fixture.state.handleCommand(new ReceivedCommand(new ClientCommandUseReRoll(menu.getReRolledAction(), ReRollSources.TEAM_RE_ROLL), true));
        assertEquals(2, fixture.rolls.get());
        assertFalse(fixture.game.getDialogParameter() == restoredMenu);
    }

    @Test void asksBeforeSpendingAndAcceptsExactlyOneRerollEvenAfterPreferenceChanges() throws Exception {
        for (UseCase useCase : cases) {
            Fixture fixture = new Fixture(useCase, Mode.ALWAYS_ASK);
            fixture.step.start();
            assertEquals(1, fixture.rolls.get(), useCase.name());
            assertTrue(fixture.game.getDialogParameter() instanceof DialogSkillUseParameter, useCase.name());
            assertEquals(fixture.player.getId(), ((DialogSkillUseParameter) fixture.game.getDialogParameter()).getPlayerId());
            fixture.configure(Mode.ALWAYS_USE);
            fixture.step.initFrom(fixture.game.getRules(), fixture.step.toJsonValue());
            assertEquals(1, fixture.rolls.get(), "Deserialization must not execute a decision");
            fixture.step.handleCommand(fixture.answer(true));
            assertEquals(2, fixture.rolls.get(), useCase.name());
            assertEquals(StepAction.NEXT_STEP, fixture.step.getResult().getNextAction(), useCase.name());
        }
    }

    @Test void decliningAvailableSkillAcceptsOriginalRollWithoutOfferingTeamOrPro() throws Exception {
        for (UseCase useCase : cases) {
            Fixture fixture = new Fixture(useCase, Mode.ALWAYS_ASK);
            ((RosterPlayer) fixture.player).addSkill(fixture.game.getRules().getSkillFactory().forName("Pro"));
            fixture.game.getTurnData().setReRolls(1);
            fixture.step.start();
            fixture.step.handleCommand(fixture.answer(false));
            assertEquals(1, fixture.rolls.get(), useCase.name());
            assertEquals(1, fixture.game.getTurnData().getReRolls());
            assertFalse(fixture.game.getFieldModel().getPlayerState(fixture.player).hasUsedPro());
            assertFalse(fixture.game.getDialogParameter() instanceof DialogReRollPropertiesParameter, useCase.name());
            assertFalse(fixture.game.getDialogParameter() instanceof DialogSkillUseParameter, useCase.name());
        }
    }

    @Test void alwaysUseKeepsNativeAutomaticRerollsWithoutOpeningAPrompt() throws Exception {
        for (UseCase useCase : cases) {
            Fixture fixture = new Fixture(useCase, Mode.ALWAYS_USE);
            fixture.step.start();
            assertEquals(2, fixture.rolls.get(), useCase.name());
            assertFalse(fixture.game.getDialogParameter() instanceof DialogSkillUseParameter, useCase.name());
            assertEquals(StepAction.NEXT_STEP, fixture.step.getResult().getNextAction(), useCase.name());
        }
    }

    @Test void laterRollWithSpentLimitedSkillCanUseTeamOrPro() throws Exception {
        for (UseCase useCase : new UseCase[] {UseCase.DODGE_MOVEMENT, UseCase.SURE_FEET}) {
            for (ReRollSource source : new ReRollSource[] {ReRollSources.TEAM_RE_ROLL, ReRollSources.PRO}) {
                Fixture fixture = new Fixture(useCase, Mode.ALWAYS_ASK);
                fixture.game.getActingPlayer().markSkillUsed(fixture.skill);
                ((RosterPlayer) fixture.player).addSkill(fixture.game.getRules().getSkillFactory().forName("Pro"));
                fixture.game.getTurnData().setReRolls(1);
                fixture.step.start();
                assertTrue(fixture.game.getDialogParameter() instanceof DialogReRollPropertiesParameter, useCase.name());
                DialogReRollPropertiesParameter alternatives = (DialogReRollPropertiesParameter) fixture.game.getDialogParameter();
                assertNull(alternatives.getReRollSkill(), "A skill spent on an earlier roll is unavailable");
                fixture.step.handleCommand(new ReceivedCommand(new ClientCommandUseReRoll(alternatives.getReRolledAction(), source), true));
                assertEquals(source == ReRollSources.PRO ? 3 : 2, fixture.rolls.get());
                assertEquals(source == ReRollSources.PRO ? 1 : 0, fixture.game.getTurnData().getReRolls());
                assertEquals(StepAction.NEXT_STEP, fixture.step.getResult().getNextAction());
            }
        }
    }

    @Test void failingTheSkillRerollCannotOfferAnotherSourceForTheSameRoll() throws Exception {
        for (UseCase useCase : cases) {
            Fixture fixture = new Fixture(useCase, Mode.ALWAYS_ASK);
            ((RosterPlayer) fixture.player).addSkill(fixture.game.getRules().getSkillFactory().forName("Pro"));
            fixture.game.getTurnData().setReRolls(1);
            fixture.state.getDiceRoller().setRecoveryRoll(sides -> { fixture.rolls.incrementAndGet(); return 1; });
            fixture.step.start();
            fixture.step.handleCommand(fixture.answer(true));
            assertEquals(2, fixture.rolls.get(), useCase.name());
            assertEquals(1, fixture.game.getTurnData().getReRolls());
            assertFalse(fixture.game.getFieldModel().getPlayerState(fixture.player).hasUsedPro());
            assertFalse(fixture.game.getDialogParameter() instanceof DialogReRollPropertiesParameter);
        }
    }

    @Test void decliningAvailableSkillThroughExecutorDoesNotSpendOtherResourcesOrLeaveAStaleMenu() throws Exception {
        for (UseCase useCase : cases) {
            Fixture fixture = new Fixture(useCase, Mode.ALWAYS_ASK);
            ((RosterPlayer) fixture.player).addSkill(fixture.game.getRules().getSkillFactory().forName("Pro"));
            fixture.game.getTurnData().setReRolls(1);
            fixture.state.pushCurrentStepOnStack(); fixture.state.getStepStack().push(fixture.step); fixture.state.startNextStep();
            fixture.state.handleCommand(fixture.answer(false));
            assertEquals(useCase == UseCase.CATCH ? 2 : 1, fixture.rolls.get(), "A declined catch still rolls its native bounce: " + useCase);
            assertFalse(fixture.game.getFieldModel().getPlayerState(fixture.player).hasUsedPro());
            assertEquals(1, fixture.game.getTurnData().getReRolls());
            assertFalse(fixture.game.getDialogParameter() instanceof DialogReRollPropertiesParameter, useCase.name());
        }
    }

    @Test void catchRerollRecoversOldThrowerPointerWithoutChangingChoicesOrDeadline() throws Exception {
        Fixture fixture = new Fixture(UseCase.CATCH, Mode.ALWAYS_ASK);
        ((RosterPlayer) fixture.player).removeSkill(fixture.skill);
        Player<?> thrower = fixture.game.getTeamHome().getPlayers()[0];
        fixture.place(thrower, 5, 7);
        fixture.game.getActingPlayer().setPlayerId(thrower.getId());
        fixture.game.getActingPlayer().setPlayerAction(PlayerAction.PASS);
        fixture.game.setThrowerId(thrower.getId());
        fixture.game.setThrowerAction(PlayerAction.PASS);
        fixture.game.setPassCoordinate(new FieldCoordinate(9, 7));
        fixture.step.setParameter(StepParameter.from(StepParameterKey.CATCH_SCATTER_THROW_IN_MODE, CatchScatterThrowInMode.CATCH_ACCURATE_PASS));
        fixture.game.getTurnData().setReRolls(1);
        fixture.state.pushCurrentStepOnStack(); fixture.state.getStepStack().push(fixture.step); fixture.state.startNextStep();
        fixture.base.session.expireReactiveDecision(System.currentTimeMillis());
        JsonObject before = fixture.base.session.decorateSaveResume(fixture.base.session.reply("load", "ACCEPTED", false, "home")).get("state").asObject();
        assertEquals(fixture.player.getId(), ((DialogReRollPropertiesParameter) fixture.game.getDialogParameter()).getPlayerId());
        for (JsonValue value : before.get("actions").asArray())
            assertEquals(fixture.player.getId(), value.asObject().getString("sourcePlayerId", null));
        JsonObject payload = JsonObject.readFrom(CompactSessionFixture.snapshot(fixture.base.session));
        for (String seat : new String[] { "homeView", "awayView" })
            for (JsonValue value : payload.get(seat).asObject().get("actions").asArray())
                value.asObject().set("sourcePlayerId", thrower.getId());
        String legacy = new RecoveryArtifactJson().encode(payload, 128 * 1024 * 1024);
        SetupSession restored = new CompactSessionFixture(fixture.base.server, fixture.base.document, legacy, false, false);
        JsonObject after = restored.decorateSaveResume(restored.reply("load", "ACCEPTED", false, "home")).get("state").asObject();
        assertEquals(before.get("actions"), after.get("actions"), "Native choices survive while the graphical owner is corrected");
        assertEquals(before.get("reaction").asObject().get("expiresAt"), after.get("reaction").asObject().get("expiresAt"), "Recovery preserves the authoritative deadline");
        assertEquals(1, fixture.rolls.get(), "Recovery cannot roll again");
        payload.get("homeView").asObject().get("actions").asArray().get(0).asObject().set("sourcePlayerId", "unrelated-player");
        MatchService.Failure invalid = assertThrows(MatchService.Failure.class, () -> new CompactSessionFixture(fixture.base.server, fixture.base.document, new RecoveryArtifactJson().encode(payload, 128 * 1024 * 1024)));
        assertEquals("RECOVERY_CORRUPT", invalid.code, "Only the historical thrower mapping is compatible");
    }

    @Test void openSkillRerollsRecoverWithTheirDeadlineAndTimeoutAcceptsOriginalRollWithoutFallback() throws Exception {
        for (UseCase useCase : cases) {
            Fixture fixture = new Fixture(useCase, Mode.ALWAYS_ASK);
            fixture.game.getTurnData().setReRolls(1);
            fixture.state.pushCurrentStepOnStack();
            fixture.state.getStepStack().push(fixture.step);
            fixture.state.startNextStep();
            fixture.base.session.expireReactiveDecision(System.currentTimeMillis());
            JsonObject before = fixture.base.session.decorateSaveResume(fixture.base.session.reply("load", "ACCEPTED", false, "home"))
                .get("state").asObject().get("reaction").asObject();
            assertEquals("home", before.getString("actor", null));
            long deadline = before.getLong("expiresAt", -1);
            fixture.configure(Mode.ALWAYS_USE);
            SetupSession recovered = CompactSessionFixture.restart(fixture.base.server, fixture.base.document, fixture.base.session);
            recovered.configureSkillUsePreferences(SkillUsePreferences.defaults(), SkillUsePreferences.defaults());
            Field field = SetupSession.class.getDeclaredField("state"); field.setAccessible(true);
            GameState state = (GameState) field.get(recovered);
            state.getDiceRoller().setRecoveryRoll(sides -> {
                if (sides == 8 && useCase == UseCase.CATCH) return 6;
                throw new AssertionError("Timeout cannot reroll the failed skill roll");
            });
            assertFalse(recovered.expireReactiveDecision(deadline - 1));
            JsonObject after = recovered.decorateSaveResume(recovered.reply("load", "ACCEPTED", false, "home"))
                .get("state").asObject().get("reaction").asObject();
            assertEquals(before.getString("id", null), after.getString("id", null));
            assertEquals(deadline, after.getLong("expiresAt", -1));
            assertTrue(recovered.expireReactiveDecision(deadline));
            assertFalse(recovered.isFailed());
            assertEquals(1, state.getGame().getTurnData().getReRolls());
            assertFalse(state.getGame().getDialogParameter() instanceof DialogReRollPropertiesParameter);
            JsonObject remainingView = recovered.decorateSaveResume(recovered.reply("load", "ACCEPTED", false, "home")).get("state").asObject();
            if (remainingView.get("reaction") != null) {
                JsonObject remaining = remainingView.get("reaction").asObject();
                assertFalse(remaining.getString("title", "").contains("re-roll"), "No replacement reroll prompt after timeout");
                assertFalse(before.getString("id", null).equals(remaining.getString("id", null)));
            }
        }
    }

    @Test void tackleMovementDecisionRetainsOriginalRollAndDecliningAllowsDodgeReroll() throws Exception {
        Fixture fixture = new Fixture(UseCase.DODGE_MOVEMENT, Mode.ALWAYS_USE);
        Player<?> tackler = fixture.game.getTeamAway().getPlayers()[0];
        Skill tackle = fixture.game.getRules().getSkillFactory().forName("Tackle");
        ((RosterPlayer) tackler).addSkill(tackle);
        fixture.state.getOptionalSkillUse().configure(SkillUsePreferences.defaults(),
            SkillUsePreferences.defaults().with(UseCase.TACKLE_MOVEMENT, Mode.ALWAYS_ASK));
        fixture.step.start();
        assertEquals(1, fixture.rolls.get());
        assertEquals(tackler.getId(), ((DialogSkillUseParameter) fixture.game.getDialogParameter()).getPlayerId());
        fixture.step.handleCommand(new ReceivedCommand(new ClientCommandUseSkill(tackle, false, tackler.getId(), null, false), false));
        assertEquals(2, fixture.rolls.get());
        assertEquals(StepAction.NEXT_STEP, fixture.step.getResult().getNextAction());
    }

    @Test void dodgePolicyAlsoAppliesToTheNativePreDivingTackleRerollChoice() throws Exception {
        for (Mode mode : Mode.values()) {
            Fixture fixture = new Fixture(UseCase.DODGE_MOVEMENT, mode);
			fixture.place(fixture.game.getTeamAway().getPlayers()[0], 7, 8);
            ((RosterPlayer) fixture.game.getTeamAway().getPlayers()[0]).addSkill(
                fixture.game.getRules().getSkillFactory().forName("Diving Tackle"));
            fixture.state.getDiceRoller().setRecoveryRoll(sides -> fixture.rolls.getAndIncrement() == 0 ? 3 : 6);
            fixture.step.start();
            assertEquals(1, fixture.rolls.get());
            if (mode == Mode.ALWAYS_ASK) {
                assertTrue(fixture.game.getDialogParameter() instanceof DialogSkillUseParameter);
                fixture.step.handleCommand(fixture.answer(false));
                assertEquals(1, fixture.rolls.get(), "Declining Dodge keeps the successful original roll for the Diving Tackle decision");
            } else {
                assertTrue(fixture.game.getDialogParameter() instanceof DialogReRollPropertiesParameter);
                fixture.step.handleCommand(new ReceivedCommand(fixture.state.getOptionalSkillUse().automaticCommand(), true));
                assertEquals(2, fixture.rolls.get());
            }
            assertEquals(StepAction.NEXT_STEP, fixture.step.getResult().getNextAction());
        }
    }

    @Test void tackleSkipsSuccessfulDodgesAndRestoresAFailedRollWithoutRollingAgain() throws Exception {
        for (boolean success : new boolean[] {false, true}) {
            Fixture fixture = new Fixture(UseCase.DODGE_MOVEMENT, Mode.ALWAYS_USE);
            Player<?> opponent = fixture.game.getTeamAway().getPlayers()[0];
            Skill tackle = fixture.game.getRules().getSkillFactory().forName("Tackle");
            ((RosterPlayer) opponent).addSkill(tackle);
            fixture.game.getTurnData().setReRolls(1);
            fixture.state.getOptionalSkillUse().configure(SkillUsePreferences.defaults(),
                SkillUsePreferences.defaults().with(UseCase.TACKLE_MOVEMENT, Mode.ALWAYS_ASK));
            fixture.state.getDiceRoller().setRecoveryRoll(sides -> { fixture.rolls.incrementAndGet(); return success ? 6 : 1; });
            fixture.step.start();
            assertEquals(1, fixture.rolls.get());
            if (success) assertFalse(fixture.step.getOptionalSkillChoices().pending());
            else {
                fixture.step.initFrom(fixture.game.getRules(), fixture.step.toJsonValue());
                fixture.step.handleCommand(new ReceivedCommand(new ClientCommandUseSkill(tackle, true, opponent.getId(), null, false), false));
                assertEquals(1, fixture.rolls.get());
                assertTrue(fixture.game.getDialogParameter() instanceof DialogReRollPropertiesParameter);
                assertNull(((DialogReRollPropertiesParameter) fixture.game.getDialogParameter()).getReRollSkill());
            }
        }
    }

    private static final class Fixture {
        final SetupSessionMovementTest.Fixture base;
        final GameState state;
        final Game game;
        final Player<?> player;
        final Skill skill;
        final UseCase useCase;
        final AbstractStepWithReRoll step;
        final AtomicInteger rolls = new AtomicInteger();

        Fixture(UseCase useCase, Mode mode) throws Exception {
            this.useCase = useCase;
            base = new SetupSessionMovementTest.Fixture();
            Field field = SetupSession.class.getDeclaredField("state"); field.setAccessible(true);
            state = (GameState) field.get(base.session);
            state.getDiceRoller().setRecoveryRoll(sides -> 1);
            base.advanceToTurn();
            game = state.getGame(); game.setHomePlaying(true); game.setThrowerId(null);
            UtilBox.putAllPlayersIntoBox(game);
            player = game.getTeamHome().getPlayers()[1];
            place(player, 9, 7);
            game.getActingPlayer().setPlayerId(player.getId()); game.getActingPlayer().setPlayerAction(PlayerAction.MOVE);
            game.getFieldModel().setBallInPlay(true);
            game.getFieldModel().setBallMoving(true);
            game.getFieldModel().setBallCoordinate(new FieldCoordinate(9, 7));
            String name = useCase == UseCase.DODGE_MOVEMENT ? "Dodge" : useCase == UseCase.SURE_FEET ? "Sure Feet"
                : useCase == UseCase.SURE_HANDS ? "Sure Hands" : "Catch";
            skill = game.getRules().getSkillFactory().forName(name); ((RosterPlayer) player).addSkill(skill);
            configure(mode);
            StepParameterSet parameters = new StepParameterSet();
            parameters.add(StepParameter.from(StepParameterKey.GOTO_LABEL_ON_FAILURE, "failed"));
            state.getCurrentStep().setLabel("failed");
            if (useCase == UseCase.SURE_HANDS) step = new StepPickUp(state);
            else if (useCase == UseCase.SURE_FEET) {
                step = new StepGoForIt(state);
                game.getActingPlayer().setGoingForIt(true);
                game.getActingPlayer().setCurrentMove(player.getMovementWithModifiers() + 1);
            } else if (useCase == UseCase.DODGE_MOVEMENT) {
                step = new StepMoveDodge(state);
                game.getActingPlayer().setDodging(true);
                place(game.getTeamAway().getPlayers()[0], 8, 8);
                step.setParameter(StepParameter.from(StepParameterKey.COORDINATE_FROM, new FieldCoordinate(8, 7)));
                step.setParameter(StepParameter.from(StepParameterKey.COORDINATE_TO, new FieldCoordinate(9, 7)));
            } else {
                step = new StepCatchScatterThrowIn(state);
                step.setParameter(StepParameter.from(StepParameterKey.CATCH_SCATTER_THROW_IN_MODE, CatchScatterThrowInMode.CATCH_HAND_OFF));
            }
            step.init(parameters);
            state.getDiceRoller().setRecoveryRoll(sides -> rolls.getAndIncrement() == 0 ? 1 : 6);
        }

        void configure(Mode mode) { state.getOptionalSkillUse().configure(SkillUsePreferences.defaults().with(useCase, mode), SkillUsePreferences.defaults()); }
        ReceivedCommand answer(boolean use) { return new ReceivedCommand(new ClientCommandUseSkill(skill, use, player.getId(), null, false), true); }
        void place(Player<?> target, int x, int y) {
            game.getFieldModel().setPlayerCoordinate(target, new FieldCoordinate(x, y));
            game.getFieldModel().setPlayerState(target, new PlayerState(PlayerState.STANDING));
        }
    }
}
