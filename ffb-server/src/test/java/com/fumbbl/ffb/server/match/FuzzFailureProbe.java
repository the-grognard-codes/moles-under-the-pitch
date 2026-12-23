package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** Exercise the host's exception mapping and the JVM's uncaught-error output over real pipes. */
public final class FuzzFailureProbe {
	public static void main(String[] args) throws Exception {
		var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
		var command = JsonObject.readFrom(input.readLine());
		int seed = command.get("seed").asInt();
		if (seed == 4) {
			System.err.println("Picked up JAVA_TOOL_OPTIONS: private-value");
			overflow(200);
		}
		var failure = new MatchService.Failure(seed == 3 ? "INVALID_OPTION" : "SESSION_UNAVAILABLE");
		if (seed == 1) failure.initCause(new IllegalStateException(new NullPointerException("first")));
		if (seed == 2) failure.initCause(new ClassCastException("second"));
		System.out.println(new JsonObject().add("id", command.get("id"))
			.add("response", TrainingEngineHost.failureResponse(failure, true)));
	}

	private static void overflow(int depth) {
		if (depth == 0) throw new AssertionError("fatal: detail", new IllegalStateException("cause"));
		overflow(depth - 1);
	}
}
