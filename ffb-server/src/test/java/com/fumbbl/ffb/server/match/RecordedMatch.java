package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Test-classpath adapter. The portable runner owns integrity, policy capture and the independent reader. */
public final class RecordedMatch {
    private final ReplayProbe probe;
    private final Format4Json codec = new Format4Json();
    private final List<JsonObject> events = new ArrayList<>();
    private final List<String> expected = new ArrayList<>();
    private final boolean capture;
    private JsonObject header;
    private SetupSession session;
    private int checkpoint;
    private int stage;
    private int revision;
    private BogrukEngineFixture fixture;

    public static void main(String[] args) throws Exception {
        var adapter = new RecordedMatch("capture".equals(args[0]));
        Path directory = Path.of(args[1]);
        if (adapter.capture) {
            adapter.export(directory);
        } else {
            adapter.read(directory);
            adapter.run(false, null);
            adapter.run(true, null);
            int warmup = Integer.parseInt(args[2]), trials = Integer.parseInt(args[3]);
            JsonArray reports = new JsonArray();
            for (int i = -warmup; i < trials; i++) {
                adapter.run(true, null);
                if (i >= 0) reports.add(adapter.probe.report());
            }
            System.out.println(new JsonObject().add("decisions", adapter.events.size() - 1)
                .add("draws", adapter.probe.dice.cursor()).add("checkpoint", adapter.header.get("checkpoint"))
                .add("warmup", warmup).add("trials", reports));
        }
    }

    private RecordedMatch(boolean capture) throws ReflectiveOperationException {
        this.capture = capture;
        probe = new ReplayProbe(capture);
    }

