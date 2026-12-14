package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.local.EnvelopeTransportProbe;
import com.fumbbl.ffb.server.match.OperatingEnvelopeTest.Client;
import com.fumbbl.ffb.server.match.OperatingEnvelopeTest.FirebaseProviderDouble;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Authenticated V2 traffic with real compact persistence and a Firebase latency double. */
final class FirebaseWorkerLatencyWorkload {
	private static final double WORKER_P99_BUDGET_MS = 100;
	private static final int MINIMUM_SAMPLES_PER_GROUP = 500;
	private static final long FORMER_PROVIDER_REVALIDATION_MILLIS = 5_000;
	private enum Kind { LOAD, COLD_LOAD, DECISION, FINAL_DECISION }
	private record Sample(int half, Kind kind, long executionNanos) { }

	private final OperatingEnvelopeTest wire;
	private final EnvelopeTransportProbe probe;

	FirebaseWorkerLatencyWorkload(OperatingEnvelopeTest wire, EnvelopeTransportProbe probe) {
		this.wire = wire;
		this.probe = probe;
	}

	void run(SetupApplication application, List<String> ids, JsonObject report, FirebaseProviderDouble provider) throws Exception {
		Client home = wire.connect("home"), away = wire.connect("away");
		int authenticatedCalls = provider.calls();
		assertEquals(2, authenticatedCalls, "Expected the provider to check revocation for both sign-ins");
		report.add("providerLatencyMillis", provider.delayMillis()).add("signInProviderCalls", authenticatedCalls)
			.add("warmupMatches", 1).add("measuredMatches", ids.size() - 1).add("workerP99BudgetMs", WORKER_P99_BUDGET_MS);
		List<Sample> samples = new ArrayList<>();

		// Let the former five-second provider reuse window elapse before exercising the sessions.
		Thread.sleep(FORMER_PROVIDER_REVALIDATION_MILLIS + 100);
		for (int match = 0; match < ids.size(); match++) {
			boolean measured = match > 0;
			String id = ids.get(match);
			var initial = probe.measureIngress(() -> wire.accepted(away, wire.setup(id, "load")));
			int initialHalf = initial.response().get("state").asObject().getInt("half", 0);
			if (measured && initialHalf > 0) samples.add(new Sample(initialHalf, Kind.LOAD, initial.executionNanos()));
			boolean finished = false;
			long priorDecisionNanos = -1;
			for (int step = 0; step < 256; step++) {
				var loaded = probe.measureIngress(() -> wire.accepted(home, wire.setup(id, "load")));
				var view = loaded.response().get("state").asObject();
				boolean terminal = "FULL_TIME".equals(view.getString("phase", ""));
				int half = view.getInt("half", 0), revision = view.getInt("revision", -1);
				boolean activeHalf = half == 1 || half == 2;
				if (measured && activeHalf) {
					samples.add(new Sample(half, Kind.LOAD, loaded.executionNanos()));
					// Match the soak's resulting half. Terminal work contributes only to healthy workers.
					if (priorDecisionNanos >= 0) samples.add(new Sample(half,
						terminal ? Kind.FINAL_DECISION : Kind.DECISION, priorDecisionNanos));
				}
				if (terminal) {
					assertEquals(2, half);
					finished = true;
					break;
				}
				Client actor = "away".equals(view.getString("actor", "")) ? away : home;

				if (activeHalf) {
					long restorations = probe.control(() -> {
						int before = application.lifecycleMetrics().getInt("residentSessions", -1);
						application.release(id);
						var after = application.lifecycleMetrics();
						assertEquals(before - 1, after.getInt("residentSessions", -1), "Cold load must evict the resident match");
						return after.getLong("restoredSessions", -1);
					});
					var restored = probe.measureIngress(() -> wire.accepted(actor, wire.setup(id, "load")));
					view = restored.response().get("state").asObject();
					assertEquals(revision, view.getInt("revision", -1));
					assertEquals(half, view.getInt("half", -1));
					assertEquals(restorations + 1, probe.control(() -> application.lifecycleMetrics().getLong("restoredSessions", -1)).longValue(),
						"Cold load must reconstruct the match from durable storage");
					if (measured) samples.add(new Sample(half, Kind.COLD_LOAD, restored.executionNanos()));
				} else if (actor == away) {
					view = wire.accepted(away, wire.setup(id, "load")).get("state").asObject();
				}

				var decision = BogrukEngineFixture.recordedDecision(id, view, "latency-" + match + "-" + step, true).set("version", 2);
				var applied = probe.measureIngress(() -> wire.accepted(actor, decision));
				(actor == home ? away : home).publication(id, revision + 1);
				priorDecisionNanos = applied.executionNanos();
			}
			assertTrue(finished, "The latency workload must play through both halves to full time");
			// The 32 measured matches fill the resident limit. Release the completed warmup first.
			if (!measured) probe.control(() -> { application.release(id); return null; });
		}

		int requestProviderCalls = provider.calls() - authenticatedCalls;
		JsonArray workerLatency = new JsonArray();
		report.add("requestProviderCalls", requestProviderCalls).add("workerLatency", workerLatency);
		for (int half : List.of(1, 2)) {
			workerLatency.add(distribution(half, "healthy", samples.stream().filter(sample -> sample.half() == half).toList()));
			workerLatency.add(distribution(half, "decision", samples.stream().filter(sample -> sample.half() == half && sample.kind() == Kind.DECISION).toList()));
			workerLatency.add(distribution(half, "coldLoad", samples.stream().filter(sample -> sample.half() == half && sample.kind() == Kind.COLD_LOAD).toList()));
		}
		System.out.println("FIREBASE_WORKER_LATENCY " + workerLatency);
		assertEquals(0, requestProviderCalls, "Authorized gameplay must make zero additional Firebase calls");
		for (var value : workerLatency) {
			JsonObject result = value.asObject();
			assertTrue(result.getInt("samples", 0) >= MINIMUM_SAMPLES_PER_GROUP, result::toString);
			assertTrue(result.getDouble("p99Ms", -1) <= WORKER_P99_BUDGET_MS, result::toString);
		}
	}

	private JsonObject distribution(int half, String group, List<Sample> samples) {
		long[] sorted = samples.stream().mapToLong(Sample::executionNanos).sorted().toArray();
		double p99Ms = sorted.length == 0 ? -1 : sorted[(int) Math.ceil(sorted.length * .99) - 1] / 1e6;
		return new JsonObject().add("half", half).add("group", group).add("samples", sorted.length).add("p99Ms", p99Ms);
	}
}
