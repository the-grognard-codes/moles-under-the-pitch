package com.fumbbl.ffb.server.team;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Current-catalog-only writes; immutable historical reads; no implicit migration or last-write-wins. */
public final class SavedTeamService<D extends TeamData.Draft> {
	private final SavedTeamRepository repository;
	private final TeamEvaluation<D> evaluation;
	private final SavedTeamJson<D> json;

	public SavedTeamService(SavedTeamRepository repository, TeamCatalogs<D, ?> catalogs) {
		this.repository = repository;
		evaluation = new TeamEvaluation<>(catalogs);
		json = new SavedTeamJson<>(evaluation);
	}

	public SavedTeamService(SavedTeamRepository repository, TeamData<D> catalog) {
		this(repository, new TeamCatalogs<>(catalog));
	}

	public TeamEvaluation<D> evaluation() { return evaluation; }
	public SavedTeamJson<D> codec() { return json; }

	public List<SavedTeamRepository.Record> list(String owner) throws SQLException {
		List<SavedTeamRepository.Record> records = repository.list(owner);
		// List is also a read path: verify stored envelopes and evaluate every draft before projecting metadata.
		for (SavedTeamRepository.Record record : records) inspect(record);
		return records;
	}
	public List<Summary> summaries(String owner) throws SQLException {
		List<Summary> result = new ArrayList<>();
		for (SavedTeamRepository.Record record : repository.list(owner)) {
			try {
				Loaded<D> loaded = inspect(record);
				D draft = loaded.document.draft;
				String status = !"CURRENT".equals(loaded.versionStatus) ? loaded.versionStatus
					: loaded.validation.isValid() ? "CURRENT" : "VALIDATION_FAILED";
				result.add(new Summary(record, draft.teamName(), draft.rosterId(), status));
			} catch (RuntimeException failure) {
				result.add(new Summary(record, "", "", "UNAVAILABLE"));
			}
		}
		return result;
	}
	public Loaded<D> load(String owner, String id) throws SQLException { return inspect(required(owner, id)); }
	public Loaded<D> create(String owner, D draft) throws SQLException {
		TeamValidator.Evaluation result = accepted(draft);
		draft = evaluation.current().withDefaults(draft);
		uniqueName(owner, null, draft);
		SavedTeamDocument<D> document = new SavedTeamDocument<>(UUID.randomUUID().toString(), owner, 1, draft, json.evaluation(result).toString());
		repository.insert(record(document));
		return new Loaded<>(document, "CURRENT", result);
	}
	/** V2 creates bind their identifier to account and intent, so lost replies cannot duplicate a team. */
	public Loaded<D> create(String owner, String requestId, D draft) throws SQLException {
		if (requestId == null || !requestId.matches("[A-Za-z0-9_-]{1,100}")) throw new Failure("INVALID_REQUEST");
		if (draft.draftVersion() != TeamData.Draft.NAMED_VERSION) throw new Failure("INVALID_DOCUMENT_VERSION");
		String id = UUID.nameUUIDFromBytes(("saved-team-v2\n" + owner + "\n" + requestId).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
		TeamValidator.Evaluation result = accepted(draft);
		draft = evaluation.current().withDefaults(draft);
		SavedTeamDocument<D> document = new SavedTeamDocument<>(id, owner, 1, draft, json.evaluation(result).toString());
		SavedTeamRepository.Record previous = repository.find(owner, id);
		if (previous != null) {
			Loaded<D> loaded = inspect(previous);
			if (!json.encode(loaded.document).equals(json.encode(document))) throw new Failure("CONFLICT");
			return loaded;
		}
		uniqueName(owner, null, draft);
		repository.insert(record(document));
		return new Loaded<>(document, "CURRENT", result);
	}
	public Loaded<D> update(String owner, String id, int expectedVersion, D draft) throws SQLException {
		checkVersion(expectedVersion);
		Loaded<D> previous = load(owner, id);
		if (previous.document.documentVersion != expectedVersion) throw new Failure("CONFLICT");
		if (!"CURRENT".equals(previous.versionStatus)) throw new Failure(previous.versionStatus);
		if (draft.draftVersion() != previous.document.draft.draftVersion()) throw new Failure("MIGRATION_REQUIRED");
		if (!previous.document.draft.catalogKey().version().equals(draft.catalogKey().version())) throw new Failure("MIGRATION_REQUIRED");
		if (!previous.document.draft.catalogKey().ruleset().equals(draft.catalogKey().ruleset()))
			throw new Failure("VALIDATION_FAILED", evaluation.evaluate(draft).validation());
		draft = evaluation.current().retainOmittedChoices(draft, previous.document.draft);
		TeamValidator.Evaluation result = accepted(draft);
		draft = evaluation.current().withDefaults(draft);
		uniqueName(owner, id, draft);
		if (expectedVersion >= 2147483646) throw new Failure("INVALID_DOCUMENT_VERSION");
		SavedTeamDocument<D> document = new SavedTeamDocument<>(id, owner, expectedVersion + 1, draft, json.evaluation(result).toString());
		if (!repository.replace(record(document), expectedVersion)) throw new Failure("CONFLICT");
		return new Loaded<>(document, "CURRENT", result);
	}
	public Loaded<D> importDocument(String owner, String text) throws SQLException {
		SavedTeamDocument<D> document = json.decode(text);
		// Always evaluate untrusted imported choices, never reuse their validation claim.
		accepted(document.draft);
		SavedTeamRepository.Record existing = repository.find(owner, document.teamId);
		if (existing != null) {
			if (!owner.equals(document.owner)) throw new Failure("CONFLICT");
			return update(owner, document.teamId, document.documentVersion, document.draft);
		}
		if (document.documentVersion != 1) throw new Failure("CONFLICT");
		return create(owner, document.draft);
	}
	public void delete(String owner, String id, int expectedVersion) throws SQLException {
		checkVersion(expectedVersion);
		Loaded<D> previous = load(owner, id);
		if (previous.document.documentVersion != expectedVersion || !repository.delete(owner, id, expectedVersion)) throw new Failure("CONFLICT");
	}
	private TeamValidator.Evaluation accepted(D draft) {
		var checked = evaluation.evaluateForSave(draft);
		var result = checked.validation();
		if (!"CURRENT".equals(checked.versionStatus())) throw new Failure(checked.versionStatus(), result);
		if (!result.isValid()) throw new Failure("VALIDATION_FAILED", result);
		return result;
	}
	private void uniqueName(String owner, String teamId, D draft) throws SQLException {
		if ("home".equals(owner) || "away".equals(owner)) return;
		SavedTeamNames names = new SavedTeamNames();
		String key = names.key(draft.teamName());
		if (key.isEmpty()) return;
		for (SavedTeamRepository.Record existing : repository.list(owner)) {
			if (!existing.teamId.equals(teamId) && key.equals(names.documentKey(existing.json))) throw new Failure("TEAM_NAME_TAKEN");
		}
	}
	private Loaded<D> inspect(SavedTeamRepository.Record record) {
		SavedTeamDocument<D> document = json.decode(record.json);
		if (!document.teamId.equals(record.teamId) || !document.owner.equals(record.owner)
			|| document.documentVersion != record.documentVersion || !document.draft.catalogKey().version().equals(record.catalogVersion)) {
			throw new Failure("PERSISTENCE_FAILED");
		}
		var checked = evaluation.evaluate(document.draft);
		boolean legacyAccount = document.draft.draftVersion() != TeamData.Draft.NAMED_VERSION
			&& !"home".equals(document.owner) && !"away".equals(document.owner);
		String status = legacyAccount && "CURRENT".equals(checked.versionStatus()) ? "MIGRATION_REQUIRED" : checked.versionStatus();
		return new Loaded<>(document, status, checked.validation());
	}
	private SavedTeamRepository.Record required(String owner, String id) throws SQLException {
		SavedTeamRepository.Record record = repository.find(owner, id);
		if (record == null) throw new Failure("NOT_FOUND");
		return record;
	}
	private SavedTeamRepository.Record record(SavedTeamDocument<D> document) {
		return new SavedTeamRepository.Record(document.teamId, document.owner, document.documentVersion,
			document.draft.catalogKey().version(), json.encode(document).toString());
	}
	private void checkVersion(int version) { if (version < 1 || version > 2147483646) throw new Failure("INVALID_DOCUMENT_VERSION"); }
	public static final class Loaded<D extends TeamData.Draft> {
		public final SavedTeamDocument<D> document;
		public final String versionStatus;
		public final TeamValidator.Evaluation validation;
		/** Only pass validated choices to a compatible match-team freezer. */
		public <T extends TeamData.Draft> T draftFor(TeamData<T> catalog) {
			if (!"CURRENT".equals(versionStatus)) throw new Failure(versionStatus);
			if (!catalog.key().equals(document.draft.catalogKey())) throw new Failure("VERSION_UNAVAILABLE");
			if (!validation.isValid()) throw new Failure("VALIDATION_FAILED");
			return catalog.draftType().cast(document.draft);
		}

		private Loaded(SavedTeamDocument<D> document, String versionStatus, TeamValidator.Evaluation validation) {
			this.document = document; this.versionStatus = versionStatus; this.validation = validation;
		}
	}
	public static final class Summary {
		public final SavedTeamRepository.Record record;
		public final String teamName, rosterId, eligibility;
		private Summary(SavedTeamRepository.Record record, String teamName, String rosterId, String eligibility) {
			this.record = record; this.teamName = teamName; this.rosterId = rosterId; this.eligibility = eligibility;
		}
	}
	public static final class Failure extends IllegalArgumentException {
		public final String code;
		public final TeamValidator.Evaluation validation;
		public Failure(String code) { this(code, null); }
		public Failure(String code, TeamValidator.Evaluation validation) { super(code); this.code = code; this.validation = validation; }
	}
}
