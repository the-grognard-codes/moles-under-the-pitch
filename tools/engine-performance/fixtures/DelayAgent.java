package com.fumbbl.ffb.performance;

import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;

import java.io.IOException;
import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

import static net.bytebuddy.matcher.ElementMatchers.named;

/** Loaded only in separate positive controls. Never change a checkout or scale reported values. */
public final class DelayAgent {
    private static final AtomicLong calls = new AtomicLong();
    private static long nanos;
    private static String phase;

    public static void premain(String settings, Instrumentation instrumentation) {
        String[] parts = settings.split(",");
        nanos = Long.parseLong(parts[1]);
        String target;
        String method;
        Class<?> advice;
        switch (parts[0]) {
            case "replay" -> {
                target = "match.ReplayProbe";
                method = "stop";
                phase = "decision";
                advice = BeforeStop.class;
            }
            case "training" -> {
                target = "match.TrainingEngineHost";
                method = "main";
                advice = Startup.class;
            }
            case "storage", "restore" -> {
                target = "local.BrowserRequestTiming";
                method = "span";
                phase = parts[0].equals("restore") ? "RECOVERY_RESTORE" : "CHECKPOINT";
                advice = AfterStart.class;
            }
            default -> throw new IllegalArgumentException("Unknown delay target");
        }
        new AgentBuilder.Default().disableClassFormatChanges()
            .type(named("com.fumbbl.ffb.server." + target))
            .transform((builder, type, loader, module, domain) ->
                builder.visit(Advice.to(advice).on(named(method))))
            .installOn(instrumentation);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (calls.get() == 0) return;
            try {
                Files.writeString(Path.of(System.getenv("MUTP_DELAY_LOG")), calls.get() + "\n",
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException error) {
                throw new IllegalStateException(error);
            }
        }));
    }

    public static void delay(String name) {
        if (phase != null && !phase.equals(name)) return;
        long start = System.nanoTime();
        long remaining = nanos;
        while (remaining > 0) {
            LockSupport.parkNanos(remaining);
            remaining = nanos - (System.nanoTime() - start);
        }
        calls.incrementAndGet();
    }

    public static class BeforeStop {
        @Advice.OnMethodEnter
        public static void enter(@Advice.Argument(0) String name) { DelayAgent.delay(name); }
    }

    public static class AfterStart {
        @Advice.OnMethodExit
        public static void exit(@Advice.Argument(0) Object phase) { DelayAgent.delay(phase.toString()); }
    }

    public static class Startup {
        @Advice.OnMethodEnter
        public static void enter() { DelayAgent.delay(null); }
    }
}
