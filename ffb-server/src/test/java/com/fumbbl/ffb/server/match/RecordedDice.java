package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.DiceRoller;
import com.fumbbl.ffb.server.step.AbstractStepWithReRoll;
import com.fumbbl.ffb.server.step.IStep;
import com.fumbbl.ffb.server.step.StepId;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.lang.StackWalker.StackFrame;
import java.util.List;

/** One stream across opening, play and continuation. A draw is a whole homogeneous pool. */
final class RecordedDice {
    private final boolean capture;
    private JsonArray draws;
    private JsonArray values;
    private JsonArray candidates;
    private JsonArray results;
    private JsonArray audit;
    private int index, next, count = 1, face;
    private boolean grouped;

    RecordedDice(boolean capture) { this.capture = capture; }

    int cursor() { return index; }
    void seek(int cursor) { index = cursor; }

    void begin(JsonArray eventDraws, JsonArray audit) {
        this.audit = audit;
        draws = eventDraws;
        results = new JsonArray();
        next = 0;
    }

    void players(String[] ids) {
        candidates = ids == null ? null : new JsonArray();
        if (ids != null) for (String id : ids) candidates.add(id);
    }

    JsonArray results() { return results; }

    void group(int size) {
        if (grouped || size < 1 || size > 255) throw mismatch("a valid pool", size);
        count = size;
        grouped = true;
    }

    void endGroup() {
        if (face != 0) throw mismatch(count + " dice", face);
        grouped = false;
        count = 1;
    }

    int request(DiceRoller roller, int sides) {
        IStep step = roller.getGameState().getCurrentStep();
        String purpose = purpose(step);
        String source = step instanceof AbstractStepWithReRoll reroll && reroll.getReRollSource() != null
            ? reroll.getReRollSource().getName() : null;
        String type = switch (purpose) {
            case "block" -> "block";
            case "scatterDirection" -> "direction";
            case "coin" -> "coin";
            case "mvp" -> "player";
            default -> "number";
        };
        return request(purpose, type, sides, source);
    }

    int request(String purpose, String type, int sides, String source) {
        if (draws == null || sides < 1 || sides > 255) throw mismatch("an active event and valid die", sides);
        JsonObject actual = new JsonObject().add("index", index).add("purpose", purpose).add("type", type)
            .add("count", count).add("sides", sides).add("rerollSource", source);
        if (candidates != null) actual.add("candidates", candidates);
        if (capture && face == 0) draws.add(actual.add("results", new JsonArray()));
        if (next >= draws.size()) throw mismatch("end of draws", actual);
        JsonObject expected = draws.get(next).asObject();
        for (String key : actual.names()) {
            if (!actual.get(key).equals(expected.get(key)))
                throw mismatch(expected, actual);
        }
        values = expected.get("results").asArray();
        if (capture) return 0; // Let the seeded engine execute only during export.
        if (expected.size() != actual.size() + 1 || values.size() != count) throw mismatch(actual, expected);
        for (JsonValue value : values) {
            if (!value.isNumber() || !value.toString().matches("[1-9][0-9]{0,2}") || value.asInt() > sides)
                throw mismatch("result 1.." + sides, value);
        }
        return values.get(face).asInt();
    }

    void returned(int value) {
        if (face == 0) results.add(new JsonArray());
        results.get(next).asArray().add(value);
        if (capture) values.add(value);
        else {
            // The independent result witness is checked only after selecting the input face.
            if (next >= audit.size()) throw mismatch("end of recorded results", value);
            var observed = audit.get(next).asArray();
            if (observed.size() != count) throw mismatch(observed.size() + " results", count);
            if (observed.get(face).asInt() != value)
                throw mismatch("result[" + face + "] " + observed.get(face), value);
        }
        if (++face == count) {
            face = 0;
            index++;
            next++;
        }
    }

    void finish() {
        if (face != 0 || grouped || next != draws.size())
            throw mismatch(next < draws.size() ? draws.get(next) : "complete pool", "end of decision");
        if (!capture && next != audit.size()) throw mismatch("another recorded result", "end of decision");
        draws = null;
    }

    private AssertionError mismatch(Object expected, Object actual) {
        return new AssertionError("draw " + index + " expected " + expected + ", got " + actual);
    }

    // Only the adapter knows Java callers. Map ambiguous general/skill d6 calls at their rule boundary.
    private String purpose(IStep step) {
        List<StackFrame> stack = StackWalker.getInstance().walk(frames -> frames
            .dropWhile(frame -> !frame.getClassName().equals(DiceRoller.class.getName()))
            .filter(frame -> !frame.getMethodName().equals("rollDice")).limit(2).toList());
        StackFrame call = stack.getFirst();
        String name = call.getMethodName();
        if (step.getId() == StepId.DEDICATED_FANS && "start".equals(name)) return "dedicatedFans";
        if ("rollSkill".equals(name)) {
            StackFrame skill = stack.get(1);
            return switch (skill.getMethodName()) {
                case "checkForLoner" -> "loner";
                case "useReRoll", "handleDeferredReRoll" -> "pro";
                default -> switch (step.getId()) {
                    case PICK_UP, BONE_HEAD, MOVE_DODGE, REALLY_STUPID, CATCH_SCATTER_THROW_IN -> step.getId().getName();
                    default -> throw new AssertionError("Unmapped skill draw " + skill);
                };
            };
        }
        return switch (name) {
            case "rollFanFactor" -> "fanFactor";
            case "randomPlayerId" -> "mvp";
            case "rollWeather" -> "weather";
            case "throwCoin" -> "coin";
            case "rollScatterDirection" -> "scatterDirection";
            case "rollScatterDistance" -> "scatterDistance";
            case "rollKickoff" -> "kickoff";
            case "handleBrilliantCoaching" -> "brilliantCoaching";
            case "handleCheeringFans" -> "cheeringFans";
            case "handleCharge" -> "charge";
            case "rollBlockDice" -> "block";
            case "rollGoingForIt" -> "rush";
            case "rollArmour" -> "armour";
            case "rollInjury" -> "injury";
            case "rollCasualty" -> "casualty";
            case "rollKnockoutRecovery" -> "knockoutRecovery";
            case "rollThrowInDirection" -> "throwInDirection";
            case "rollThrowInDistance" -> "throwInDistance";
            case "checkTeamCaptain" -> "teamCaptain";
            default -> throw new AssertionError("Unmapped dice request " + call);
        };
    }
}
