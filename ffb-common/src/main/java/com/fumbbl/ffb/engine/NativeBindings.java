package com.fumbbl.ffb.engine;

import com.fumbbl.ffb.FantasyFootballException;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/** A single definition's immutable constructor choices. Instances belong to the consuming game. */
public final class NativeBindings {
    public record Key(Class<?> family, String name) {
        public Key {
            Objects.requireNonNull(family);
            if (name == null || name.isBlank()) throw new IllegalArgumentException("Empty native key");
        }
    }

    public enum Kind { REQUIRED, DEFAULT, OVERRIDE }

    public record Entry(Key key, Class<?> implementation, Kind kind) {
        public Entry {
            Objects.requireNonNull(kind);
            implementation.asSubclass(key.family());
        }
    }

    public record Contract(Set<Key> required, Set<Key> defaults, Set<Key> overridable, Set<Class<?>> emptyFamilies) {
        public Contract {
            required = Set.copyOf(required);
            defaults = Set.copyOf(defaults);
            overridable = Set.copyOf(overridable);
            emptyFamilies = Set.copyOf(emptyFamilies);
            if (required.isEmpty() || !required.containsAll(defaults) || !defaults.containsAll(overridable)
                || required.stream().map(Key::family).anyMatch(emptyFamilies::contains)) {
                throw new IllegalArgumentException("Invalid native binding contract");
            }
        }
    }

    private final Map<Class<?>, Map<String, Class<?>>> families;

    public NativeBindings(Contract contract, Collection<Entry> registrations) {
        Map<Key, Class<?>> base = new HashMap<>();
        Map<Key, Class<?>> overrides = new HashMap<>();
        for (Entry entry : registrations) {
            Key key = entry.key();
            boolean override = entry.kind() == Kind.OVERRIDE;
            if (override ? !contract.overridable().contains(key)
                : !contract.required().contains(key) || contract.defaults().contains(key) != (entry.kind() == Kind.DEFAULT)) {
                throw new FantasyFootballException("Undeclared " + entry.kind() + " for " + key);
            }
            if ((override ? overrides : base).putIfAbsent(key, entry.implementation()) != null) {
                throw new FantasyFootballException("Duplicate native binding for " + key);
            }
        }
        for (Key key : contract.required()) {
            if (!base.containsKey(key)) throw new FantasyFootballException("Missing native binding for " + key);
        }
        Map<Class<?>, Map<String, Class<?>>> byFamily = new HashMap<>();
        contract.emptyFamilies().forEach(type -> byFamily.put(type, Map.of()));
        base.forEach((key, type) -> byFamily.computeIfAbsent(key.family(), ignored -> new TreeMap<>())
            .put(key.name(), overrides.getOrDefault(key, type)));
        byFamily.replaceAll((type, entries) -> Collections.unmodifiableMap(entries));
        families = Map.copyOf(byFamily);
    }

    public Map<String, Class<?>> family(Class<?> family) {
        var types = families.get(family);
        if (types == null) throw new FantasyFootballException("Undeclared native family " + family.getName());
        return types;
    }
}
