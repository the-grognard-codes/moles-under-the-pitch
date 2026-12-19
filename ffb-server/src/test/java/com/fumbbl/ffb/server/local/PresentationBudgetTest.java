package com.fumbbl.ffb.server.local;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PresentationBudgetTest {
	@Test void matchesBrowserPlaybackFixture() throws IOException {
		assertBudget("/presentation-budget.json");
		assertBudget("/presentation-scatter.json");
	}

	private void assertBudget(String resource) throws IOException {
		try (var input = getClass().getResourceAsStream(resource)) {
			JsonObject fixture = JsonObject.readFrom(new String(input.readAllBytes(), StandardCharsets.UTF_8));
			assertEquals(fixture.getInt("milliseconds", -1),
				new PresentationBudget().milliseconds(fixture.get("record").asObject()));
		}
	}

	@Test void turnoverChainsIntoStartAndPairedWeatherIsOnlyReadOnce() {
		assertEquals(5375, duration("turnover", "turnStart"));
		assertEquals(3550, duration("touchdown"));
		assertEquals(3350, duration("halfTime"));
		assertEquals(2850, duration("weather"));
		assertEquals(2850, duration("kickoff", "weather"));
	}

	private int duration(String... kinds) {
		JsonArray events = new JsonArray();
		for (String kind : kinds) {
			JsonObject event = new JsonObject().add("kind", kind).add("code", "NICE");
			if ("kickoff".equals(kind)) event.add("weather", new JsonObject().add("code", "NICE"));
			events.add(event);
		}
		JsonObject sync = new JsonObject().add("matchAnnouncements", new JsonObject().add("events", events));
		return new PresentationBudget().milliseconds(new JsonObject().add("native", new JsonArray().add(sync)));
	}

	@Test void blockRollAndCarrierMovementUseOneDiceIntervalAndOneWalk() {
		JsonArray changes = new JsonArray();
		for (String kind : new String[]{"Player", "Ball"}) {
			changes.add(new JsonObject().add("modelChangeId", "fieldModelSet" + kind + "Coordinate")
				.add("modelChangeValue", new JsonArray().add(5).add(6)));
		}
		JsonObject roll = new JsonObject().add("reportId", "blockRoll").add("blockRoll", new JsonArray().add(1));
		JsonObject sync = new JsonObject().add("reportList", new JsonObject().add("reports", new JsonArray().add(roll)))
			.add("modelChangeList", new JsonObject().add("modelChangeArray", changes));
		assertEquals(1200, new PresentationBudget().milliseconds(new JsonObject().add("native", new JsonArray().add(sync))));
	}
}
