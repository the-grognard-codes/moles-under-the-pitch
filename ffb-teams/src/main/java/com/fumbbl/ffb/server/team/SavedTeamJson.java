package com.fumbbl.ffb.server.team;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

/**
 * Storage codec for saved document formats 1–4, including the exact validation fields.
 * Imported computed fields are shape-checked, then discarded on save.
 * Add display-only fields to the fresh objects in the browser adapter.
 */
public final class SavedTeamJson<D extends TeamData.Draft> {
	private final TeamJsonInput input = new TeamJsonInput();
	private final TeamData.Codec<D> drafts;

	public SavedTeamJson(TeamData<D> catalog) { this(catalog.codec()); }
	public SavedTeamJson(TeamData.Codec<D> drafts) { this.drafts = drafts; }
	public void fields(JsonObject object, String... names) { input.fields(object, names); }
	public void checkEnvelope(String text) { input.checkEnvelope(text); }
	public D draft(JsonObject value) { return drafts.decode(value); }
	public String teamId(JsonValue value) {
		String id = value.asString();
		if (!id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) throw new IllegalArgumentException("Invalid team ID");
		return id;
	}
	public int documentVersion(JsonValue value) {
		try {
			int version = value.asInt();
			if (version < 1 || version > 2147483646) throw new IllegalArgumentException();
			return version;
		} catch (RuntimeException failure) { throw new SavedTeamService.Failure("INVALID_DOCUMENT_VERSION"); }
	}
	public SavedTeamDocument<D> decode(String text) {
		checkEnvelope(text);
		JsonObject object = JsonObject.readFrom(text);
		fields(object, "formatVersion", "teamId", "documentVersion", "ruleset", "catalogVersion", "owner", "draft", "validation");
		int format = object.get("formatVersion").asInt();
		if (format != 1 && format != 2 && format != 3 && format != 4) throw new SavedTeamService.Failure("INVALID_DOCUMENT_VERSION");
		String id = teamId(object.get("teamId"));
		int version = documentVersion(object.get("documentVersion"));
		JsonObject owner = object.get("owner").asObject();
		fields(owner, "namespace", "subject");
		String subject = owner.get("subject").asString();
		if (format == 1 ? !"local".equals(owner.get("namespace").asString()) || !("home".equals(subject) || "away".equals(subject))
			: !"account".equals(owner.get("namespace").asString()) || !teamId(owner.get("subject")).equals(subject)) {
			throw new IllegalArgumentException("Unsupported owner metadata");
		}
		D draft = draft(object.get("draft").asObject());
		if (format == 4 && !draft.hasColors()) throw new IllegalArgumentException("Missing team colors");
		if ((format >= 3) != (draft.draftVersion() == TeamData.Draft.NAMED_VERSION)) throw new SavedTeamService.Failure("INVALID_DOCUMENT_VERSION");
		if (!draft.catalogKey().version().equals(object.get("catalogVersion").asString()) || !draft.catalogKey().ruleset().equals(object.get("ruleset").asString())) {
			throw new IllegalArgumentException("Inconsistent catalog metadata");
		}
		JsonObject validation = object.get("validation").asObject();
		fields(validation, "valid", "total", "budget", "skillPoints", "messages");
		validation.get("valid").asBoolean();
		for (String key : new String[] {"total", "budget", "skillPoints"}) {
			int amount = validation.get(key).asInt();
			if (amount < 0 || amount > 5000000) throw new IllegalArgumentException("Invalid computed field");
		}
		if (validation.get("messages").asArray().size() != 0) throw new IllegalArgumentException("Only saved snapshots may be imported");
		return new SavedTeamDocument<>(id, subject, version, draft, validation.toString());
	}
	public JsonObject encode(SavedTeamDocument<D> document) {
		boolean local = "home".equals(document.owner) || "away".equals(document.owner);
		return new JsonObject().add("formatVersion", document.draft.draftVersion() == TeamData.Draft.NAMED_VERSION ? (!document.draft.hasColors() ? 3 : 4) : local ? 1 : 2).add("teamId", document.teamId)
			.add("documentVersion", document.documentVersion).add("ruleset", document.draft.catalogKey().ruleset())
			.add("catalogVersion", document.draft.catalogKey().version())
			.add("owner", new JsonObject().add("namespace", local ? "local" : "account").add("subject", document.owner))
			.add("draft", encodeDraft(document.draft)).add("validation", JsonObject.readFrom(document.validationJson));
	}
	public JsonObject encodeDraft(D draft) { return drafts.encode(draft); }
	public JsonObject evaluation(TeamValidator.Evaluation evaluation) {
		JsonArray messages = new JsonArray();
		for (TeamValidator.Message message : evaluation.messages) messages.add(new JsonObject().add("code", message.code).add("path", message.path).add("text", message.text));
		return new JsonObject().add("valid", evaluation.isValid()).add("total", evaluation.total == null ? JsonValue.NULL : JsonValue.valueOf(evaluation.total))
			.add("budget", evaluation.budget).add("skillPoints", evaluation.skillPoints).add("messages", messages);
	}
}
