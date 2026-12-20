package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.DiceRoller;
import com.fumbbl.ffb.server.GameState;

import com.eclipsesource.json.JsonObject;
import net.bytebuddy.agent.ByteBuddyAgent;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.utility.JavaModule;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static net.bytebuddy.matcher.ElementMatchers.is;
import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;

/** Installed only in the standalone, single-threaded replay JVM. */
public final class ReplayProbe {
    private static ReplayProbe active;
    private final Map<String, List<Long>> samples = new LinkedHashMap<>();
    private long nested;
    final RecordedDice dice;
    final EngineComparison clock = new EngineComparison();

    ReplayProbe(boolean capture) throws ReflectiveOperationException {
        dice = new RecordedDice(capture);
        clock.install(null);
        active = this;
        var errors = new ArrayList<Throwable>();
        new AgentBuilder.Default().disableClassFormatChanges()
            .with(AgentBuilder.RedefinitionStrategy.RETRANSFORMATION)
            .with(new AgentBuilder.Listener.Adapter() {
                @Override
                public void onError(String name, ClassLoader loader, JavaModule module, boolean loaded, Throwable error) {
                    errors.add(error);
                }
            })
            .type(is(DiceRoller.class))
            .transform((builder, type, loader, module, domain) -> builder
                .visit(Advice.to(Players.class).on(named("randomPlayerId")))
                .visit(Advice.to(Pool.class).on(named("rollDice").and(takesArguments(2))))
                .visit(Advice.to(Face.class).on(named("rollDice").and(takesArguments(int.class)))))
            .type(is(RecoveryDice.class).and(target -> !capture))
            .transform((builder, type, loader, module, domain) ->
                builder.visit(Advice.to(NoRandom.class).on(named("roll"))))
            .type(is(GameState.class).or(is(SetupSession.class)).or(is(Format4Records.class)))
            .transform((builder, type, loader, module, domain) -> builder.visit(Advice.to(Phase.class)
                .on(named("handleCommand").or(named("reply").and(takesArguments(5))).or(named("capture")))))
            .installOn(ByteBuddyAgent.getInstrumentation());
        if (!errors.isEmpty()) throw new IllegalStateException("Replay instrumentation failed", errors.getFirst());
    }

    public static void group(int size) { active.dice.group(size); }
    public static void endGroup() { active.dice.endGroup(); }
    public static int request(DiceRoller roller, int sides) { return active.dice.request(roller, sides); }
    public static void returned(int value) { active.dice.returned(value); }
    public static void players(String[] ids) { active.dice.players(ids); }

    public static class Players {
        @Advice.OnMethodEnter
        public static void enter(@Advice.Argument(0) String[] ids) { players(ids); }

        @Advice.OnMethodExit
        public static void exit() { players(null); }
    }

    public static class Pool {
        @Advice.OnMethodEnter
        public static void enter(@Advice.Argument(0) int size) { group(size); }

        @Advice.OnMethodExit
        public static void exit() { endGroup(); }
    }

    public static class Face {
        @Advice.OnMethodEnter(skipOn = Advice.OnNonDefaultValue.class)
        public static int before(@Advice.This DiceRoller roller, @Advice.Argument(0) int sides) {
            return request(roller, sides);
        }

        @Advice.OnMethodExit
        public static void after(@Advice.Enter int supplied, @Advice.Return(readOnly = false) int value) {
            if (supplied != 0) value = supplied;
            returned(value);
        }
    }

    public static class NoRandom {
        @Advice.OnMethodEnter
        public static void enter() { throw new AssertionError("Unexpected recovery dice during recorded replay"); }
    }

    public static class Phase {
        @Advice.OnMethodEnter
        public static long before() { return System.nanoTime(); }

        @Advice.OnMethodExit
        public static void after(@Advice.Enter long start, @Advice.Origin("#m") String method) {
            phase(method, System.nanoTime() - start);
        }
    }

    public static void phase(String method, long nanos) {
        String name = switch (method) {
            case "handleCommand" -> "step";
            case "reply" -> "offer";
            case "capture" -> "recordEncode";
            default -> throw new AssertionError(method);
        };
        active.add(name, nanos);
        active.nested += nanos;
    }

    long start() {
        nested = 0;
        return System.nanoTime();
    }

    void stop(String name, long start) {
        add(name, System.nanoTime() - start - nested);
    }

    private void add(String name, long nanos) {
        if (nanos < 0) throw new AssertionError("Overlapping replay phases in " + name);
        samples.computeIfAbsent(name, ignored -> new ArrayList<>()).add(nanos);
    }

    void reset() { samples.clear(); }

    JsonObject report() {
        JsonObject phases = new JsonObject();
        long elapsed = 0;
        for (String phase : List.of("activation", "decision", "step", "offer", "recordEncode",
                "checkpointWrite", "recordDecode", "restore")) {
            List<Long> sorted = samples.get(phase);
            if (sorted == null || sorted.isEmpty()) throw new AssertionError("Missing phase " + phase);
            sorted.sort(Long::compare);
            long total = sorted.stream().mapToLong(Long::longValue).sum();
            elapsed += total;
            JsonObject stats = new JsonObject().add("samples", sorted.size()).add("totalNs", total);
            for (int p : new int[] {50, 95, 99, 100})
                stats.add("p" + p + "Ns", sorted.get((p * sorted.size() + 99) / 100 - 1));
            phases.add(phase, stats);
        }
        return new JsonObject().add("elapsedNs", elapsed).add("matchesPerSecond", 1e9 / elapsed).add("phases", phases);
    }
}
