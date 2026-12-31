package com.fumbbl.ffb.server.team;

import java.util.Objects;

/** Catalog resolution is independent of creating or restoring a native match. */
public final class TeamCatalogs<D extends TeamData.Draft, T extends TeamData<D>> {
    public record Key(String ruleset, String version) {
        public Key {
            if (ruleset == null || ruleset.isBlank() || version == null || version.isBlank())
                throw new IllegalArgumentException("Invalid catalog identity");
        }
    }

    public interface Lookup<T> {
        T find(Key key);
    }

    private final Lookup<T> lookup;
    private final Key selected;
    private final T current;
    private final TeamData.Codec<D> archive;

    public TeamCatalogs(Lookup<T> lookup, Key selected, TeamData.Codec<D> archive) {
        this.archive = Objects.requireNonNull(archive);
        this.lookup = Objects.requireNonNull(lookup);
        this.selected = Objects.requireNonNull(selected);
        current = lookup.find(selected);
        if (current == null || !selected.equals(current.key()))
            throw new IllegalArgumentException("Missing or mismatched selected catalog " + selected);
    }

    public TeamCatalogs(T catalog) {
        this(key -> catalog.key().equals(key) ? catalog : null, catalog.key(), catalog.codec());
    }

    public T current() { return current; }

    TeamData.Codec<D> codec(Key key) {
        T catalog = resolve(key);
        // The archive reader handles structural formats only. It cannot price or authorize a draft.
        return catalog == null ? archive : catalog.codec();
    }

    /** The selected key alone is writable. Other exact matches can still price historical rows. */
    T resolve(Key key) {
        if (selected.equals(key)) return current;
        T result = lookup.find(key);
        if (result != null && !key.equals(result.key()))
            throw new IllegalArgumentException("Mismatched catalog " + key);
        return result;
    }

    public boolean available(String ruleset, String version) {
        return ruleset != null && version != null && !ruleset.isBlank() && !version.isBlank()
            && resolve(new Key(ruleset, version)) != null;
    }
}
