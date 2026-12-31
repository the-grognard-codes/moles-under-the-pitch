package com.fumbbl.ffb.server.startup;

import com.fumbbl.ffb.FactoryManager;
import com.fumbbl.ffb.FactoryType.Factory;
import com.fumbbl.ffb.engine.NativeBindings;
import com.fumbbl.ffb.engine.PlaySettings;
import com.fumbbl.ffb.engine.PlaySettings.Flag;
import com.fumbbl.ffb.engine.RulesSelection;
import com.fumbbl.ffb.factory.INamedObjectFactory;
import com.fumbbl.ffb.option.GameOptionId;
import com.fumbbl.ffb.server.FantasyFootballServer;
import com.fumbbl.ffb.server.engine.RulesSession;
import com.fumbbl.ffb.server.match.MatchPresentation;
import com.fumbbl.ffb.server.match.MatchRulesResolver;
import com.fumbbl.ffb.server.match.MatchRulesResolver.Definition;
import com.fumbbl.ffb.server.match.MatchRulesResolver.FrozenSelection;
import com.fumbbl.ffb.server.match.NativeRollPresentation;
import com.fumbbl.ffb.server.match.bb2025.MatchSplashRules;
import com.fumbbl.ffb.server.match.bb2025.SkillMarkerProjection;
import com.fumbbl.ffb.server.team.TeamCatalogs;
import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;
import com.fumbbl.ffb.server.team.bb2025.TeamDraft;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Composition root. The server retains bound services, never a mutable registry. */
public final class EngineStartup {
    private final Bb2025Inventory inventory = new Bb2025Inventory();
    private final RulesSelection standard = new RulesSelection(RosterCatalog.RULESET, 1, "standard", 1);
    private final TeamCatalogs.Key current = new TeamCatalogs.Key(standard.ruleset(), RosterCatalog.VERSION);
    private final Definition definition = new Definition(standard, new PlaySettings(26, 15, 11, 3, 2, 8, List.of(
        new Flag(GameOptionId.USE_PREDEFINED_INDUCEMENTS, true),
        new Flag(GameOptionId.INDUCEMENT_PRAYERS_AVAILABLE_FOR_UNDERDOG, false),
        new Flag(GameOptionId.OVERTIME, false),
        new Flag(GameOptionId.ASK_FOR_KICK_AFTER_ROLL, true))));

    public record Services(FactoryManager factories, Map<Factory, INamedObjectFactory<?>> application,
                           MatchRulesResolver resolver, MatchPresentation presentation,
                           TeamCatalogs<TeamDraft, RosterCatalog> catalogs) { }

    public Services production(FantasyFootballServer server) {
        return seal(server, inventory.entries(), List.of(definition));
    }

    Definition standardDefinition() {
        return definition;
    }

    Services seal(FantasyFootballServer server, List<NativeBindings.Entry> entries, List<Definition> definitions) {
        var bindings = new NativeBindings(inventory.contract(), entries);
        StartupRegistry.checkRegistrations("production implementation", Set.copyOf(inventory.entries()), Set.copyOf(entries));
        var supported = new ArrayList<StartupRegistry.Supported>();
        supported.add(new StartupRegistry.Supported(frozen(RosterCatalog.VERSION, RosterCatalog.PRESET), standard));
        // Historical frozen teams already contain the catalog facts. No new draft may use these versions.
        for (String version : List.of(RosterCatalog.HUMAN_SKILLS_VERSION, RosterCatalog.PREVIOUS_VERSION, RosterCatalog.LEGACY_VERSION))
            supported.add(new StartupRegistry.Supported(frozen(version, "human-exhibition-1150"), standard));
        var registry = new StartupRegistry(Set.of(definition), Set.of(current), supported);
        definitions.forEach(registry::define);
        registry.sessions(standard, (selection, settings) -> new RulesSession(selection, settings, new FactoryManager(bindings)));
        registry.presenters(standard, new MatchPresentation.Providers(new MatchSplashRules(),
            SkillMarkerProjection::new, NativeRollPresentation::new));
        registry.catalog(current, new RosterCatalog());
        return registry.seal(server, standard, current);
    }

    private FrozenSelection frozen(String version, String preset) {
        return new FrozenSelection(standard.ruleset(), version, preset, version);
    }
}
