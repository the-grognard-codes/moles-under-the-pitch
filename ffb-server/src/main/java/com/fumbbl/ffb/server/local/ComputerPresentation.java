package com.fumbbl.ffb.server.local;

import com.eclipsesource.json.JsonObject;

/** Transient publication metadata, scoped to a live match on the protocol worker. */
final class ComputerPresentation {
	private int revision = -1;
	private int stage = -1;
	private long publishedAt;
	private int presentationMs;
	double speed = 1;

	void publish(JsonObject state, LiveMatchTranscript transcript) {
		int next = state.getInt("revision", -1);
		int sequence = state.getInt("stageSeq", 0);
		if (next < revision || next == revision && sequence <= stage) return;
		publishedAt = System.currentTimeMillis();
		presentationMs = 0;
		String frame = next > revision && sequence == 0 ? transcript.publicRecord() : null;
		if (frame != null) {
			JsonObject record = JsonObject.readFrom(frame).get("record").asObject();
			presentationMs = new PresentationBudget().milliseconds(record);
		}
		revision = next;
		stage = sequence;
	}

	JsonObject timing() {
		return new JsonObject().add("publishedAt", publishedAt).add("serverNow", System.currentTimeMillis()).add("presentationMs", presentationMs).add("speed", speed);
	}
}
