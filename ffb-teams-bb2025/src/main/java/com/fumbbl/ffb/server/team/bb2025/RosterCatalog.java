package com.fumbbl.ffb.server.team.bb2025;

import com.fumbbl.ffb.SkillCategory;
import com.fumbbl.ffb.factory.SkillFactory;
import com.fumbbl.ffb.model.skill.Skill;
import com.fumbbl.ffb.server.team.Competition;
import com.fumbbl.ffb.server.team.MatchTeam;
import com.fumbbl.ffb.server.team.MatchTeam.Player;
import com.fumbbl.ffb.server.team.TeamCatalogs;
import com.fumbbl.ffb.server.team.TeamEntry;
import com.fumbbl.ffb.server.team.TeamValidator;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.eclipsesource.json.JsonObject;

/** Immutable curated recruitment data; provenance and exclusions: browser-client/catalog.md. */
public final class RosterCatalog implements TeamEntry<TeamDraft, TeamFormations.FormationSet> {

	public static final String LEGACY_VERSION = "bb2025-human-2026-09-08.1";
	public static final String PREVIOUS_VERSION = "bb2025-human-2026-09-24.1";
	public static final String HUMAN_SKILLS_VERSION = "bb2025-human-2026-09-25.1";
	public static final String VERSION = "bb2025-exhibition-2026-09-25.1";
	public static final String RULESET = "BB2025";
	public static final String ROSTER = "human";
	public static final String PRESET = "exhibition-1150";
	public static final int BUDGET = 1150000;
	public static final int MIN_PLAYERS = 11;
	public static final int MAX_PLAYERS = 16;
	public static final int SKILL_POINTS = 8;
	public static final int MAX_SECONDARY = 2;
	public static final int MAX_ELITE = 4;
	private static final TeamCatalogs.Key KEY = new TeamCatalogs.Key(RULESET, VERSION);
	private final TeamDraftJson codec = new TeamDraftJson();
	private final Map<String, Position> positions;
	private final Map<String, SkillOption> skills;
	private final Map<String, Resource> resources;
	private final String rosterId, name, league, specialRule;

