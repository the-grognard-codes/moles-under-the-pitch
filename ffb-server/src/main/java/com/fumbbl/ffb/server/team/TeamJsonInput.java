package com.fumbbl.ffb.server.team;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;

import com.eclipsesource.json.JsonObject;

/** Size, depth and exact-field checks for untrusted team documents and requests. */
public final class TeamJsonInput {
	/** Bound parsing before the recursive JSON parser sees untrusted input. */
	public void checkEnvelope(String text) {
		if (text == null || text.length() > 16384 || text.getBytes(StandardCharsets.UTF_8).length > 16384) {
			throw new IllegalArgumentException("Message exceeds 16 KiB.");
		}
		boolean quoted = false, escaped = false;
		int depth = 0;
		for (int index = 0; index < text.length(); index++) {
			char ch = text.charAt(index);
			if (quoted) {
				if (escaped) escaped = false;
				else if (ch == '\\') escaped = true;
				else if (ch == '"') quoted = false;
			} else if (ch == '"') quoted = true;
			else if (ch == '{' || ch == '[') { if (++depth > 8) throw new IllegalArgumentException("JSON nesting exceeds eight."); }
			else if (ch == '}' || ch == ']') depth--;
		}
	}

	public void fields(JsonObject object, String... fields) {
		if (object.size() != fields.length || !new HashSet<>(object.names()).equals(new HashSet<>(Arrays.asList(fields)))) {
			throw new IllegalArgumentException("Missing, duplicate or unsupported fields.");
		}
	}
}
