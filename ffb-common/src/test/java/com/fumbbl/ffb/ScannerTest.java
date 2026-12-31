package com.fumbbl.ffb;

import com.fumbbl.ffb.engine.NativeBindings;
import com.fumbbl.ffb.engine.NativeBindings.Contract;
import com.fumbbl.ffb.engine.NativeBindings.Entry;
import com.fumbbl.ffb.engine.NativeBindings.Key;
import com.fumbbl.ffb.engine.NativeBindings.Kind;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.util.Scanner;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ScannerTest {
    private final Key key = new Key(DomainImplementation.class, "domain");
    private final Entry generic = new Entry(key, GenericImplementation.class, Kind.DEFAULT);
    private final Entry edition = new Entry(key, CurrentImplementation.class, Kind.OVERRIDE);
    private final Contract contract = new Contract(Set.of(key), Set.of(key), Set.of(key), Set.of());

    @Test
    void explicitlyPermittedOverrideWinsInEitherOrderWithoutChangingTheNextGame() {
        assertEquals(CurrentImplementation.class, selected(List.of(generic, edition)));
        assertEquals(CurrentImplementation.class, selected(List.of(edition, generic)));
        assertEquals(GenericImplementation.class, selected(List.of(generic)));
    }

    private Class<?> selected(List<Entry> entries) {
        var game = new Game(null, new FactoryManager(new NativeBindings(contract, entries)));
        var implementations = new Scanner<>(DomainImplementation.class).getInstancesImplementing(game.getOptions());
        assertEquals(1, implementations.size());
        return implementations.iterator().next().getClass();
    }

    @Test
    void rejectsMissingDuplicateInvalidDefaultAndUndeclaredOverrideBeforeUse() {
        assertThrows(FantasyFootballException.class, () -> new NativeBindings(contract, List.of(edition)));
        assertThrows(FantasyFootballException.class, () -> new NativeBindings(contract, List.of(generic, generic)));
        assertThrows(FantasyFootballException.class, () -> new NativeBindings(contract, List.of(generic, edition, edition)));
        var required = new Contract(Set.of(key), Set.of(), Set.of(), Set.of());
        assertThrows(FantasyFootballException.class, () -> new NativeBindings(required, List.of(generic)));
        var fixed = new Contract(Set.of(key), Set.of(key), Set.of(), Set.of());
        assertThrows(FantasyFootballException.class, () -> new NativeBindings(fixed, List.of(edition, generic)));
        assertThrows(IllegalArgumentException.class, () -> new Contract(Set.of(key), Set.of(), Set.of(key), Set.of()));
    }

    public interface DomainImplementation extends IKeyedItem {
        default String getKey() { return "domain"; }
    }

    @RulesCollection(RulesCollection.Rules.COMMON)
    public static class GenericImplementation implements DomainImplementation { }

    @RulesCollection(RulesCollection.Rules.BB2025)
    public static class CurrentImplementation implements DomainImplementation { }
}