	public RosterCatalog() { this(ROSTER); }
	public RosterCatalog(String rosterId) {
		if (!supports(rosterId)) throw new IllegalArgumentException("Unsupported roster: " + rosterId);
		this.rosterId = rosterId;
		name = "orc".equals(rosterId) ? "Orc" : "Human";
		league = "orc".equals(rosterId) ? "Badlands Brawl" : "Old World Classic";
		specialRule = "orc".equals(rosterId) ? "Brawlin' Brutes, Team Captain" : "Team Captain";
		Map<String, SkillOption> skillData = new LinkedHashMap<>();
		for (SkillDefinitions.Definition definition : SkillDefinitions.all().values()) {
			skillData.put(definition.id, new SkillOption(definition.id, definition.name, definition.category,
				definition.category != SkillCategory.TRAIT, definition.elite));
		}
		skills = Collections.unmodifiableMap(skillData);
		Map<String, Position> data = new LinkedHashMap<>();
		if ("human".equals(rosterId)) {
		addPosition(data, new Position("lineman", "Human Lineman", 16, 50000, 6, 3, 3, 4, 9, "Lineman", "Human", "G", "ADS"));
		addPosition(data, new Position("halfling", "Halfling Hopeful", 3, 30000, 5, 2, 3, 4, 7, "Lineman", "Halfling", "A", "DGS", "dodge", "right-stuff", "stunty"));
		addPosition(data, new Position("catcher", "Human Catcher", 2, 75000, 8, 3, 3, 4, 8, "Catcher", "Human", "AG", "DPS", "catch", "dodge"));
		addPosition(data, new Position("thrower", "Human Thrower", 2, 75000, 6, 3, 3, 3, 9, "Thrower", "Human", "GP", "ADS", "pass", "sure-hands"));
		addPosition(data, new Position("blitzer", "Human Blitzer", 2, 85000, 7, 3, 3, 4, 9, "Blitzer", "Human", "GS", "AD", "block", "tackle"));
		addPosition(data, new Position("ogre", "Ogre", 1, 140000, 5, 5, 4, 5, 10, "Big Guy", "Ogre", "S", "AG", "bone-head", "loner", "mighty-blow", "thick-skull", "throw-team-mate"));
		} else {
		addPosition(data, new Position("orc-lineman", "Orc Lineman", 16, 50000, 5, 3, 3, 4, 10, "Lineman", "Orc", "GS", "AD"));
		addPosition(data, new Position("goblin-lineman", "Goblin Lineman", 4, 40000, 6, 2, 3, 4, 8, "Lineman", "Goblin", "AD", "GPS", "dodge", "right-stuff", "stunty"));
		addPosition(data, new Position("orc-thrower", "Orc Thrower", 2, 75000, 6, 3, 3, 3, 9, "Thrower", "Orc", "GP", "ASD", "pass", "sure-hands"));
		addPosition(data, new Position("orc-blitzer", "Orc Blitzer", 2, 85000, 6, 3, 3, 4, 10, "Blitzer", "Orc", "GS", "AD", "block", "break-tackle"));
		addPosition(data, new Position("big-un-blocker", "Big Un Blocker", 2, 95000, 5, 4, 4, 6, 10, "Blocker", "Orc", "GS", "AD", "mighty-blow", "taunt", "thick-skull", "unsteady"));
		addPosition(data, new Position("troll", "Troll", 1, 115000, 4, 5, 5, 5, 10, "Big Guy", "Troll", "S", "AGP", 4, "always-hungry", "loner", "mighty-blow", "projectile-vomit", "really-stupid", "regeneration", "throw-team-mate"));
		}
		positions = Collections.unmodifiableMap(data);
		Map<String, Resource> resourceData = new LinkedHashMap<>();
		resourceData.put("rerolls", new Resource("Team re-rolls", "orc".equals(rosterId) ? 60000 : 50000, 8));
		resourceData.put("assistantCoaches", new Resource("Assistant coaches", 10000, 6));
		resourceData.put("cheerleaders", new Resource("Cheerleaders", 10000, 6));
		resourceData.put("apothecary", new Resource("Apothecary", 50000, 1));
		// Matched/exhibition starts at zero; drafting permits purchases up to three.
		resourceData.put("dedicatedFans", new Resource("Dedicated fans", 5000, 3));
		resources = Collections.unmodifiableMap(resourceData);
	}

	@Override public Competition exhibition() {
		return new Competition(key(), PRESET, BUDGET, SKILL_POINTS, List.of(ROSTER, "orc"));
	}

	@Override public void validate(Competition competition, int playersOnField) {
		competition.requireWithin(exhibition());
		if (playersOnField != MIN_PLAYERS) throw new IllegalArgumentException("Unsupported field limit");
	}

	@Override public MatchTeam<TeamFormations.FormationSet> freeze(String id, int revision, String owner,
		TeamDraft draft, int total, int skillPoints, int budget) {
		RosterCatalog roster = forRoster(draft.rosterId);
		return new MatchTeam<>(id, revision, owner, draft.ruleset, draft.catalogVersion, draft.rosterId,
			draft.presetId, draft.catalogVersion, draft.captainId, draft.teamName, total, budget, skillPoints,
			freezePlayers(draft, roster), draft.resources, new FrozenCatalogJson().encode(roster, budget), null, draft.effectiveColors(),
			draft.formations != null || draft.draftVersion == TeamDraft.FORMAT_VERSION ? draft.effectiveFormations() : null);
	}

	private List<Player> freezePlayers(TeamDraft draft, RosterCatalog catalog) {
		List<Player> players = new ArrayList<>();
		for (TeamDraft.Player choice : draft.players) {
			RosterCatalog.Position position = catalog.getPositions().get(choice.positionId);
			if (position == null) throw new IllegalArgumentException("Unresolved position");
			Map<String, Integer> parameters = new LinkedHashMap<>();
			for (String skill : position.baseSkills) parameters.put(skill, position.skillValue(skill));
			players.add(new Player(choice.id, choice.slot, choice.jerseyNumber, choice.playerName, choice.positionId, choice.skillIds, position.baseSkills,
				position.name, position.role, position.race, position.primary, position.secondary, position.maximum,
				position.cost, position.ma, position.st, position.ag, position.pa, position.av, parameters));
		}
		return players;
	}

