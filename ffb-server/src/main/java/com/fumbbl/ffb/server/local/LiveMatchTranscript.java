package com.fumbbl.ffb.server.local;

import com.fumbbl.ffb.server.match.CoachChange;
import com.fumbbl.ffb.server.match.MatchViewPatch;
import com.fumbbl.ffb.server.match.SetupApplication;

import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;

/** One best-effort public frame, shared only within a durable state's delivery on the protocol worker. */
final class LiveMatchTranscript {
	record ChangeFrame(String text, boolean keyframe) { }

	private final SetupApplication setup;
	private final String matchId;
	private final int revision;
	private boolean publicRecordLoaded;
	private String publicRecord;
	private ChangeFrame keyframedRecord;
	private JsonObject recordedState;

	LiveMatchTranscript(SetupApplication setup, String matchId, JsonObject state) {
		this.setup = setup;
		this.matchId = matchId;
		this.revision = state.getInt("revision", -1);
	}

	int retainedCharacters() {
		return (publicRecord == null ? 0 : publicRecord.length())
			+ (keyframedRecord == null || !keyframedRecord.keyframe() ? 0 : keyframedRecord.text().length())
			+ (recordedState == null ? 0 : recordedState.toString().length());
	}

	boolean keyframeRevision() { return CoachChange.keyframeRevision(revision); }
	int revision() { return revision; }

	ChangeFrame publicRecord(boolean keyframes) {
		String record = publicRecord();
		if (record == null) return null;
		if (!keyframes || !keyframeRevision()) return new ChangeFrame(record, false);
		if (keyframedRecord == null) {
			String candidate = JsonObject.readFrom(record).add("keyframe", recordedState).toString();
			keyframedRecord = fits(candidate) ? new ChangeFrame(candidate, true) : new ChangeFrame(record, false);
		}
		return keyframedRecord;
	}

	// Both delivery paths use the same public record. The coach frame keeps its existing wire type.
	String publicRecord() {
		if (publicRecordLoaded || revision < 1) return publicRecord;
		publicRecordLoaded = true;
		try {
			var change = setup.coachChange(matchId, revision);
			if (change == null) return publicRecord;
			String encoded = change.publicFrame();
			if (fits(encoded)) {
				publicRecord = encoded;
				recordedState = change.state();
			}
		} catch (SQLException | RuntimeException unavailable) {
			// The mandatory envelope will request snapshot repair.
		}
		return publicRecord;
	}

	String spectatorChange(JsonObject publicView) {
		ChangeFrame change = spectatorChange(publicView, false);
		return change == null ? null : change.text();
	}

	ChangeFrame spectatorChange(JsonObject publicView, boolean keyframes) {
		ChangeFrame record = publicRecord(keyframes);
		if (record == null) return null;
		JsonObject change = JsonObject.readFrom(record.text()).set("type", "spectatorChange")
			.add("status", new MatchViewPatch().between(recordedState, publicView));
		String encoded = change.toString();
		if (fits(encoded)) return new ChangeFrame(encoded, record.keyframe());
		if (!record.keyframe()) return null;
		encoded = change.remove("keyframe").toString();
		return fits(encoded) ? new ChangeFrame(encoded, false) : null;
	}

	private boolean fits(String encoded) {
		return encoded.getBytes(StandardCharsets.UTF_8).length <= BrowserMatchTransport.MAX_LIVE_TRANSCRIPT_BYTES;
	}

	JsonObject offer(JsonObject response, JsonObject state) {
		JsonValue patch = recordedState == null || state.getInt("revision", -1) != revision ? JsonValue.NULL
			: new MatchViewPatch().between(recordedState, state);
		JsonObject offer = new JsonObject().add("version", 2).add("type", "coachOffer").add("requestId", response.get("requestId"))
			.add("code", "ACCEPTED").add("duplicate", response.getBoolean("duplicate", false)).add("matchId", matchId)
			.add("revision", state.getInt("revision", -1)).add("role", state.getString("callerRole", "")).add("patch", patch);
		if (response.get("status") != null) offer.add("status", response.get("status"));
		if (response.get("status") != null && response.get("acceptedRevision") != null) offer.add("acceptedRevision", response.get("acceptedRevision"));
		return offer;
	}

}
