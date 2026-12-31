package com.fumbbl.ffb.server.team;

import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;
import com.fumbbl.ffb.server.team.bb2025.TeamDraft;
import com.fumbbl.ffb.server.team.bb2025.TeamValidation;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Current-catalog-only writes; immutable historical reads; no implicit migration or last-write-wins. */
public final class SavedTeamService {
	private final SavedTeamRepository repository;
	private final TeamValidation validation;
	private final SavedTeamJson json;
	private final String selectableCatalogVersion;
	private final TeamCatalogs<RosterCatalog> catalogs;

	public SavedTeamService(SavedTeamRepository repository, TeamCatalogs<RosterCatalog> catalogs) {
		this(repository, catalogs, RosterCatalog.VERSION);
	}

	public RosterCatalog catalog() { return catalogs.current(); }
	public SavedTeamJson codec() { return json; }

	public SavedTeamService(SavedTeamRepository repository, RosterCatalog catalog) { this(repository, catalog, RosterCatalog.VERSION); }
	public SavedTeamService(SavedTeamRepository repository, RosterCatalog catalog, String selectableCatalogVersion) {
		this(repository, singleCatalog(catalog), selectableCatalogVersion);
	}

	private static TeamCatalogs<RosterCatalog> singleCatalog(RosterCatalog catalog) {
		var current = new TeamCatalogs.Key(RosterCatalog.RULESET, RosterCatalog.VERSION);
		return new TeamCatalogs<>(current, catalog);
	}

