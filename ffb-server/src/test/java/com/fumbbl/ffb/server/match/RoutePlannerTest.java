package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.FactoryType;
import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.FieldCoordinateBounds;
import com.fumbbl.ffb.PlayerState;
import com.fumbbl.ffb.TurnMode;
import com.fumbbl.ffb.factory.DodgeModifierFactory;
import com.fumbbl.ffb.factory.MechanicsFactory;
import com.fumbbl.ffb.factory.PickupModifierFactory;
import com.fumbbl.ffb.factory.common.GoForItModifierFactory;
import com.fumbbl.ffb.mechanics.AgilityMechanic;
import com.fumbbl.ffb.mechanics.Mechanic;
import com.fumbbl.ffb.model.ActingPlayer;
import com.fumbbl.ffb.model.FieldModel;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.GameRules;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.model.Team;
import com.fumbbl.ffb.model.property.NamedProperties;
import com.fumbbl.ffb.model.skill.Skill;
import com.fumbbl.ffb.modifiers.DodgeContext;
import com.fumbbl.ffb.modifiers.DodgeModifier;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.PrayerState;
import com.fumbbl.ffb.server.engine.DecisionRejected;
import com.fumbbl.ffb.server.engine.bb2025.RoutePlanner;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RoutePlannerTest {
	private final GameState state = mock(GameState.class);
	private final Game game = mock(Game.class);
	private final FieldModel field = mock(FieldModel.class);
	private final ActingPlayer acting = mock(ActingPlayer.class);
	private final Player<?> player = mock(Player.class);

	private RoutePlanner planner() {
		Team home = mock(Team.class), away = mock(Team.class);
		GameRules rules = mock(GameRules.class);
		MechanicsFactory mechanics = mock(MechanicsFactory.class);
		GoForItModifierFactory rushModifiers = mock(GoForItModifierFactory.class);
		PrayerState prayers = mock(PrayerState.class);
		when(state.getGame()).thenReturn(game);
		when(game.getActingPlayer()).thenReturn(acting);
		doReturn(player).when(acting).getPlayer();
		when(game.getFieldModel()).thenReturn(field);
		when(field.getPlayerState(player)).thenReturn(new PlayerState(PlayerState.STANDING));
		when(field.getPlayerCoordinate(player)).thenReturn(new FieldCoordinate(5, 5));
		when(player.getMovementWithModifiers()).thenReturn(6);
		when(player.getSkillsIncludingTemporaryOnes()).thenReturn(Collections.emptySet());
		when(player.getId()).thenReturn("runner");
		doReturn(player).when(game).getPlayerById("runner");
		doReturn(home).when(player).getTeam();
		when(game.getTeamHome()).thenReturn(home);
		when(game.getTeamAway()).thenReturn(away);
		when(game.getRules()).thenReturn(rules);
		when(state.getPrayerState()).thenReturn(prayers);
		when(prayers.getMolesUnderThePitch()).thenReturn(Collections.emptySet());
		when(game.getFactory(FactoryType.Factory.GO_FOR_IT_MODIFIER)).thenReturn(rushModifiers);
		when(rushModifiers.findModifiers(any())).thenReturn(Collections.emptySet());
		when(rules.getFactory(FactoryType.Factory.MECHANIC)).thenReturn(mechanics);
		when(mechanics.forName(Mechanic.Type.AGILITY.name())).thenReturn(mock(AgilityMechanic.class));
		when(field.findAdjacentCoordinates(any(FieldCoordinate.class), eq(FieldCoordinateBounds.FIELD), anyInt(), eq(false)))
			.thenAnswer(invocation -> {
				FieldCoordinate center = invocation.getArgument(0);
				int radius = invocation.getArgument(2);
				List<FieldCoordinate> adjacent = new ArrayList<>();
				for (int y = -radius; y <= radius; y++) for (int x = -radius; x <= radius; x++) {
					FieldCoordinate square = center.add(x, y);
					if ((x != 0 || y != 0) && FieldCoordinateBounds.FIELD.isInBounds(square)) adjacent.add(square);
				}
				return adjacent.toArray(new FieldCoordinate[0]);
			});
		return new RoutePlanner(state);
	}

	@Test void threeWaypointsProduceSixConfirmedSquaresWithoutSpendingAnyMovement() {
		RoutePlanner planner = planner();
		JsonObject route = planner.preview(Arrays.asList(new FieldCoordinate(6, 6),
			new FieldCoordinate(6, 7), new FieldCoordinate(10, 7)));
		JsonArray steps = route.get("steps").asArray();
		assertEquals(6, steps.size());
		assertEquals(6, steps.get(0).asObject().getInt("x", -1));
		assertEquals(6, steps.get(0).asObject().getInt("y", -1));
		assertEquals(6, steps.get(1).asObject().getInt("x", -1));
		assertEquals(7, steps.get(1).asObject().getInt("y", -1));
		assertEquals(10, steps.get(5).asObject().getInt("x", -1));
		assertEquals(7, steps.get(5).asObject().getInt("y", -1));
		assertEquals(8, route.getInt("remaining", -1));
	}

	@Test void approachCanReturnThroughTheVacatedStartingSquareAfterManualWaypoints() {
		planner();
		when(acting.getCurrentMove()).thenReturn(6);
		Player<?> blocker = mock(Player.class);
		doReturn(blocker).when(field).getPlayer(new FieldCoordinate(5, 4));
		doReturn(blocker).when(field).getPlayer(new FieldCoordinate(5, 6));
		assertEquals(new FieldCoordinate(5, 5), new RoutePlanner(state).approach(new FieldCoordinate(6, 5),
			false, Collections.singletonList(new FieldCoordinate(4, 5))));
	}

	@Test void unobstructedRoutesStayStraightAcrossRowsColumnsAndDiagonals() {
		RoutePlanner planner = planner();
		assertRoute(planner.preview(Collections.singletonList(new FieldCoordinate(9, 5))),
			new FieldCoordinate(6, 5), new FieldCoordinate(7, 5), new FieldCoordinate(8, 5), new FieldCoordinate(9, 5));
		assertRoute(planner.preview(Collections.singletonList(new FieldCoordinate(5, 9))),
			new FieldCoordinate(5, 6), new FieldCoordinate(5, 7), new FieldCoordinate(5, 8), new FieldCoordinate(5, 9));
		assertRoute(planner.preview(Collections.singletonList(new FieldCoordinate(9, 9))),
			new FieldCoordinate(6, 6), new FieldCoordinate(7, 7), new FieldCoordinate(8, 8), new FieldCoordinate(9, 9));
		assertRoute(planner.preview(Collections.singletonList(new FieldCoordinate(1, 5))),
			new FieldCoordinate(4, 5), new FieldCoordinate(3, 5), new FieldCoordinate(2, 5), new FieldCoordinate(1, 5));
		assertRoute(planner.preview(Collections.singletonList(new FieldCoordinate(5, 1))),
			new FieldCoordinate(5, 4), new FieldCoordinate(5, 3), new FieldCoordinate(5, 2), new FieldCoordinate(5, 1));
	}

	@Test void equivalentObliqueRoutesLimitDirectionChangesAndDetourAroundOccupancy() {
		RoutePlanner planner = planner();
		JsonArray oblique = planner.preview(Collections.singletonList(new FieldCoordinate(9, 7))).get("steps").asArray();
		assertEquals(4, oblique.size());
		int turns = 0, fromX = 5, fromY = 5, priorX = 0, priorY = 0;
		for (int i = 0; i < oblique.size(); i++) {
			int nextX = oblique.get(i).asObject().getInt("x", -1);
			int nextY = oblique.get(i).asObject().getInt("y", -1);
			int dx = nextX - fromX, dy = nextY - fromY;
			if (i > 0 && (dx != priorX || dy != priorY)) turns++;
			fromX = nextX; fromY = nextY; priorX = dx; priorY = dy;
		}
		assertEquals(1, turns);
		Player<?> blocker = mock(Player.class);
		doReturn(blocker).when(field).getPlayer(new FieldCoordinate(7, 5));
		JsonArray detour = planner.preview(Collections.singletonList(new FieldCoordinate(9, 5))).get("steps").asArray();
		assertEquals(4, detour.size());
		for (int i = 0; i < detour.size(); i++)
			assertFalse(detour.get(i).asObject().getInt("x", -1) == 7 && detour.get(i).asObject().getInt("y", -1) == 5);
	}

	@Test void explicitWaypointKeepsEachUnobstructedSegmentStraight() {
		RoutePlanner planner = planner();
		assertRoute(planner.preview(Arrays.asList(new FieldCoordinate(8, 5), new FieldCoordinate(8, 8))),
			new FieldCoordinate(6, 5), new FieldCoordinate(7, 5), new FieldCoordinate(8, 5),
			new FieldCoordinate(8, 6), new FieldCoordinate(8, 7), new FieldCoordinate(8, 8));
	}

	private void assertRoute(JsonObject route, FieldCoordinate... expected) {
		JsonArray steps = route.get("steps").asArray();
		assertEquals(expected.length, steps.size());
		for (int i = 0; i < expected.length; i++) {
			assertEquals(expected[i].getX(), steps.get(i).asObject().getInt("x", -1), "step " + i + " x");
			assertEquals(expected[i].getY(), steps.get(i).asObject().getInt("y", -1), "step " + i + " y");
		}
	}

	@Test void ballAvoidanceDoesNotLengthenTheMovementRoute() {
		RoutePlanner planner = planner();
		groundedBall(7, 7);
		assertRoute(planner.preview(Collections.singletonList(new FieldCoordinate(9, 9))),
			new FieldCoordinate(6, 6), new FieldCoordinate(7, 7), new FieldCoordinate(8, 8), new FieldCoordinate(9, 9));
	}

	@Test void equalLengthMovementRoutesPreferToAvoidAnUnselectedBall() {
		RoutePlanner planner = planner();
		groundedBall(7, 5);
		JsonArray steps = planner.preview(Collections.singletonList(new FieldCoordinate(9, 5))).get("steps").asArray();
		assertEquals(4, steps.size());
		assertFalse(contains(steps, 7, 5));
		assertTrue(steps.values().stream().allMatch(value -> value.asObject().get("checks").asArray().isEmpty()));
	}

	@Test void explicitlySelectedBallSquareStillAllowsPickupAndContinuation() {
		RoutePlanner planner = planner();
		groundedBall(7, 5);
		JsonArray steps = planner.preview(Arrays.asList(new FieldCoordinate(7, 5), new FieldCoordinate(9, 5))).get("steps").asArray();
		assertEquals(4, steps.size());
		assertTrue(contains(steps, 7, 5));
		assertEquals("Pickup", steps.get(1).asObject().get("checks").asArray().get(0).asObject().getString("name", null));
	}

	@Test void blitzAndFoulApproachesOnlyAvoidTheBallBeforeFirstContact() {
		RoutePlanner planner = planner();
		groundedBall(7, 5);
		FieldCoordinate ball = new FieldCoordinate(7, 5);
		FieldCoordinate origin = new FieldCoordinate(7, 4);
		FieldCoordinate target = new FieldCoordinate(7, 6);
		for (boolean blitz : List.of(false, true)) {
			assertEquals(new FieldCoordinate(6, 5), planner.approach(target, blitz, List.of(origin)));
			assertEquals(ball, planner.approach(target, blitz, List.of(ball, origin)));
		}
	}

	@Test void ballAvoidanceDoesNotAddADodgeInAnEqualLengthCorridor() {
		RoutePlanner planner = planner();
		groundedBall(7, 5);
		Player<?> wall = mock(Player.class), defender = mock(Player.class);
		Team away = game.getTeamAway();
		when(defender.getTeam()).thenReturn(away);
		when(field.getPlayerState(defender)).thenReturn(new PlayerState(PlayerState.STANDING));
		when(field.getPlayer(any(FieldCoordinate.class))).thenAnswer(invocation -> {
			FieldCoordinate at = invocation.getArgument(0);
			if (at.equals(new FieldCoordinate(7, 3))) return defender;
			if (at.getY() == 5 && at.getX() >= 5 && at.getX() <= 9
				|| at.getY() == 4 && at.getX() >= 6 && at.getX() <= 8) return null;
			return wall;
		});
		DodgeModifierFactory modifiers = mock(DodgeModifierFactory.class);
		when(game.getFactory(FactoryType.Factory.DODGE_MODIFIER)).thenReturn(modifiers);
		when(modifiers.findModifiers(any(), eq(player))).thenReturn(Collections.emptySet());
		AgilityMechanic movement = (AgilityMechanic) game.getRules().getFactory(FactoryType.Factory.MECHANIC)
			.forName(Mechanic.Type.AGILITY.name());
		when(movement.minimumRollDodge(eq(game), eq(player), any())).thenReturn(3);
		assertRoute(planner.preview(Collections.singletonList(new FieldCoordinate(9, 5))),
			new FieldCoordinate(6, 5), new FieldCoordinate(7, 5), new FieldCoordinate(8, 5), new FieldCoordinate(9, 5));
	}

	private void groundedBall(int x, int y) {
		when(field.isBallInPlay()).thenReturn(true);
		when(field.isBallMoving()).thenReturn(true);
		when(field.getBallCoordinate()).thenReturn(new FieldCoordinate(x, y));
		PickupModifierFactory modifiers = mock(PickupModifierFactory.class);
		when(game.getFactory(FactoryType.Factory.PICKUP_MODIFIER)).thenReturn(modifiers);
		when(modifiers.findModifiers(any())).thenReturn(Collections.emptySet());
		AgilityMechanic pickup = mock(AgilityMechanic.class);
		when(game.getMechanic(Mechanic.Type.AGILITY)).thenReturn(pickup);
		when(pickup.minimumRollPickup(eq(player), any())).thenReturn(3);
	}

	@Test void equalNonzeroDodgeAndRushProfilesStillAllowBallAvoidance() {
		twoCorridors(3, 6, 3, 6);
		when(player.getMovementWithModifiers()).thenReturn(2);
		groundedBall(7, 4);
		JsonArray steps = new RoutePlanner(state).preview(Collections.singletonList(new FieldCoordinate(9, 5))).get("steps").asArray();
		assertEquals(4, steps.size());
		assertTrue(contains(steps, 7, 6));
		assertFalse(contains(steps, 7, 4));
		assertEquals(2, steps.values().stream().filter(value -> value.asObject().getInt("dodge", 0) > 0).count());
		assertEquals(2, steps.values().stream().filter(value -> value.asObject().getInt("rush", 0) > 0).count());
	}

	@Test void equalOverallOddsDoNotJustifyMakingAnIndividualDodgeHarder() {
		RoutePlanner planner = twoCorridors(3, 6, 5, 5);
		JsonObject baseline = planner.preview(Collections.singletonList(new FieldCoordinate(9, 5)));
		assertTrue(contains(baseline.get("steps").asArray(), 7, 4));
		groundedBall(7, 4);
		JsonArray steps = planner.preview(Collections.singletonList(new FieldCoordinate(9, 5))).get("steps").asArray();
		assertTrue(contains(steps, 7, 4), "Avoiding the ball cannot exchange Dodge 3+/6+ for 5+/5+");
		assertEquals(4, steps.size());
	}

	private RoutePlanner twoCorridors(int topFirst, int topSecond, int bottomFirst, int bottomSecond) {
		RoutePlanner planner = planner();
		Player<?> wall = mock(Player.class), defender = mock(Player.class);
		Team away = game.getTeamAway();
		when(defender.getTeam()).thenReturn(away);
		when(field.getPlayerState(defender)).thenReturn(new PlayerState(PlayerState.STANDING));
		FieldCoordinate defenderAt = new FieldCoordinate(20, 14);
		when(field.getPlayer(any(FieldCoordinate.class))).thenAnswer(invocation -> {
			FieldCoordinate at = invocation.getArgument(0);
			if (at.equals(defenderAt)) return defender;
			if (at.equals(new FieldCoordinate(5, 5)) || at.equals(new FieldCoordinate(9, 5))
				|| (at.getY() == 4 || at.getY() == 6) && at.getX() >= 6 && at.getX() <= 8) return null;
			return wall;
		});
		when(field.findAdjacentCoordinates(any(FieldCoordinate.class), eq(FieldCoordinateBounds.FIELD), anyInt(), eq(false)))
			.thenAnswer(invocation -> {
				FieldCoordinate at = invocation.getArgument(0);
				return at.equals(new FieldCoordinate(5, 5)) || at.getX() == 7
					? new FieldCoordinate[] {defenderAt} : new FieldCoordinate[0];
			});
		DodgeModifierFactory modifiers = mock(DodgeModifierFactory.class);
		when(game.getFactory(FactoryType.Factory.DODGE_MODIFIER)).thenReturn(modifiers);
		when(modifiers.findModifiers(any(), eq(player))).thenAnswer(invocation -> {
			DodgeContext context = invocation.getArgument(0);
			boolean first = context.getSourceCoordinate().equals(new FieldCoordinate(5, 5));
			boolean top = context.getTargetCoordinate().getY() < 5;
			int target = first ? top ? topFirst : bottomFirst : top ? topSecond : bottomSecond;
			DodgeModifier modifier = mock(DodgeModifier.class);
			when(modifier.getModifier()).thenReturn(target);
			return Collections.singleton(modifier);
		});
		AgilityMechanic movement = (AgilityMechanic) game.getRules().getFactory(FactoryType.Factory.MECHANIC)
			.forName(Mechanic.Type.AGILITY.name());
		when(movement.minimumRollDodge(eq(game), eq(player), any())).thenAnswer(invocation -> {
			Set<DodgeModifier> values = invocation.getArgument(2);
			return values.iterator().next().getModifier();
		});
		return planner;
	}

	@Test void occupiedWaypointAndExhaustedAllowanceAreRejected() {
		RoutePlanner planner = planner();
		Player<?> blocker = mock(Player.class);
		doReturn(blocker).when(field).getPlayer(new FieldCoordinate(6, 5));
		assertEquals("INVALID_ROUTE", assertThrows(DecisionRejected.class,
			() -> planner.preview(Collections.singletonList(new FieldCoordinate(6, 5)))).code);
		assertEquals("NO_ROUTE", assertThrows(DecisionRejected.class,
			() -> planner.preview(Collections.singletonList(new FieldCoordinate(25, 14)))).code);
	}

	@Test void selectedPlayerRangeUsesFullAllowanceWithoutChangingTheNativeActor() {
		planner();
		Player<?> inspected = mock(Player.class);
		when(inspected.getId()).thenReturn("inspected");
		doReturn(inspected).when(game).getPlayerById("inspected");
		when(inspected.getMovementWithModifiers()).thenReturn(2);
		when(inspected.getSkillsIncludingTemporaryOnes()).thenReturn(Collections.emptySet());
		doReturn(player.getTeam()).when(inspected).getTeam();
		when(field.getPlayerCoordinate(inspected)).thenReturn(new FieldCoordinate(10, 5));
		when(field.getPlayerState(inspected)).thenReturn(new PlayerState(PlayerState.STANDING));
		JsonObject range = new RoutePlanner(state, inspected, true).range();
		assertEquals("inspected", range.getString("playerId", ""));
		assertEquals(4, range.getInt("remaining", -1));
		assertEquals(2, range.getInt("normalRemaining", -1));
		assertTrue(range.get("full").asArray().size() > range.get("normal").asArray().size());
		assertFalse(range.get("full").asArray().toString().contains("\"x\":10,\"y\":5"));
		assertEquals(player, game.getActingPlayer().getPlayer());
	}

	@Test void proneRangeDeductsStandingCostUnlessJumpUpIsPresent() {
		planner();
		when(field.getPlayerState(player)).thenReturn(new PlayerState(PlayerState.PRONE));
		assertEquals(5, new RoutePlanner(state, player, true).range().getInt("remaining", -1));
		when(player.hasSkillProperty(com.fumbbl.ffb.model.property.NamedProperties.canStandUpForFree)).thenReturn(true);
		assertEquals(8, new RoutePlanner(state, player, true).range().getInt("remaining", -1));
		assertEquals(8, new RoutePlanner(state, player, false).range().getInt("remaining", -1));
		when(player.hasSkillProperty(com.fumbbl.ffb.model.property.NamedProperties.canStandUpForFree)).thenReturn(false);
		assertEquals(5, new RoutePlanner(state, player, false).range().getInt("remaining", -1));
	}

	@Test void kickoffReturnHasThreePointsAndStaysInActingTeamsHalf() {
		planner();
		when(game.getTurnMode()).thenReturn(TurnMode.KICKOFF_RETURN);
		when(game.isHomePlaying()).thenReturn(true);
		when(field.getPlayerCoordinate(player)).thenReturn(new FieldCoordinate(12, 5));
		JsonObject range = RoutePlanner.forRange(state, player, false).range();
		assertEquals(3, range.getInt("remaining", -1));
		assertEquals(3, range.getInt("normalRemaining", -1));
		assertEquals(range.get("normal").toString(), range.get("full").toString());
		assertTrue(contains(range.get("full").asArray(), 9, 5));
		assertFalse(contains(range.get("full").asArray(), 13, 5));
		when(game.isHomePlaying()).thenReturn(false);
		when(field.getPlayerCoordinate(player)).thenReturn(new FieldCoordinate(13, 5));
		JsonObject away = RoutePlanner.forRange(state, player, false).range();
		assertTrue(contains(away.get("full").asArray(), 16, 5));
		assertFalse(contains(away.get("full").asArray(), 12, 5));
	}

	@Test void onTheBallPassMovementHasThreePointsAndNextTurnResetsAllowance() {
		planner();
		when(game.getTurnMode()).thenReturn(TurnMode.PASS_BLOCK);
		when(acting.getCurrentMove()).thenReturn(1);
		JsonObject range = RoutePlanner.forRange(state, player, false).range();
		assertEquals(2, range.getInt("remaining", -1));
		assertEquals(range.get("normal").toString(), range.get("full").toString());
		assertTrue(contains(range.get("full").asArray(), 7, 5));
		assertFalse(contains(range.get("full").asArray(), 8, 5));
		assertEquals(8, RoutePlanner.forRange(state, player, true).range().getInt("remaining", -1));
	}

	@Test void lowMovementPronePlayerCanUseNativeRushAllowanceAfterStanding() {
		planner();
		when(player.getMovementWithModifiers()).thenReturn(2);
		when(field.getPlayerState(player)).thenReturn(new PlayerState(PlayerState.PRONE));
		JsonObject range = new RoutePlanner(state, player, true).range();
		assertEquals(2, range.getInt("remaining", -1));
		assertEquals(0, range.getInt("normalRemaining", -1));
		assertEquals(0, range.get("normal").asArray().size());
		assertTrue(range.get("full").asArray().size() > 8);
	}

	@Test void rangeSeparatesNormalAndRushDestinationsAroundOccupiedSquares() {
		planner();
		when(player.getMovementWithModifiers()).thenReturn(2);
		Player<?> blocker = mock(Player.class);
		for (int y = 4; y <= 6; y++) doReturn(blocker).when(field).getPlayer(new FieldCoordinate(6, y));
		JsonObject range = new RoutePlanner(state, player, true).range();
		assertEquals(2, range.getInt("rangeVersion", -1));
		assertFalse(contains(range.get("normal").asArray(), 7, 5));
		assertTrue(contains(range.get("full").asArray(), 7, 5));
		assertFalse(contains(range.get("full").asArray(), 6, 5));
		assertFalse(range.names().contains("steps"));
	}

	@Test void rangeUsesWalkingDetourEvenWhenJumpOverPronePlayerIsLegal() {
		planner();
		when(player.getMovementWithModifiers()).thenReturn(2);
		Player<?> blocker = mock(Player.class);
		for (int y = 4; y <= 6; y++) doReturn(blocker).when(field).getPlayer(new FieldCoordinate(6, y));
		when(field.getPlayerState(blocker)).thenReturn(new PlayerState(PlayerState.PRONE));
		com.fumbbl.ffb.mechanics.bb2025.JumpMechanic jump = new com.fumbbl.ffb.mechanics.bb2025.JumpMechanic();
		when(game.getMechanic(Mechanic.Type.JUMP)).thenReturn(jump);
		assertTrue(jump.isValidJump(game, player, new FieldCoordinate(5, 5), new FieldCoordinate(7, 5)));
		when(acting.isJumping()).thenReturn(true);
		for (boolean nextTurn : new boolean[] { false, true }) {
			JsonObject range = RoutePlanner.forRange(state, player, nextTurn).range();
			assertFalse(contains(range.get("normal").asArray(), 7, 5));
			assertTrue(contains(range.get("full").asArray(), 7, 5));
			assertFalse(contains(range.get("full").asArray(), 6, 5));
		}
	}

	@Test void leapAndPogoDoNotExtendRangeBeyondAnOccupiedSurroundingRing() {
		planner();
		Player<?> blocker = mock(Player.class);
		for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++)
			if (x != 0 || y != 0) doReturn(blocker).when(field).getPlayer(new FieldCoordinate(5 + x, 5 + y));
		when(field.getPlayerState(blocker)).thenReturn(new PlayerState(PlayerState.STANDING));
		com.fumbbl.ffb.mechanics.bb2025.JumpMechanic jump = new com.fumbbl.ffb.mechanics.bb2025.JumpMechanic();
		when(game.getMechanic(Mechanic.Type.JUMP)).thenReturn(jump);
		for (Skill skill : Arrays.asList(new com.fumbbl.ffb.skill.bb2025.Leap(), new com.fumbbl.ffb.skill.bb2025.Pogo())) {
			skill.postConstruct();
			when(player.getSkillsIncludingTemporaryOnes()).thenReturn(Collections.singleton(skill));
			when(player.hasSkillProperty(NamedProperties.canLeap)).thenReturn(skill.hasSkillProperty(NamedProperties.canLeap));
			when(player.hasSkillProperty(NamedProperties.ignoreTacklezonesWhenJumping))
				.thenReturn(skill.hasSkillProperty(NamedProperties.ignoreTacklezonesWhenJumping));
			assertTrue(jump.isValidJump(game, player, new FieldCoordinate(5, 5), new FieldCoordinate(7, 5)));
			for (boolean nextTurn : new boolean[] { false, true }) {
				JsonObject range = RoutePlanner.forRange(state, player, nextTurn).range();
				assertEquals(0, range.get("normal").asArray().size(), skill.getName());
				assertEquals(0, range.get("full").asArray().size(), skill.getName());
			}
		}
	}

	@Test void spentMovementLeavesOnlyRushDestinationsAndNextTurnResetsIt() {
		planner();
		when(acting.getCurrentMove()).thenReturn(6);
		JsonObject current = new RoutePlanner(state, player, false).range();
		assertEquals(0, current.getInt("normalRemaining", -1));
		assertEquals(2, current.getInt("remaining", -1));
		assertEquals(0, current.get("normal").asArray().size());
		assertTrue(current.get("full").asArray().size() > 0);
		JsonObject nextTurn = new RoutePlanner(state, player, true).range();
		assertEquals(6, nextTurn.getInt("normalRemaining", -1));
		assertEquals(8, nextTurn.getInt("remaining", -1));
		assertEquals(6, acting.getCurrentMove());
	}

	@Test void sprintAndUnusedExtraRushSkillExtendNativeFullAllowance() {
		planner();
		Skill extraRush = mock(Skill.class);
		when(extraRush.hasSkillProperty(NamedProperties.canMakeAnExtraGfiOnce)).thenReturn(true);
		when(player.getSkillsIncludingTemporaryOnes()).thenReturn(Collections.singleton(extraRush));
		when(player.hasSkillProperty(NamedProperties.canMakeAnExtraGfi)).thenReturn(true);
		assertEquals(10, new RoutePlanner(state, player, false).range().getInt("remaining", -1));
		when(acting.isSkillUsed(extraRush)).thenReturn(true);
		assertEquals(9, new RoutePlanner(state, player, false).range().getInt("remaining", -1));
	}

	private boolean contains(JsonArray squares, int x, int y) {
		for (com.eclipsesource.json.JsonValue value : squares)
			if (value.asObject().getInt("x", -1) == x && value.asObject().getInt("y", -1) == y) return true;
		return false;
	}

	@Test void blitzApproachReservesOneNativeMovementForTheBlock() {
		planner();
		when(player.getMovementWithModifiers()).thenReturn(2);
		RoutePlanner selected = new RoutePlanner(state, player, true);
		assertEquals(3, selected.blitzApproachSteps());
		assertTrue(selected.approach(new FieldCoordinate(9, 5)).isAdjacent(new FieldCoordinate(9, 5)));
		assertEquals("NO_ROUTE", assertThrows(DecisionRejected.class,
			() -> selected.approach(new FieldCoordinate(10, 5))).code);
	}
}
