package com.fumbbl.ffb.server.startup;

import com.fumbbl.ffb.FactoryManager;
import com.fumbbl.ffb.FantasyFootballException;
import com.fumbbl.ffb.engine.NativeBindings.Entry;
import com.fumbbl.ffb.engine.NativeBindings.Key;
import com.fumbbl.ffb.engine.NativeBindings.Kind;
import com.fumbbl.ffb.engine.NativeBindings;
import com.fumbbl.ffb.engine.RulesSelection;
import com.fumbbl.ffb.server.DebugLog;
import com.fumbbl.ffb.server.FantasyFootballServer;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.engine.RulesSession;
import com.fumbbl.ffb.server.engine.bb2025.Bb2025Decisions;
import com.fumbbl.ffb.server.engine.bb2025.Bb2025Phases;
import com.fumbbl.ffb.server.match.InjuryPresentation;
import com.fumbbl.ffb.server.match.MatchPresentation;
import com.fumbbl.ffb.server.match.MatchRulesResolver.Definition;
import com.fumbbl.ffb.server.match.MatchRulesResolver.FrozenSelection;
import com.fumbbl.ffb.server.match.NativeRollPresentation;
import com.fumbbl.ffb.server.match.bb2025.MatchSplashRules;
import com.fumbbl.ffb.server.match.bb2025.SkillMarkerProjection;
import com.fumbbl.ffb.server.step.IStep;
import com.fumbbl.ffb.server.step.StepId;
import com.fumbbl.ffb.server.team.TeamCatalogs;
import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StartupRegistryTest {
    private final FantasyFootballServer server = mock(FantasyFootballServer.class);
    private final EngineStartup startup = new EngineStartup();
    private final Bb2025Inventory inventory = new Bb2025Inventory();
    private final Definition definition = startup.standardDefinition();
    private final RulesSelection standard = definition.selection();
    private final TeamCatalogs.Key current = new TeamCatalogs.Key(RosterCatalog.RULESET, RosterCatalog.VERSION);
    private final FrozenSelection frozen = new FrozenSelection(current.ruleset(), current.version(),
        RosterCatalog.PRESET, current.version());
    private final MatchPresentation.Providers providers = new MatchPresentation.Providers(
        new MatchSplashRules(), SkillMarkerProjection::new, NativeRollPresentation::new);

    @Test
    void realNativeOpeningAndProvidersAreIndependentOfOrder() {
        compareDispatch(false);
        compareDispatch(true);
    }

    private void compareDispatch(boolean reversed) {
        when(server.getDebugLog()).thenReturn(mock(DebugLog.class));
        var entries = reversed ? inventory.entries().reversed() : inventory.entries();
        var bindings = new NativeBindings(inventory.contract(), entries);
        RulesSession.Factory factory = (id, settings) -> new RulesSession(id, settings, new FactoryManager(bindings),
            state -> new Bb2025Decisions(state, new InjuryPresentation()), Bb2025Phases::new);
        var registry = new StartupRegistry(Set.of(definition), Set.of(current), List.of(new StartupRegistry.Supported(frozen, standard)));
        List<Runnable> registrations = List.of(() -> registry.define(definition), () -> registry.sessions(standard, factory),
            () -> registry.catalog(current, new RosterCatalog()), () -> registry.presenters(standard, providers));
        (reversed ? registrations.reversed() : registrations).forEach(Runnable::run);
        var services = registry.seal(server, standard, current);
        assertThrows(IllegalStateException.class, () -> registry.define(definition));
        assertThrows(IllegalStateException.class, () -> registry.seal(server, standard, current));
        assertTrue(services.catalogs().available(current.ruleset(), current.version()));
        assertFalse(services.catalogs().available("test", current.version()));
        assertFalse(services.catalogs().available(current.ruleset(), "unknown"));
        assertEquals(providers, services.presentation().bind(standard));
        assertThrows(IllegalArgumentException.class,
            () -> services.presentation().bind(new RulesSelection(standard.ruleset(), 2, standard.mode(), 1)));
        var session = factory.open(standard, definition.settings());
        var state = initialize(session);
        session.pushOpening(state);
        assertEquals(List.of(StepId.INIT_START_GAME, StepId.SPECTATORS, StepId.WEATHER,
            StepId.PETTY_CASH, StepId.BUY_INDUCEMENTS),
            Arrays.stream(state.getStepStack().toArray()).map(IStep::getId).toList());
    }

    private GameState initialize(RulesSession session) {
        var state = new GameState(server, session.factories());
        session.initialize(state, null);
        return state;
    }

    @Test
    void productionRejectsMissingDuplicateUnexpectedDefaultForbiddenOverrideAndTestDefinitions() {
        var entries = new ArrayList<>(inventory.entries());
        var opening = entries.stream().filter(item -> item.key().equals(new Key(IStep.class, "initStartGame")))
            .findFirst().orElseThrow();
        entries.remove(opening);
        assertThrows(FantasyFootballException.class, () -> startup.seal(server, entries, List.of(definition)));
        entries.add(new Entry(opening.key(), opening.implementation(), Kind.DEFAULT));
        assertThrows(FantasyFootballException.class, () -> startup.seal(server, entries, List.of(definition)));
        entries.removeLast();
        entries.add(opening);
        entries.add(opening);
        assertThrows(FantasyFootballException.class, () -> startup.seal(server, entries, List.of(definition)));
        entries.removeLast();
        entries.add(new Entry(opening.key(), opening.implementation(), Kind.OVERRIDE));
        assertThrows(FantasyFootballException.class, () -> startup.seal(server, entries, List.of(definition)));
        var test = new Definition(new RulesSelection("test", 1, "standard", 1), definition.settings());
        assertThrows(IllegalArgumentException.class, () -> startup.seal(server, inventory.entries(), List.of(test)));
        assertThrows(IllegalArgumentException.class,
            () -> startup.seal(server, inventory.entries(), List.of(definition, definition)));
    }

    @Test
    void rejectsMissingProviderWrongVersionAndAmbiguousFrozenIdentity() {
        var registry = new StartupRegistry(Set.of(definition), Set.of(current), List.of(new StartupRegistry.Supported(frozen, standard)));
        var missingDefinition = assertThrows(IllegalArgumentException.class, () -> registry.seal(server, standard, current));
        assertTrue(missingDefinition.getMessage().contains("definition"));
        assertTrue(missingDefinition.getMessage().contains(standard.toString()));
        registry.define(definition);
        registry.catalog(current, new RosterCatalog());
        var missingFactory = assertThrows(IllegalArgumentException.class, () -> registry.seal(server, standard, current));
        assertTrue(missingFactory.getMessage().contains("session factory"));
        assertTrue(missingFactory.getMessage().contains(standard.toString()));
        registry.sessions(standard, (key, settings) -> new RulesSession(key, settings, new StartupFixture().factories(),
            state -> new Bb2025Decisions(state, new InjuryPresentation()), Bb2025Phases::new));
        var missing = assertThrows(IllegalArgumentException.class, () -> registry.seal(server, standard, current));
        assertTrue(missing.getMessage().contains("presenter"));
        assertTrue(missing.getMessage().contains("Missing [" + standard + "]"));
        var other = new RulesSelection(standard.ruleset(), 2, standard.mode(), 1);
        assertThrows(IllegalArgumentException.class, () -> new StartupRegistry(Set.of(definition), Set.of(current),
            List.of(new StartupRegistry.Supported(frozen, standard), new StartupRegistry.Supported(frozen, other))));
        registry.presenters(other, providers);
        var mismatch = assertThrows(IllegalArgumentException.class, () -> registry.seal(server, standard, current));
        assertTrue(mismatch.getMessage().contains("Missing [" + standard + "]"));
        assertTrue(mismatch.getMessage().contains("unexpected [" + other + "]"));
        assertThrows(IllegalArgumentException.class, () -> registry.presenters(other, providers));
        assertThrows(IllegalArgumentException.class, () -> registry.catalog(current, new RosterCatalog()));
        assertThrows(IllegalArgumentException.class,
            () -> startup.seal(server, inventory.entries(), List.of(new Definition(other, definition.settings()))));
    }

    @Test
    void identifiesMissingFrozenSelectionAndCatalogBeforeOpeningASession() {
        var unsupported = new StartupRegistry(Set.of(definition), Set.of(current), List.of());
        var noCatalog = new StartupRegistry(Set.of(definition), Set.of(current),
            List.of(new StartupRegistry.Supported(frozen, standard)));
        for (var registry : List.of(unsupported, noCatalog)) {
            registry.define(definition);
            registry.sessions(standard, mock(RulesSession.Factory.class));
            registry.presenters(standard, providers);
        }
        unsupported.catalog(current, new RosterCatalog());
        var selection = assertThrows(IllegalArgumentException.class, () -> unsupported.seal(server, standard, current));
        assertTrue(selection.getMessage().contains("frozen selection"));
        assertTrue(selection.getMessage().contains(standard.toString()));
        var catalog = assertThrows(IllegalArgumentException.class, () -> noCatalog.seal(server, standard, current));
        assertTrue(catalog.getMessage().contains("catalog"));
        assertTrue(catalog.getMessage().contains(current.toString()));
    }

    @Test
    void rejectsRetiredDraftCatalogWrongPresetAndMismatchedSessionBeforePublishing() {
        var wrong = new FrozenSelection(current.ruleset(), current.version(), "unknown", current.version());
        for (var identity : List.of(wrong, frozen)) {
            var registry = new StartupRegistry(Set.of(definition), Set.of(current),
                List.of(new StartupRegistry.Supported(identity, standard)));
            registry.define(definition);
            registry.presenters(standard, providers);
            var retired = new TeamCatalogs.Key(current.ruleset(), RosterCatalog.PREVIOUS_VERSION);
            assertThrows(IllegalArgumentException.class, () -> registry.catalog(retired, new RosterCatalog()));
            registry.catalog(current, new RosterCatalog());
            var version = identity.equals(wrong) ? standard : new RulesSelection(standard.ruleset(), 2, standard.mode(), 1);
            registry.sessions(standard, (key, settings) -> new RulesSession(version, settings, new StartupFixture().factories(),
            state -> new Bb2025Decisions(state, new InjuryPresentation()), Bb2025Phases::new));
            assertThrows(IllegalArgumentException.class, () -> registry.seal(server, standard, current));
        }
    }

    @Test
    void aTestImplementationCannotReplaceProductionOrLeakIntoTheNextGame() {
        var entries = new ArrayList<>(inventory.entries());
        var handOver = new Key(IStep.class, "handOver");
        entries.removeIf(item -> item.key().equals(handOver));
        entries.add(new Entry(handOver, com.fumbbl.ffb.server.step.action.pass.StepHandOver.class, Kind.DEFAULT));
        var rejected = assertThrows(IllegalArgumentException.class, () -> startup.seal(server, entries, List.of(definition)));
        assertTrue(rejected.getMessage().contains(handOver.toString()));
        assertTrue(rejected.getMessage().contains(com.fumbbl.ffb.server.step.action.pass.StepHandOver.class.getName()));
        assertTrue(rejected.getMessage().contains(com.fumbbl.ffb.server.step.bb2025.pass.StepHandOver.class.getName()));
        var test = new RulesSession(new RulesSelection("BB2025", 1, "test", 1), definition.settings(),
            new FactoryManager(new NativeBindings(inventory.contract(), entries)),
            state -> new Bb2025Decisions(state, new InjuryPresentation()), Bb2025Phases::new);
        var alternate = initialize(test);
        var production = startup.production(server);
        var next = initialize(new RulesSession(standard, definition.settings(), production.factories(),
            state -> new Bb2025Decisions(state, new InjuryPresentation()), Bb2025Phases::new));
        assertEquals(com.fumbbl.ffb.server.step.bb2025.pass.StepHandOver.class,
            next.getStepFactory().forStepId(StepId.HAND_OVER).getClass());
        assertEquals(com.fumbbl.ffb.server.step.action.pass.StepHandOver.class,
            alternate.getStepFactory().forStepId(StepId.HAND_OVER).getClass());
        assertNotSame(next.getGame().getRules().getSkillFactory().forName("Dodge"),
            alternate.getGame().getRules().getSkillFactory().forName("Dodge"));
    }
}
