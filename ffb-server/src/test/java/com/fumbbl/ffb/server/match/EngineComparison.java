package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import net.bytebuddy.agent.ByteBuddyAgent;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.asm.MemberSubstitution;
import net.bytebuddy.utility.JavaModule;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;

import static net.bytebuddy.matcher.ElementMatchers.any;
import static net.bytebuddy.matcher.ElementMatchers.isDeclaredBy;
import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.namedOneOf;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;

/** Single synthetic match per JVM. Supply time at the engine's call sites, never to the JVM or policy. */
public final class EngineComparison {
    // Byte Buddy substitutes static calls in unrelated classes. Only this bridge is process-wide.
    private static EngineComparison active;
    private long clockMs;
    private long seed;
    private JsonArray draws;
    private volatile Throwable instrumentationError;

    void install(String revision) throws ReflectiveOperationException {
        String server = "com.fumbbl.ffb.server.";
        var callers = new ArrayList<>(List.of(server + "match.BogrukEngineFixture",
            server + "match.SetupSession", server + "util.UtilServerDialog", server + "util.UtilServerGame",
            server + "step.bb2025.StepEndTurn", server + "step.bb2025.kickoff.StepBlitzTurn",
            server + "step.bb2025.shared.StepPlaceBall", server + "skillbehaviour.bb2025.SidestepBehaviour",
            server + "step.game.start.StepInitStartGame", server + "step.game.end.StepEndGame"));
        if (!"48047183b1809cee44637cd1d71ec4ec2d2ac4f1".equals(revision))
            callers.add(server + "match.CompactSessionFixture");
        for (String name : callers) {
            try {
                Class.forName(name, false, getClass().getClassLoader());
            } catch (ClassNotFoundException failure) {
                throw new IllegalStateException("Missing comparison clock caller " + name, failure);
            }
        }
        RecoveryDice.class.getDeclaredMethod("roll", int.class);
        var clocks = MemberSubstitution.relaxed()
            .method(isDeclaredBy(System.class).and(named("currentTimeMillis")))
            .replaceWith(EngineComparison.class.getMethod("now"))
            .constructor(isDeclaredBy(Date.class).and(takesArguments(0)))
            .replaceWith(EngineComparison.class.getMethod("date"))
            .constructor(isDeclaredBy(RecoveryDice.class).and(takesArguments(0)))
            .replaceWith(EngineComparison.class.getMethod("openingDice"))
            .on(any());
        new AgentBuilder.Default().disableClassFormatChanges()
            .with(AgentBuilder.RedefinitionStrategy.RETRANSFORMATION)
            .with(new AgentBuilder.Listener.Adapter() {
                @Override
                public void onError(String name, ClassLoader loader, JavaModule module, boolean loaded, Throwable error) {
                    instrumentationError = new IllegalStateException("Could not instrument " + name, error);
                }
            })
            .type(namedOneOf(callers.toArray(String[]::new)))
            .transform((builder, type, loader, module, domain) -> builder.visit(clocks))
            .type(named(server + "match.RecoveryDice"))
            .transform((builder, type, loader, module, domain) ->
                builder.visit(Advice.to(Roll.class).on(named("roll").and(takesArguments(int.class)))))
            .installOn(ByteBuddyAgent.install());
        if (instrumentationError != null) throw new IllegalStateException(instrumentationError);
        active = this;
    }

    public static long now() { return active.clockMs; }
    public static Date date() { return new Date(now()); }

    // Spectators and weather run inside the session constructor, before the fixture seeds play.
    public static RecoveryDice openingDice() {
        return seededDice(active.seed, true);
    }

    // The comparison overlay must also compile against fixtures from older revisions.
    static RecoveryDice seededDice(long seed, boolean opening) {
        byte[] bytes = ByteBuffer.allocate(32).putLong(seed).put((byte) (opening ? 1 : 0)).array();
        return new RecoveryDice(new JsonObject().add("version", 1)
            .add("seed", Base64.getEncoder().encodeToString(bytes)).add("counter", 0));
    }

    void begin(JsonObject command) {
        clockMs = requiredLong(command, "clockMs");
        if ("create".equals(command.getString("operation", ""))) seed = requiredLong(command, "seed");
        draws = new JsonArray();
    }

    private long requiredLong(JsonObject command, String field) {
        var value = command.get(field);
        if (value == null || !value.isNumber()) throw new IllegalArgumentException("Comparison request needs " + field);
        return value.asLong();
    }

    void capture(JsonObject response, BogrukEngineFixture fixture) {
        JsonObject offers = new JsonObject();
        for (String role : new String[] {"home", "away"}) offers.add(role, fixture.reply(role).get("state"));
        if (instrumentationError != null) throw new IllegalStateException(instrumentationError);
        if (fixture.session.revision() == 0) response.add("java", Runtime.version().toString())
            .add("vendor", System.getProperty("java.vendor"));
        response.add("offers", offers).add("draws", draws);
    }

    // The inlined advice runs in RecoveryDice, outside this class's private scope.
    static void recordRoll(long before, int sides, int value, long after) {
        active.draws.add(new JsonObject().add("before", before).add("sides", sides)
            .add("value", value).add("after", after));
    }

    /** Observe the actual bounded roll, including any rejected bytes consumed by the stream. */
    public static class Roll {
        @Advice.OnMethodEnter
        public static long before(@Advice.FieldValue("counter") long counter) { return counter; }

        @Advice.OnMethodExit
        public static void after(@Advice.Enter long before, @Advice.Argument(0) int sides,
            @Advice.Return int value, @Advice.FieldValue("counter") long after) {
            EngineComparison.recordRoll(before, sides, value, after);
        }
    }
}
