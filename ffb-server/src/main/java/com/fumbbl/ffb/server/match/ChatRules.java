package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Shared validation and public page format for checkpoint and indexed chat. */
final class ChatRules {
	private static final int MAX_PAGE_SIZE = 32;

	JsonObject page(int from, int total, JsonArray selected) {
		return new JsonObject().add("formatVersion", 2).add("from", from).add("next", from + selected.size())
			.add("total", total).add("messages", selected);
	}

	void validatePage(int from, int limit, int total) {
		if (from < 0 || from > total || limit < 1 || limit > MAX_PAGE_SIZE) throw new MatchService.Failure("INVALID_REQUEST");
	}

	void validateSend(String authorId, String authorRole, String id, String text) {
		identity(authorId);
		role(authorRole);
		requestId(id);
		content(text);
	}

	void checkRetry(String stored, String text) {
		if (!stored.equals(text)) throw new MatchService.Failure("REQUEST_ID_REUSED");
	}

	void checkRate(long now, long previous) {
		if (now - previous < 1000L) throw new MatchService.Failure("CHAT_RATE_LIMIT");
	}

	void identity(String value) {
		if (value == null || !value.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")) throw new IllegalArgumentException("Invalid chat author");
	}
	void role(String value) {
		if (!Arrays.asList("home", "away", "spectator").contains(value)) throw new IllegalArgumentException("Invalid chat role");
	}
	void requestId(String value) {
		if (value == null || !value.matches("[A-Za-z0-9_-]{1,100}")) throw new IllegalArgumentException("Invalid chat request ID");
	}
	void content(String value) {
		if (value == null || value.length() < 1 || value.length() > 300 || !value.equals(value.trim())
			|| value.getBytes(StandardCharsets.UTF_8).length > 1024 || value.chars().anyMatch(ch -> Character.isISOControl(ch)))
			throw new IllegalArgumentException("Invalid chat text");
	}
}
