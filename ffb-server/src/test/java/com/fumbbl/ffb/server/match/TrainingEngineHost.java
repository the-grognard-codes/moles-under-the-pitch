package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.nio.charset.StandardCharsets;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Opt-in tools entry point. Matches are interleaved, never accessed concurrently.
 * CPU parallelism belongs to independent host processes: engine factories have shared state.
 */
public final class TrainingEngineHost {

	private final Map<String, BogrukEngineFixture> matches = new LinkedHashMap<>();
	public static void main(String[] args) throws Exception {
		new TrainingEngineHost().run(args.length == 0 ? 4 : Integer.parseInt(args[0]),
			Boolean.getBoolean("ffb.format4.parity"));
	}

	private void run(int capacity, boolean format4) throws Exception {
		EngineComparison comparison = Boolean.getBoolean("ffb.engine.comparison") ? new EngineComparison() : null;
		if (comparison != null && !format4) throw new IllegalArgumentException("Engine comparison requires format-4 parity");
		if (format4 && capacity != 1) throw new IllegalArgumentException("Format-4 parity needs an isolated match");
		if (capacity < 1 || capacity > 32) throw new IllegalArgumentException("Capacity must be 1..32");
		if (comparison != null) comparison.install(System.getProperty("ffb.engine.revision"));
		// Isolated clock control for the seeded training investigation. The fixture supplies both dice streams.
		EngineComparison clock = Boolean.getBoolean("ffb.training.clock") ? new EngineComparison() : null;
		long commandIndex = 0;
		boolean fuzz = false;
		if (clock != null) {
			if (capacity != 1 || format4 || System.getProperty("ffb.training.opening") != null)
				throw new IllegalArgumentException("Training clock control needs an isolated seeded simulation");
			clock.install(null);
		}
		BogrukEngineFixture.Mode mode = format4 ? BogrukEngineFixture.Mode.FORMAT4
			: BogrukEngineFixture.Mode.MOCKED;
		Format4ParityCapture parity = format4 ? new Format4ParityCapture() : null;
		try (BufferedReader input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
			String line;
			while ((line = input.readLine()) != null) {
				String requestId = "", matchId = "";
				JsonObject response;
				try {
					JsonObject command = JsonObject.readFrom(line);
					requestId = command.getString("id", "");
					matchId = command.getString("match", "");
					if (comparison != null) comparison.begin(command);
					String operation = command.getString("operation", "");
					if (clock != null) {
						if ("create".equals(operation)) commandIndex = 0;
						clock.begin(command.add("clockMs", 1_700_000_000_000L + 100 * commandIndex++));
					}
					String role = command.getString("role", "away");
					if (matchId.isEmpty() || !("home".equals(role) || "away".equals(role)))
						throw new IllegalArgumentException("Invalid match or role");
					long workerStart = format4 ? System.nanoTime() : 0;
					if ("create".equals(operation)) {
						if (matches.size() >= capacity || matches.containsKey(matchId))
							throw new IllegalArgumentException("Host capacity or duplicate match");
						fuzz = command.get("fuzzSquads") != null;
						if (fuzz && clock == null)
							throw new IllegalArgumentException("Fuzzing requires an isolated training clock");
						matches.put(matchId, fuzz
							? BogrukEngineFixture.fuzz(command.get("seed").asLong(), command.get("fuzzSquads").asObject())
							: new BogrukEngineFixture(command.getString("homeRoster", "Human"),
								command.getString("awayRoster", "Orc"), command.getLong("seed", 42), true, mode));
						response = matches.get(matchId).reply(role);
					} else if ("close".equals(operation)) {
						closeMatch(matchId);
						response = new JsonObject().add("code", "ACCEPTED");
					} else {
						BogrukEngineFixture fixture = matches.get(matchId);
						if (fixture == null) throw new IllegalArgumentException("Unknown match");
						if ("load".equals(operation)) response = fixture.reply(role);
						else if ("restore".equals(operation) && fuzz) {
							fixture.restore();
							response = fixture.reply(role);
						} else if ("apply".equals(operation)) {
							JsonObject request = command.get("request").asObject();
							response = fixture.apply(role, request);
						} else throw new IllegalArgumentException("Unknown operation");
					}
					BogrukEngineFixture active = matches.get(matchId);
					if (active != null && parity != null && active.session.compactCapture() != null)
						response.add("format4", parity.commit(active.session.engine(), workerStart, comparison != null));
					if (active != null && "home".equals(role)) response.add("trainingMovement", active.homeMovement());
					if (active != null && comparison != null) comparison.capture(response, active);
					if (clock != null) response.add("clockMs", EngineComparison.now());
				} catch (Exception failure) {
					closeMatch(matchId);
					failure.printStackTrace(System.err);
					response = failureResponse(failure, fuzz);
				}
				MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
				response.add("trainingResources", new JsonObject().add("heapUsedMiB", heap.getUsed() / 1048576.0)
					.add("heapCommittedMiB", heap.getCommitted() / 1048576.0));
				System.out.println(new JsonObject().add("id", requestId).add("match", matchId).add("response", response));
			}
		} finally {
			for (BogrukEngineFixture fixture : matches.values()) fixture.close();
			matches.clear();
		}
	}

	static JsonObject failureResponse(Exception failure, boolean fuzz) {
		if (!fuzz) return new JsonObject().add("code", "HARNESS_FAILURE").add("error", failure.toString());

		// SetupSession wraps engine crashes in SESSION_UNAVAILABLE. Only bare failures are rejections.
		String code = failure instanceof MatchService.Failure rejection && failure.getCause() == null
			? rejection.code : "HARNESS_FAILURE";
		Throwable root = failure;
		var seen = new IdentityHashMap<Throwable, Boolean>();
		while (root.getCause() != null && seen.put(root, true) == null) root = root.getCause();
		StringWriter trace = new StringWriter();
		root.printStackTrace(new PrintWriter(trace));
		return new JsonObject().add("code", code).add("error", root.toString()).add("stack", trace.toString());
	}

	private void closeMatch(String matchId) {
		BogrukEngineFixture fixture = matches.remove(matchId);
		if (fixture != null) fixture.close();
	}
}