	/** Check against the sealed skill factory once, before accepting requests. */
	public void verifySkills(SkillFactory factory) {
		for (SkillDefinitions.Definition definition : SkillDefinitions.all().values()) {
			Skill skill = factory.forName(definition.name);
			if (skill == null || !skill.getName().equals(definition.name) || skill.getCategory() != definition.category)
				throw new IllegalStateException("BB2025 catalog skill mapping is unavailable: " + definition.id);
		}
	}

	private void addPosition(Map<String, Position> data, Position position) {
		for (String skill : position.baseSkills) {
			if (!skills.containsKey(skill)) throw new IllegalStateException("Unresolved base skill: " + skill);
		}
		data.put(position.id, position);
	}

	public Map<String, Position> getPositions() { return positions; }
	public Map<String, SkillOption> getSkills() { return skills; }
	public Map<String, Resource> getResources() { return resources; }
	@Override public TeamCatalogs.Key key() { return KEY; }
	@Override public Class<TeamDraft> draftType() { return TeamDraft.class; }
	@Override public TeamDraftJson codec() { return codec; }
	@Override public TeamValidator<TeamDraft> validator() { return new TeamValidation(this); }
	@Override public TeamDraft retainOmittedChoices(TeamDraft draft, TeamDraft previous) {
		return draft.draftVersion == TeamDraft.FORMAT_VERSION && draft.formations == null
			? draft.withFormations(previous.effectiveFormations()) : draft;
	}
	@Override public TeamDraft withDefaults(TeamDraft draft) {
		return draft.draftVersion == TeamDraft.FORMAT_VERSION ? draft.withEffectiveColors() : draft;
	}
	@Override public JsonObject catalogFacts() { return new FrozenCatalogJson().facts(this); }
	@Override public String frozenCatalog() { return new FrozenCatalogJson().encode(this, BUDGET); }

	@Override public String getRosterId() { return rosterId; }
	public String getName() { return name; }
	public String getLeague() { return league; }
	public String getSpecialRule() { return specialRule; }
	@Override public RosterCatalog forRoster(String id) {
		if (rosterId.equals(id)) return this;
		var roster = new RosterCatalog(id);
		if (!key().equals(roster.key())) throw new IllegalArgumentException("Roster catalog mismatch");
		return roster;
	}
	public static boolean supports(String id) { return "human".equals(id) || "orc".equals(id); }

	public static final class Position {
		public final String id, name, role, race, primary, secondary;
		public final int maximum, cost, ma, st, ag, pa, av;
		public final List<String> baseSkills;
		private final int lonerValue;

		private Position(String id, String name, int maximum, int cost, int ma, int st, int ag, int pa,
			int av, String role, String race, String primary, String secondary, String... baseSkills) {
			this(id, name, maximum, cost, ma, st, ag, pa, av, role, race, primary, secondary, 3, baseSkills);
		}
		private Position(String id, String name, int maximum, int cost, int ma, int st, int ag, int pa,
			int av, String role, String race, String primary, String secondary, int lonerValue, String... baseSkills) {
			this.id = id; this.name = name; this.maximum = maximum; this.cost = cost;
			this.ma = ma; this.st = st; this.ag = ag; this.pa = pa; this.av = av;
			this.role = role; this.race = race; this.primary = primary; this.secondary = secondary;
			this.lonerValue = lonerValue;
			this.baseSkills = Collections.unmodifiableList(Arrays.asList(baseSkills.clone()));
		}

		public boolean canCaptain() { return !"Big Guy".equals(role); }
		/** Explicit source parameter, not the engine's default Loner (4+). */
		public int skillValue(String id) { return "loner".equals(id) ? lonerValue : "mighty-blow".equals(id) ? 1 : 0; }
	}

	public static final class SkillOption {
		public final String id, name, category;
		public final boolean selectable, elite;

		private SkillOption(String id, String name, SkillCategory category, boolean selectable, boolean elite) {
			this.id = id; this.name = name; this.selectable = selectable; this.elite = elite;
			this.category = category == SkillCategory.TRAIT ? "T" : category.name().substring(0, 1);
		}
	}

	public static final class Resource {
		public final String name;
		public final int cost, maximum;
		private Resource(String name, int cost, int maximum) { this.name = name; this.cost = cost; this.maximum = maximum; }
	}
}
