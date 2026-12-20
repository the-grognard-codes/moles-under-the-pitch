package com.fumbbl.ffb.server.local;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/** Normal live playback of one public record. The browser reads the same timing resource. */
final class PresentationBudget {
	private static final JsonObject TIMING = loadTiming();
	private static final JsonObject READING = TIMING.get("readingMs").asObject();
	private static final int PLAYER_STEP_MS = TIMING.get("PLAYER_STEP_MS").asInt();
	private static final int BALL_STEP_MS = TIMING.get("BALL_STEP_MS").asInt();
	private static final int DICE_GROUP_INTERVAL_MS = TIMING.get("DICE_GROUP_INTERVAL_MS").asInt();
	private static final int DICE_EXIT_MS = TIMING.get("DICE_EXIT_MS").asInt();
	private static final int ANNOUNCEMENT_GAP_MS = TIMING.get("ANNOUNCEMENT_GAP_MS").asInt();
	private static final int ANNOUNCEMENT_CHAIN_GAP_MS = TIMING.get("ANNOUNCEMENT_CHAIN_GAP_MS").asInt();
	private static final Set<String> CONTINUOUS = Set.of("dodgeRoll", "goForItRoll", "pickUpRoll",
		"catchRoll", "leapRoll", "jumpUpRoll", "standUpRoll");

	boolean validSpeed(double speed) {
		for (var stop : TIMING.get("computerSpeeds").asObject()) {
			if (stop.getValue().asDouble() == speed) return true;
		}
		return false;
	}

	private static JsonObject loadTiming() {
		try (InputStream input = PresentationBudget.class.getResourceAsStream("/match/presentation-timing.json")) {
			if (input == null) throw new IllegalStateException("Missing presentation timings");
			return JsonObject.readFrom(new String(input.readAllBytes(), StandardCharsets.UTF_8));
		} catch (IOException failure) {
			throw new IllegalStateException("Cannot load presentation timings", failure);
		}
	}

	int milliseconds(JsonObject record) {
		int duration = 0;
		boolean chained = false;
		for (JsonValue value : array(record, "native")) {
			JsonObject sync = value.asObject();
			int scatter = 0;
			for (JsonValue reportValue : array(sync.get("reportList"), "reports")) {
				JsonObject report = reportValue.asObject();
				String id = report.getString("reportId", "");
				if (!hasDice(report)) continue;
				chained = false;
				if (!CONTINUOUS.contains(id) || !JsonValue.TRUE.equals(report.get("successful")))
					duration += diceGroups(report) * DICE_GROUP_INTERVAL_MS;
				if ("scatterBall".equals(id)) scatter = array(report, "directionArray").size();
			}
			int moves = 0, balls = 0;
			boolean ballChanged = false;
			for (JsonValue change : array(sync.get("modelChangeList"), "modelChangeArray")) {
				JsonObject item = change.asObject();
				switch (item.getString("modelChangeId", "")) {
					case "fieldModelSetPlayerCoordinate" -> {
						if (onPitch(item.get("modelChangeValue"))) moves++;
					}
					case "fieldModelSetBallCoordinate" -> balls++;
					case "fieldModelSetBallMoving", "fieldModelSetBallInPlay" -> ballChanged = true;
				}
			}
			if (moves > 0 || balls > 0 || ballChanged) {
				chained = false;
				// The carrier and ball advance in the same beat.
				duration += moves > 0 ? moves * PLAYER_STEP_MS : Math.max(1, Math.max(scatter, balls)) * BALL_STEP_MS;
			}
			String paired = null;
			for (JsonValue event : array(sync.get("matchAnnouncements"), "events")) {
				JsonObject card = event.asObject();
				String kind = card.getString("kind", "");
				boolean combined = "weather".equals(kind) && paired != null && paired.equals(card.getString("code", ""));
				paired = card.get("weather") instanceof JsonObject weather ? weather.getString("code", null) : null;
				if (combined) continue;
				if (chained) duration += ANNOUNCEMENT_CHAIN_GAP_MS - ANNOUNCEMENT_GAP_MS;
				duration += READING.getInt(kind, 0) + DICE_EXIT_MS + ANNOUNCEMENT_GAP_MS;
				chained = true;
			}
		}
		return duration;
	}

	private boolean onPitch(JsonValue value) {
		int x, y;
		if (value instanceof JsonArray pair && pair.size() == 2) {
			x = pair.get(0).asInt();
			y = pair.get(1).asInt();
		} else if (value instanceof JsonObject square) {
			x = square.getInt("x", -1);
			y = square.getInt("y", -1);
		} else return false;
		return x >= 0 && x <= 25 && y >= 0 && y <= 14;
	}

	private int diceGroups(JsonObject report) {
		if ("scatterBall".equals(report.getString("reportId", "")))
			return Math.max(1, array(report, "directionArray").size());
		JsonArray dice = array(report.get("numericDice"), "dice");
		if (dice.isEmpty()) return 1;
		int groups = 0;
		String previous = null;
		for (JsonValue value : dice) {
			JsonObject die = value.asObject();
			String label = die.getString("label", "");
			if (!label.equals(previous)) groups++;
			else if (die.getInt("sides", 0) == 6 && label.toLowerCase(java.util.Locale.ROOT).contains("casualty")) {
				boolean decay = label.toLowerCase(java.util.Locale.ROOT).contains("decay");
				if (statInjury(report.get(decay ? "seriousInjuryDecay" : "seriousInjury"))
					|| !decay && statInjury(report.get("seriousInjuryOld"))) groups++;
			}
			previous = label;
		}
		return groups;
	}

	private boolean statInjury(JsonValue value) {
		return value != null && value.isString() && value.asString().matches("(?i).*\\(-(?:1\\s*)?(?:MA|ST|AG|AV|PA)\\).*");
	}

	private boolean hasDice(JsonObject report) {
		if (report.get("numericDice") != null || report.get("roll") != null && report.get("roll").isNumber()) return true;
		return switch (report.getString("reportId", "")) {
			case "blockRoll", "blockChoice", "blockReRoll" -> report.get("blockRoll") instanceof JsonArray;
			case "weather" -> report.get("weatherRoll") instanceof JsonArray;
			case "fanFactor" -> report.get("dedicatedFansRoll") != null;
			case "scatterBall" -> report.get("rolls") instanceof JsonArray;
			case "throwIn" -> report.get("distanceRoll") instanceof JsonArray;
			case "tentaclesShadowingRoll" -> report.get("tentacleRoll") instanceof JsonArray;
			default -> false;
		};
	}

	private JsonArray array(JsonValue parent, String field) {
		return parent instanceof JsonObject object && object.get(field) instanceof JsonArray values ? values : new JsonArray();
	}
}
