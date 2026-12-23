package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonObject;

/** Only public preparation data may leave the application. The invitation is private to the creator. */
public record PreparationResult(String requestId, String code, boolean duplicate, String role, JsonObject document,
	String invitationCode, String recoveryMatchId) {

	static PreparationResult accepted(String requestId, String owner, MatchService.Result result) {
		return new PreparationResult(requestId, "ACCEPTED", result.duplicate, result.document.roleOf(owner),
			new PreparationData().encode(result.document), null, null);
	}

	public static PreparationResult rejected(String requestId, String code) {
		return new PreparationResult(requestId, code, false, null, null, null, null);
	}

	@Override public String toString() { return "PreparationResult[requestId=" + requestId + ", code=" + code + "]"; }
}
