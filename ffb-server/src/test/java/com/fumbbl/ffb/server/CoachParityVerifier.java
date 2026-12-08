package com.fumbbl.ffb.server;

import com.eclipsesource.json.JsonObject;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public final class CoachParityVerifier {
    public void verify(JsonObject fixture, Path scratch) throws Exception {
        Path root = Path.of("").toAbsolutePath();
        if (!Files.isDirectory(root.resolve("browser-client"))) root = root.getParent();
        Path input = scratch.resolve("coach-changes.json");
        Path log = scratch.resolve("parity.log");
        Files.writeString(input, fixture.toString());
        Process verifier = new ProcessBuilder(System.getenv().getOrDefault("FFB_COMPUTER_POLICY_NODE", "node"),
            root.resolve("tools/validation/coach-changes-parity.mjs").toString(), input.toString())
            .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(verifier.waitFor(30, TimeUnit.SECONDS), "Coach parity verification timed out");
            assertEquals(0, verifier.exitValue(), Files.readString(log));
        } finally {
            if (verifier.isAlive()) verifier.destroyForcibly();
        }
    }
}
