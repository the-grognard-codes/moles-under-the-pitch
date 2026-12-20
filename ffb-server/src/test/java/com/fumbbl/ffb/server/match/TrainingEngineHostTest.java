package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockingDetails;

class TrainingEngineHostTest {

	@Test
	@ResourceLock(Resources.SYSTEM_PROPERTIES)
	void tracingDrainsEachReplyWithoutChangingOpeningOrPlayDice() throws Exception {
		String property = "ffb.training.trace";
		String previous = System.clearProperty(property);
		try (var ordinary = new BogrukEngineFixture("Human", "Orc", 42, true)) {
			assertNull(ordinary.reply("away").get("trainingRolls"));
			System.setProperty(property, "true");
			try (var traced = new BogrukEngineFixture("Human", "Orc", 42, true)) {
				var opening = traced.reply("away").get("trainingRolls").asArray();
				var dice = JsonObject.readFrom(traced.session.snapshot()).get("dice").asObject();
				assertEquals(JsonObject.readFrom(ordinary.session.snapshot()).get("dice"), dice);
				assertEquals(4, opening.size());
				assertEquals(dice.getInt("counter", -1), opening.size());
				assertEquals(new JsonArray().add(roll(3, 2)).add(roll(3, 2)).add(roll(6, 1)).add(roll(6, 2)), opening);

				int play = ordinary.nativeState().getDiceRoller().rollDice(6);
				assertEquals(play, traced.nativeState().getDiceRoller().rollDice(6));
				assertEquals(new JsonArray().add(roll(6, play)), traced.reply("home").get("trainingRolls"));
				assertEquals(new JsonArray(), traced.reply("away").get("trainingRolls"));
			}
		} finally {
			if (previous == null) System.clearProperty(property);
			else System.setProperty(property, previous);
		}
	}

	private JsonObject roll(int sides, int value) {
		return new JsonObject().add("sides", sides).add("value", value);
	}

	@Test
	void seededSimulationStartsBeforeFanAndWeatherRollsEvenWhenInterleaved() throws Exception {
		try (var first = new BogrukEngineFixture("Human", "Orc", 42, true);
			var unrelated = new BogrukEngineFixture("Orc", "Human", 43, true);
			var repeated = new BogrukEngineFixture("Human", "Orc", 42, true)) {
			var opening = JsonObject.readFrom(first.session.snapshot()).get("dice");
			assertEquals(opening, JsonObject.readFrom(repeated.session.snapshot()).get("dice"));
			assertNotEquals(opening, JsonObject.readFrom(unrelated.session.snapshot()).get("dice"));
			assertEquals("VERY_SUNNY", first.reply("away").get("state").asObject().getString("weather", null));
			assertEquals(4, opening.asObject().getInt("counter", -1));
			int firstPlayDie = new Random(42).nextInt(6) + 1;
			assertEquals(firstPlayDie, first.nativeState().getDiceRoller().rollDice(6));
			assertEquals(firstPlayDie, repeated.nativeState().getDiceRoller().rollDice(6));
		}
	}

	@Test
	void simulationMocksDoNotRetainCallsButOrdinaryFixturesRemainVerifiable() throws Exception {
		try (BogrukEngineFixture fixture = new BogrukEngineFixture("Human", "Orc", 43, true)) {
			for (int index = 0; index < 20; index++) fixture.reply("home");
			assertTrue(mockingDetails(fixture.server.getDebugLog()).getInvocations().isEmpty());
			assertTrue(mockingDetails(fixture.server.getCommunication()).getInvocations().isEmpty());
			assertTrue(mockingDetails(fixture.server).getInvocations().isEmpty());
		}
		try (BogrukEngineFixture fixture = new BogrukEngineFixture("Human", "Orc", 43)) {
			fixture.reply("home");
			assertTrue(!mockingDetails(fixture.server).getInvocations().isEmpty());
		}
	}

	@Test
	void isolatesFailuresAndReusesCapacityAfterClosingMatches() throws Exception {
		String commands = """
			{"id":"1","match":"bad","operation":"create","homeRoster":"Unsupported"}
			{"id":"2","match":"a","operation":"create","seed":42}
			{"id":"3","match":"b","operation":"create","seed":43}
			{"id":"4","match":"a","operation":"close"}
			{"id":"5","match":"b","operation":"create","seed":43}
			{"id":"6","match":"b","operation":"load"}
			""";
		InputStream previousIn = System.in;
		PrintStream previousOut = System.out;
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try {
			System.setIn(new ByteArrayInputStream(commands.getBytes(StandardCharsets.UTF_8)));
			System.setOut(new PrintStream(bytes, true, StandardCharsets.UTF_8));
			TrainingEngineHost.main(new String[] { "1" });
		} finally {
			System.setIn(previousIn);
			System.setOut(previousOut);
		}
		String[] lines = bytes.toString(StandardCharsets.UTF_8).strip().split("\\R");
		assertEquals(6, lines.length);
		String[] codes = { "HARNESS_FAILURE", "ACCEPTED", "HARNESS_FAILURE", "ACCEPTED", "ACCEPTED", "ACCEPTED" };
		for (int index = 0; index < lines.length; index++) {
			JsonObject response = JsonObject.readFrom(lines[index]);
			assertEquals(Integer.toString(index + 1), response.getString("id", null));
			assertEquals(codes[index], response.get("response").asObject().getString("code", null));
		}
	}

}