	private SavedTeamService(SavedTeamRepository repository, TeamCatalogs<RosterCatalog> catalogs, String selectableCatalogVersion) {
		this.catalogs = catalogs;
		this.repository = repository;
		this.validation = new TeamValidation(catalogs.current());
		this.json = new SavedTeamJson(catalogs.current());
		this.selectableCatalogVersion = selectableCatalogVersion;
	}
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
				Loaded loaded = inspect(record);
				TeamDraft draft = loaded.document.draft;
				String status = !"CURRENT".equals(loaded.versionStatus) ? loaded.versionStatus
					: loaded.validation.isValid() ? "CURRENT" : "VALIDATION_FAILED";
				result.add(new Summary(record, draft.teamName, draft.rosterId, status));
			} catch (RuntimeException failure) {
				result.add(new Summary(record, "", "", "UNAVAILABLE"));
			}
		}
		return result;
	}
	public Loaded load(String owner, String id) throws SQLException { return inspect(required(owner, id)); }
	public Loaded create(String owner, TeamDraft draft) throws SQLException {
		TeamValidation.Evaluation result = accepted(draft);
		if (draft.draftVersion == TeamDraft.FORMAT_VERSION) draft = draft.withEffectiveColors();
		uniqueName(owner, null, draft);
		SavedTeamDocument document = new SavedTeamDocument(UUID.randomUUID().toString(), owner, 1, draft, json.evaluation(result).toString());
		repository.insert(record(document));
		return new Loaded(document, "CURRENT", result);
	}
	/** V2 creates bind their identifier to account and intent, so lost replies cannot duplicate a team. */
	public Loaded create(String owner, String requestId, TeamDraft draft) throws SQLException {
		if (requestId == null || !requestId.matches("[A-Za-z0-9_-]{1,100}")) throw new Failure("INVALID_REQUEST");
		if (draft.draftVersion != TeamDraft.FORMAT_VERSION) throw new Failure("INVALID_DOCUMENT_VERSION");
		String id = UUID.nameUUIDFromBytes(("saved-team-v2\n" + owner + "\n" + requestId).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
		TeamValidation.Evaluation result = accepted(draft);
		if (draft.draftVersion == TeamDraft.FORMAT_VERSION) draft = draft.withEffectiveColors();
		SavedTeamDocument document = new SavedTeamDocument(id, owner, 1, draft, json.evaluation(result).toString());
		SavedTeamRepository.Record previous = repository.find(owner, id);
		if (previous != null) {
			Loaded loaded = inspect(previous);
			if (!json.encode(loaded.document).equals(json.encode(document))) throw new Failure("CONFLICT");
			return loaded;
		}
		uniqueName(owner, null, draft);
		repository.insert(record(document));
		return new Loaded(document, "CURRENT", result);
	}
	public Loaded update(String owner, String id, int expectedVersion, TeamDraft draft) throws SQLException {
		checkVersion(expectedVersion);
		Loaded previous = load(owner, id);
		if (previous.document.documentVersion != expectedVersion) throw new Failure("CONFLICT");
		if (!"CURRENT".equals(previous.versionStatus)) throw new Failure(previous.versionStatus);
		if (draft.draftVersion != previous.document.draft.draftVersion) throw new Failure("MIGRATION_REQUIRED");
		if (!previous.document.draft.catalogVersion.equals(draft.catalogVersion)) throw new Failure("MIGRATION_REQUIRED");
		// Older callers may omit the extension; retain stored choices (including intentional deletion).
		if (draft.formations == null && draft.draftVersion == TeamDraft.FORMAT_VERSION)
			draft = draft.withFormations(previous.document.draft.effectiveFormations());
		TeamValidation.Evaluation result = accepted(draft);
		if (draft.draftVersion == TeamDraft.FORMAT_VERSION) draft = draft.withEffectiveColors();
		uniqueName(owner, id, draft);
		if (expectedVersion >= 2147483646) throw new Failure("INVALID_DOCUMENT_VERSION");
		SavedTeamDocument document = new SavedTeamDocument(id, owner, expectedVersion + 1, draft, json.evaluation(result).toString());
		if (!repository.replace(record(document), expectedVersion)) throw new Failure("CONFLICT");
		return new Loaded(document, "CURRENT", result);
	}
	public Loaded importDocument(String owner, String text) throws SQLException {
		SavedTeamDocument document = json.decode(text);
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
		Loaded previous = load(owner, id);
		if (previous.document.documentVersion != expectedVersion || !repository.delete(owner, id, expectedVersion)) throw new Failure("CONFLICT");
	}
	private TeamValidation.Evaluation accepted(TeamDraft draft) {
		TeamValidation.Evaluation result = validation.evaluateForSave(draft);
		String status = versionStatus(draft);
		if (!"CURRENT".equals(status)) throw new Failure(status, result);
		if (!result.isValid()) throw new Failure("VALIDATION_FAILED", result);
		return result;
	}
	private void uniqueName(String owner, String teamId, TeamDraft draft) throws SQLException {
		if ("home".equals(owner) || "away".equals(owner)) return;
		SavedTeamNames names = new SavedTeamNames();
		String key = names.key(draft.teamName);
		if (key.isEmpty()) return;
		for (SavedTeamRepository.Record existing : repository.list(owner)) {
			if (!existing.teamId.equals(teamId) && key.equals(names.documentKey(existing.json))) throw new Failure("TEAM_NAME_TAKEN");
		}
	}
	private String versionStatus(TeamDraft draft) {
		if (!catalogs.availableVersion(draft.catalogVersion)) return "VERSION_UNAVAILABLE";
		return selectableCatalogVersion.equals(draft.catalogVersion) ? "CURRENT" : "MIGRATION_REQUIRED";
	}
	private Loaded inspect(SavedTeamRepository.Record record) {
		SavedTeamDocument document = json.decode(record.json);
		if (!document.teamId.equals(record.teamId) || !document.owner.equals(record.owner)
			|| document.documentVersion != record.documentVersion || !document.draft.catalogVersion.equals(record.catalogVersion)) {
			throw new Failure("PERSISTENCE_FAILED");
		}
		String status = document.draft.draftVersion != TeamDraft.FORMAT_VERSION
			&& !"home".equals(document.owner) && !"away".equals(document.owner) ? "MIGRATION_REQUIRED" : versionStatus(document.draft);
		return new Loaded(document, status, validation.evaluate(document.draft));
	}
	private SavedTeamRepository.Record required(String owner, String id) throws SQLException {
		SavedTeamRepository.Record record = repository.find(owner, id);
		if (record == null) throw new Failure("NOT_FOUND");
		return record;
	}
	private SavedTeamRepository.Record record(SavedTeamDocument document) {
		return new SavedTeamRepository.Record(document.teamId, document.owner, document.documentVersion,
			document.draft.catalogVersion, json.encode(document).toString());
	}
	private void checkVersion(int version) { if (version < 1 || version > 2147483646) throw new Failure("INVALID_DOCUMENT_VERSION"); }
	public static final class Loaded {
		public final SavedTeamDocument document;
		public final String versionStatus;
		public final TeamValidation.Evaluation validation;
		private Loaded(SavedTeamDocument document, String versionStatus, TeamValidation.Evaluation validation) {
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
		public final TeamValidation.Evaluation validation;
		public Failure(String code) { this(code, null); }
		public Failure(String code, TeamValidation.Evaluation validation) { super(code); this.code = code; this.validation = validation; }
	}
}