    private void export(Path directory) throws Exception {
        try (var input = new InputStreamReader(System.in, StandardCharsets.UTF_8)) {
            for (JsonValue value : JsonArray.readFrom(input)) events.add(value.asObject());
        }
        checkpoint = events.size() / 2;
        try (BufferedWriter output = new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(
                Files.newOutputStream(directory.resolve("expected.jsonl.gz"), StandardOpenOption.CREATE_NEW)), StandardCharsets.UTF_8))) {
            run(false, output);
        }
        try (BufferedWriter input = Files.newBufferedWriter(directory.resolve("inputs.jsonl"), StandardOpenOption.CREATE_NEW)) {
            input.write(header + "\n");
            for (var event : events) input.write(event + "\n");
        }
    }

    private void read(Path directory) throws IOException {
        try (var input = Files.newBufferedReader(directory.resolve("inputs.jsonl"))) {
            header = JsonObject.readFrom(input.readLine());
            if (header.getInt("schema", -1) != 1 || header.getInt("format", -1) != 4
                    || !"BB2025".equals(header.getString("ruleset", null))
                    || !RosterCatalog.VERSION.equals(header.getString("catalog", null)))
                throw new IllegalArgumentException("Unsupported schema, format, ruleset or catalog");
            checkpoint = header.get("checkpoint").asObject().get("event").asInt();
            input.lines().forEach(line -> events.add(JsonObject.readFrom(line)));
        }
        try (var output = new BufferedReader(new InputStreamReader(new GZIPInputStream(
                Files.newInputStream(directory.resolve("expected.jsonl.gz"))), StandardCharsets.UTF_8))) {
            output.lines().forEach(expected::add);
        }
        if (expected.size() != events.size() || checkpoint <= 0 || checkpoint >= events.size())
            throw new IllegalArgumentException("Incomplete match or invalid checkpoint");
    }

    private void run(boolean restore, BufferedWriter output) throws Exception {
        probe.reset();
        probe.dice.seek(0);
        revision = -1;
        stage = 0;
        try {
            for (int i = 0; i < events.size(); i++) {
                String context = "decision " + i + " revision " + revision + " stage " + stage;
                int firstDraw = probe.dice.cursor();
                try {
                    JsonObject wanted = capture ? null : JsonObject.readFrom(expected.get(i));
                    JsonObject row = execute(i, events.get(i), wanted);
                    String snapshot = commit(row);
                    observe(row);
                    if (capture) output.write(row + "\n");
                    else check("output", wanted, row);
                    if (i + 1 == checkpoint) checkpoint(i + 1, snapshot, row, restore);
                } catch (Exception | AssertionError failure) {
                    String detail = failure.getMessage();
                    String draw = detail != null && detail.startsWith("draw ") ? "" : "draw " + firstDraw + " ";
                    throw new AssertionError(context + " " + draw + detail, failure);
                }
            }
            if (!session.isComplete()) throw new AssertionError("Expected full time");
        } finally {
            if (fixture != null) fixture.close();
            fixture = null;
            session = null;
        }
    }

    private JsonObject execute(int i, JsonObject event, JsonObject wanted) throws Exception {
        if (capture) event.add("event", i).add("revision", revision).add("stage", stage).add("draws", new JsonArray());
        check("event", JsonValue.valueOf(i), event.get("event"));
        check("revision", JsonValue.valueOf(revision), event.get("revision"));
        check("stage", JsonValue.valueOf(stage), event.get("stage"));
        probe.dice.begin(event.get("draws").asArray(), capture ? null : wanted.get("results").asArray());
        JsonObject result = i == 0 ? activate(event) : apply(event);
        probe.dice.finish();
        revision = session.revision();
        JsonObject placement = session.stagedPlacement();
        stage = placement.get("stageSeq").asInt();
        JsonObject row = new JsonObject().add("event", i).add("results", probe.dice.results()).add("actor", event.get("actor"))
            .add("accepted", event.get("request")).add("reply", result).add("revision", revision).add("stage", stage);
        if (stage > 0) row.add("placement", placement);
        return row;
    }

    private JsonObject activate(JsonObject event) throws Exception {
        long seed = capture ? 44 : 0;
        probe.clock.begin(new JsonObject().add("operation", "create").add("clockMs", event.get("clockMs")).add("seed", seed));
        long start = probe.start();
        fixture = new BogrukEngineFixture("Orc", "Human", seed, true, BogrukEngineFixture.Mode.FORMAT4);
        probe.stop("activation", start);
        session = fixture.session.engine();
        // This profile supports one synthetic starting configuration. Refuse even a single roster change.
        JsonObject frozen = new MatchJson().frozenIdentity(fixture.document).remove("computer");
        JsonObject initial = new JsonObject().add("schema", 1).add("format", 4).add("ruleset", "BB2025")
            .add("catalog", RosterCatalog.VERSION).add("matchId", fixture.document.matchId)
            .add("defaultSetup", true).add("saveResume", true).add("teams", frozen);
        if (capture) header = initial;
        else check("start", new JsonObject(header).remove("checkpoint"), initial);
        return new JsonObject().add("code", "ACCEPTED");
    }

    private JsonObject apply(JsonObject event) {
        probe.clock.begin(event);
        String actor = event.get("actor").asString();
        JsonObject request = event.get("request").asObject();
        long start = probe.start();
        if ("away".equals(actor)) session.validateComputerDecision(request);
        JsonObject result;
        try {
            result = session.apply(actor, request, event.get("clockMs").asLong());
        } catch (MatchService.Failure failure) {
            throw new AssertionError("request " + request + " expected ACCEPTED, got " + failure.code, failure);
        }
        if (!"ACCEPTED".equals(result.getString("code", null)) || result.getBoolean("duplicate", false))
            throw new AssertionError("Expected a new accepted request, got " + result.get("code"));
        if ("away".equals(actor)) session.acceptComputerDecision(request);
        probe.stop("decision", start);
        return result.remove("state");
    }

    private void checkpoint(int next, String snapshot, JsonObject row, boolean restore) throws IOException {
        if (snapshot == null || stage != 0) throw new AssertionError("Checkpoint requires a committed record");
        JsonObject cursors = new JsonObject().add("event", next).add("draw", probe.dice.cursor()).add("revision", revision);
        if (capture) header.add("checkpoint", cursors);
        else check("checkpoint", header.get("checkpoint"), cursors);
        if (!restore) return;
        // Optional cross-build check on the synthetic corpus, outside the measured restore.
        String export = System.getenv("FFB_REPLAY_WRITE_CHECKPOINT");
        String prior = System.getenv("FFB_REPLAY_READ_CHECKPOINT");
        if (export != null && prior != null) throw new IllegalArgumentException("Choose one checkpoint mode");
        if (export != null) Files.writeString(Path.of(export), snapshot, StandardOpenOption.CREATE_NEW);
        if (prior != null) snapshot = Files.readString(Path.of(prior));
        long start = probe.start();
        session = SetupSession.restoreCompactSnapshot(fixture.server, snapshot);
        probe.stop("restore", start);
        probe.dice.seek(header.get("checkpoint").asObject().get("draw").asInt());
        revision = session.revision();
        var restored = new JsonObject();
        observe(restored);
        for (String field : restored.names()) check("restore." + field, row.get(field), restored.get(field));
    }

    private String commit(JsonObject row) {
        var captured = session.compactCapture();
        if (captured == null) return null;
        var prior = session.compactHistory();
        String digest = new CompactRecordDigest().advance(prior == null ? CompactRecordDigest.SEED : prior.digest(),
            captured.record().getBytes(StandardCharsets.UTF_8));
        var history = new CompactMatchWrite.History(session.revision() + 1, 0, digest);
        String[] snapshot = new String[1];
        long start = probe.start();
        var result = session.writeCompactSnapshot(history, candidate -> {
            snapshot[0] = candidate.snapshot();
            return CompactMatchWrite.Result.DURABLE;
        }, () -> { throw new AssertionError("Checkpoint write failed"); });
        probe.stop("checkpointWrite", start);
        if (result != CompactMatchWrite.Result.DURABLE) throw new AssertionError("Expected durable write");
        start = probe.start();
        row.add("record", codec.readRecord(captured.record())).add("keyframe",
            captured.keyframe() == null ? JsonValue.NULL : codec.readKeyframe(captured.keyframe()));
        probe.stop("recordDecode", start);
        return snapshot[0];
    }

    private void observe(JsonObject row) {
        JsonObject offers = new JsonObject();
        for (String role : List.of("home", "away")) {
            var view = session.decorateSaveResume(session.reply("load", "ACCEPTED", false, role)).get("state").asObject();
            var offer = new JsonObject();
            for (String field : List.of("callerRole", "actor", "decisionKind", "actions", "prompt", "gateRef",
                    "playerActionMenu", "movementForecast", "blockPreview", "savedFormations", "reaction", "clock",
                    "setupAdjustmentsExhausted", "stageSeq", "kickoff"))
                if (view.get(field) != null) offer.add(field, view.get(field));
            offers.add(role, offer);
        }
        row.add("offers", offers).add("state", session.spectatorView());
        if (session.isComplete()) row.add("result", session.browseSummary());
    }

    // Object names are unordered. Every array (including reports, options and modifiers) is ordered.
    static void check(String path, JsonValue wanted, JsonValue actual) {
        if (Objects.equals(wanted, actual)) return;
        if (wanted != null && actual != null) {
            if (wanted.isObject() && actual.isObject()) {
                JsonObject a = wanted.asObject(), b = actual.asObject();
                for (String key : a.names()) check(path + "." + key, a.get(key), b.get(key));
                for (String key : b.names()) if (a.get(key) == null) check(path + "." + key, null, b.get(key));
                return;
            }
            if (wanted.isArray() && actual.isArray()) {
                JsonArray a = wanted.asArray(), b = actual.asArray();
                for (int i = 0; i < Math.min(a.size(), b.size()); i++) check(path + "[" + i + "]", a.get(i), b.get(i));
                if (a.size() == b.size()) return;
                throw new AssertionError(path + " expected length " + a.size() + ", got " + b.size());
            }
        }
        throw new AssertionError(path + " expected " + show(wanted) + ", got " + show(actual));
    }

    private static String show(JsonValue value) {
        if (value == null) return "<absent>";
        String text = value.toString();
        return text.substring(0, Math.min(160, text.length()));
    }
}
