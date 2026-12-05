package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;

/** Public match conversation stored in the same recoverable checkpoint as native play. */
public final class MatchChat {
	static final int MAX_MESSAGES = 512;
	private final ChatRules rules = new ChatRules();
	private final JsonArray messages = new JsonArray();
	private final Map<String, Entry> requests = new LinkedHashMap<>();
	private final Map<String, Integer> spectatorNumbers = new LinkedHashMap<>();

	public MatchChat() { }

	public MatchChat(JsonObject saved) {
		exact(saved, "formatVersion", "messages", "requests");
		if (saved.getInt("formatVersion", -1) != 1) throw new IllegalArgumentException("Unsupported chat format");
		JsonArray stored = saved.get("messages").asArray();
		if (stored.size() > MAX_MESSAGES) throw new IllegalArgumentException("Chat limit");
		long priorTime = -1;
		HashSet<Integer> usedIndexes = new HashSet<>();
		for (JsonValue value : stored) {
			JsonObject message = value.asObject();
			exact(message, "index", "at", "revision", "authorId", "role", "text");
			if (message.getInt("index", -1) != messages.size() || message.getInt("revision", -1) < 0
				|| message.get("at").asLong() < 0 || message.get("at").asLong() < priorTime) throw new IllegalArgumentException("Chat order");
			rules.identity(message.getString("authorId", null)); rules.role(message.getString("role", null)); rules.content(message.getString("text", null));
			priorTime = message.get("at").asLong();
			messages.add(message);
			registerSpectator(message);
		}
		JsonArray history = saved.get("requests").asArray();
		if (history.size() != stored.size()) throw new IllegalArgumentException("Chat request count");
		for (JsonValue value : history) {
			JsonObject request = value.asObject();
			exact(request, "authorId", "requestId", "index", "text");
			String author = request.get("authorId").asString(), id = request.get("requestId").asString();
			rules.identity(author); rules.requestId(id); rules.content(request.get("text").asString());
			int index = request.getInt("index", -1);
			if (index < 0 || index >= messages.size() || !usedIndexes.add(index)
				|| !author.equals(messages.get(index).asObject().getString("authorId", null))
				|| !request.get("text").equals(messages.get(index).asObject().get("text"))
				|| requests.put(author + "\n" + id, new Entry(index, request.get("text").asString())) != null)
				throw new IllegalArgumentException("Chat request history");
		}
	}

	public Outcome append(String authorId, String authorRole, String id, String text, int revision, long now) {
		rules.validateSend(authorId, authorRole, id, text);
		if (revision < 0 || now < 0) throw new IllegalArgumentException("Invalid chat boundary");
		Entry prior = requests.get(authorId + "\n" + id);
		if (prior != null) {
			rules.checkRetry(prior.text, text);
			return new Outcome(messages.get(prior.index).asObject(), true);
		}
		if (messages.size() >= MAX_MESSAGES) throw new MatchService.Failure("CHAT_LIMIT");
		for (int index = messages.size() - 1; index >= 0; index--) {
			JsonObject previous = messages.get(index).asObject();
			if (authorId.equals(previous.getString("authorId", null))) {
				rules.checkRate(now, previous.get("at").asLong());
				break;
			}
		}
		long at = messages.isEmpty() ? now : Math.max(now, messages.get(messages.size() - 1).asObject().get("at").asLong());
		JsonObject message = new JsonObject().add("index", messages.size()).add("at", at).add("revision", revision)
			.add("authorId", authorId).add("role", authorRole).add("text", text);
		messages.add(message);
		registerSpectator(message);
		requests.put(authorId + "\n" + id, new Entry(message.getInt("index", -1), text));
		return new Outcome(message, false);
	}

	public Outcome duplicate(String authorId, String id, String text) {
		rules.identity(authorId); rules.requestId(id); rules.content(text);
		Entry prior = requests.get(authorId + "\n" + id);
		if (prior == null) throw new MatchService.Failure("MATCH_COMPLETED");
		rules.checkRetry(prior.text, text);
		return new Outcome(messages.get(prior.index).asObject(), true);
	}

	int size() { return messages.size(); }

	public JsonObject page(int from, int limit) {
		rules.validatePage(from, limit, messages.size());
		JsonArray selected = new JsonArray();
		for (int index = from; index < messages.size() && selected.size() < limit; index++) selected.add(publicMessage(messages.get(index).asObject()));
		return rules.page(from, messages.size(), selected);
	}

	private void registerSpectator(JsonObject message) {
		if ("spectator".equals(message.getString("role", null))) {
			String author = message.getString("authorId", null);
			if (!spectatorNumbers.containsKey(author)) spectatorNumbers.put(author, spectatorNumbers.size() + 1);
		}
	}

	private JsonObject publicMessage(JsonObject message) {
		JsonObject out = JsonObject.readFrom(message.toString());
		Integer number = "spectator".equals(message.getString("role", null)) ? spectatorNumbers.get(message.getString("authorId", null)) : null;
		return out.add("spectatorNumber", number == null ? JsonValue.NULL : JsonValue.valueOf(number));
	}

	public JsonObject json() {
		JsonArray history = new JsonArray();
		requests.forEach((key, entry) -> {
			int split = key.indexOf('\n');
			history.add(new JsonObject().add("authorId", key.substring(0, split)).add("requestId", key.substring(split + 1))
				.add("index", entry.index).add("text", entry.text));
		});
		return new JsonObject().add("formatVersion", 1).add("messages", messages).add("requests", history);
	}

	private static void exact(JsonObject value, String... fields) {
		if (value.size() != fields.length || !new HashSet<>(value.names()).equals(new HashSet<>(Arrays.asList(fields))))
			throw new IllegalArgumentException("Unexpected chat fields");
	}
	private static final class Entry {
		final int index; final String text;
		Entry(int index, String text) { this.index = index; this.text = text; }
	}
	public static final class Outcome {
		public final JsonObject message;
		public final boolean duplicate;
		private final JsonObject replyPage;

		Outcome(JsonObject message, boolean duplicate) {
			this(message, duplicate, null);
		}

		Outcome(JsonObject message, boolean duplicate, JsonObject replyPage) {
			this.message = message;
			this.duplicate = duplicate;
			this.replyPage = replyPage;
		}

		/** The row store returns its page from the same transaction. Legacy callers read it separately. */
		public JsonObject replyPage() { return replyPage; }
	}
}
