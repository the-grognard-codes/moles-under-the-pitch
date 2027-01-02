package com.fumbbl.ffb.server.startup;

import com.fumbbl.ffb.FactoryManager;
import com.fumbbl.ffb.FactoryType.Factory;
import com.fumbbl.ffb.engine.NativeBindings;
import com.fumbbl.ffb.engine.RulesSelection;
import com.fumbbl.ffb.factory.INamedObjectFactory;
import com.fumbbl.ffb.server.FantasyFootballServer;
import com.fumbbl.ffb.server.engine.RulesSession;
import com.fumbbl.ffb.server.engine.bb2025.Bb2025Decisions;
import com.fumbbl.ffb.server.engine.bb2025.Bb2025Phases;
import com.fumbbl.ffb.server.match.InjuryPresentation;
import com.fumbbl.ffb.server.match.MatchPresentation;
import com.fumbbl.ffb.server.match.MatchRulesResolver.Definition;
import com.fumbbl.ffb.server.match.MatchRulesResolver.FrozenSelection;
import com.fumbbl.ffb.server.match.MatchRulesResolver;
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
    private final Definition definition = Definition.exhibitionV1(RosterCatalog.RULESET);
    private final RulesSelection standard = definition.selection();
    private final TeamCatalogs.Key current = new TeamCatalogs.Key(standard.ruleset(), RosterCatalog.VERSION);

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
        registry.sessions(standard, (selection, settings) -> new RulesSession(selection, settings, new FactoryManager(bindings),
            state -> new Bb2025Decisions(state, new InjuryPresentation()), Bb2025Phases::new));
        registry.presenters(standard, new MatchPresentation.Providers(new MatchSplashRules(),
            SkillMarkerProjection::new, NativeRollPresentation::new));
        registry.catalog(current, new RosterCatalog());
        return registry.seal(server, standard, current);
    }

    private FrozenSelection frozen(String version, String preset) {
        return new FrozenSelection(standard.ruleset(), version, preset, version);
    }
}
