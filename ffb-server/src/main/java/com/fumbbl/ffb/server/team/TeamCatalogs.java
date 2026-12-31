package com.fumbbl.ffb.server.team;

import java.util.Objects;

/** Catalog resolution is independent of creating or restoring a native match. */
public final class TeamCatalogs<T extends TeamData<?>> {
    public record Key(String ruleset, String version) {
        public Key {
            if (ruleset.isBlank() || version.isBlank()) throw new IllegalArgumentException("Invalid catalog identity");
        }
    }

    public interface Lookup<T> {
        T find(Key key);
    }

    private final Lookup<T> lookup;
    private final Key selected;
    private final T current;

    public TeamCatalogs(Lookup<T> lookup, Key selected) {
        this.lookup = lookup;
        this.selected = selected;
        current = Objects.requireNonNull(lookup.find(selected), "Missing selected catalog");
    }

    TeamCatalogs(Key selected, T catalog) {
        this(key -> selected.equals(key) ? catalog : null, selected);
    }

    public T current() {
        return current;
    }

    // Preserve the distinction between an unavailable version and a validation error in the draft's ruleset.
    boolean availableVersion(String version) {
        return available(selected.ruleset(), version);
    }

    public boolean available(String ruleset, String version) {
        return ruleset != null && version != null && !ruleset.isBlank() && !version.isBlank()
            && lookup.find(new Key(ruleset, version)) != null;
    }
}
