package com.fumbbl.ffb.server.startup;

import com.fumbbl.ffb.engine.RulesSelection;
import com.fumbbl.ffb.server.FantasyFootballServer;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.engine.RulesSession;
import com.fumbbl.ffb.server.match.MatchPresentation;
import com.fumbbl.ffb.server.match.MatchRulesResolver;
import com.fumbbl.ffb.server.match.MatchRulesResolver.Definition;
import com.fumbbl.ffb.server.match.MatchRulesResolver.FrozenSelection;
import com.fumbbl.ffb.server.team.Competition;
import com.fumbbl.ffb.server.team.TeamCatalogs;
import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;
import com.fumbbl.ffb.server.team.bb2025.TeamDraftJson;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Startup only. Validate the whole selection before publishing any of its read-only views. */
final class StartupRegistry {
    private final Set<Definition> supported;
    private final Set<TeamCatalogs.Key> requiredCatalogs;
    private final Map<RulesSelection, Definition> definitions = new HashMap<>();
    private final Map<RulesSelection, RulesSession.Factory> sessions = new HashMap<>();
    private final Map<RulesSelection, MatchPresentation.Providers> presenters = new HashMap<>();
    private final Map<FrozenSelection, RulesSelection> selections = new HashMap<>();
    private final Map<TeamCatalogs.Key, RosterCatalog> catalogs = new HashMap<>();
    private boolean sealed;

    record Supported(FrozenSelection frozen, RulesSelection selection) { }

    StartupRegistry(Set<Definition> supported, Set<TeamCatalogs.Key> requiredCatalogs,
                    List<Supported> combinations) {
        for (var combination : combinations) add(selections, combination.frozen(), combination.selection());
        this.supported = Set.copyOf(supported);
        this.requiredCatalogs = Set.copyOf(requiredCatalogs);
    }

    void define(Definition definition) {
        if (!supported.contains(definition)) throw new IllegalArgumentException("Unsupported definition " + definition);
        add(definitions, definition.selection(), definition);
    }

    void sessions(RulesSelection key, RulesSession.Factory factory) { add(sessions, key, factory); }
    void presenters(RulesSelection key, MatchPresentation.Providers providers) { add(presenters, key, providers); }
    void catalog(TeamCatalogs.Key key, RosterCatalog catalog) {
        if (!key.equals(catalog.key()))
            throw new IllegalArgumentException("Wrong catalog identity " + key);
        add(catalogs, key, catalog);
    }

    private <K, V> void add(Map<K, V> map, K key, V value) {
        if (sealed) throw new IllegalStateException("Registry already sealed");
        if (map.putIfAbsent(Objects.requireNonNull(key), Objects.requireNonNull(value)) != null)
            throw new IllegalArgumentException("Duplicate registration " + key);
    }

    static <T> void checkRegistrations(String family, Set<T> required, Set<T> registered) {
        if (required.equals(registered)) return;
        var missing = required.stream().filter(key -> !registered.contains(key)).toList();
        var unexpected = registered.stream().filter(key -> !required.contains(key)).toList();
        throw new IllegalArgumentException("Invalid " + family + " registrations. Missing " + missing
            + ", unexpected " + unexpected);
    }

    EngineStartup.Services seal(FantasyFootballServer server, RulesSelection standard, TeamCatalogs.Key current) {
        if (sealed) throw new IllegalStateException("Registry already sealed");
        var keys = definitions.keySet();
        checkRegistrations("definition", supported, Set.copyOf(definitions.values()));
        if (!keys.contains(standard)) throw new IllegalArgumentException("Missing standard definition " + standard);
        checkRegistrations("session factory", keys, sessions.keySet());
        checkRegistrations("presenter", keys, presenters.keySet());
        checkRegistrations("frozen selection", keys, Set.copyOf(selections.values()));
        checkRegistrations("catalog", requiredCatalogs, catalogs.keySet());
        if (!catalogs.containsKey(current)) throw new IllegalArgumentException("Missing current catalog " + current);
        if (!standard.ruleset().equals(current.ruleset()))
            throw new IllegalArgumentException("Ruleset mismatch between " + standard + " and catalog " + current);

        Map<FrozenSelection, Definition> resolved = new HashMap<>();
        selections.forEach((frozen, selection) -> {
            if (!selection.ruleset().equals(frozen.ruleset()) || !frozen.catalogVersion().equals(frozen.presetVersion()))
                throw new IllegalArgumentException("Unsupported frozen registration " + frozen);
            resolved.put(frozen, definitions.get(selection));
        });
        Map<FrozenSelection, Competition> limits = new HashMap<>();
        for (var catalog : catalogs.values()) {
            var exhibition = catalog.exhibition();
            var key = catalog.key();
            var frozen = new FrozenSelection(key.ruleset(), key.version(), exhibition.preset(), key.version());
            if (!resolved.containsKey(frozen)) throw new IllegalArgumentException("Unbound catalog " + key);
            catalog.validate(exhibition, resolved.get(frozen).settings().players());
            limits.put(frozen, exhibition);
        }
        var resolver = new MatchRulesResolver(new RulesLookup(Map.copyOf(resolved), Map.copyOf(sessions), Map.copyOf(limits)));
        var presentation = new MatchPresentation(Map.copyOf(presenters)::get);
        var teams = new TeamCatalogs<>(Map.copyOf(catalogs)::get, current, new TeamDraftJson());
        var manager = sessions.get(standard).open(standard, definitions.get(standard).settings()).factories();
        var application = manager.applicationFactories();
        application.values().forEach(factory -> factory.initialize(null));

        // Instantiate each family (including Step constructors) without advancing the executor or drawing dice.
        for (var definition : supported) {
            var selection = definition.selection();
            var session = sessions.get(selection).open(selection, definition.settings());
            if (!selection.equals(session.selection()) || !definition.settings().equals(session.settings()))
                throw new IllegalArgumentException("Wrong session factory " + selection);
            var state = new GameState(server, session.factories());
            session.initialize(state, null);
            var skills = state.getGame().getRules().getSkillFactory();
            catalogs.forEach((key, catalog) -> {
                if (selection.ruleset().equals(key.ruleset())) catalog.verifySkills(skills);
            });
            var providers = presentation.bind(selection);
            Objects.requireNonNull(providers.markers().apply(skills));
            Objects.requireNonNull(providers.rolls().apply(state));
            Objects.requireNonNull(providers.splash().replayCatalogue());
        }
        sealed = true;
        return new EngineStartup.Services(manager, application, resolver, presentation, teams);
    }

    private record RulesLookup(Map<FrozenSelection, Definition> definitions,
                               Map<RulesSelection, RulesSession.Factory> factories,
                               Map<FrozenSelection, Competition> limits) implements MatchRulesResolver.Lookup {
        @Override public Competition limits(FrozenSelection frozen) { return limits.get(frozen); }
        @Override public Definition definition(FrozenSelection frozen) { return definitions.get(frozen); }
        @Override public RulesSession.Factory factory(RulesSelection selection) { return factories.get(selection); }
    }
}
