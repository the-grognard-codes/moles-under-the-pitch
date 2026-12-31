package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.engine.PlaySettings;
import com.fumbbl.ffb.engine.RulesSelection;
import com.fumbbl.ffb.server.engine.RulesSession;

import java.util.Objects;

/** Maps the existing frozen identities to an exact definition on activation and cold restore. */
public final class MatchRulesResolver {
    public record FrozenSelection(String ruleset, String catalogVersion, String preset, String presetVersion) { }

    public record Definition(RulesSelection selection, PlaySettings settings) {
        public Definition {
            Objects.requireNonNull(selection);
            Objects.requireNonNull(settings);
        }
    }

    public interface Lookup {
        Definition definition(FrozenSelection frozen);
        RulesSession.Factory factory(RulesSelection selection);
    }

    private final Lookup lookup;

    public MatchRulesResolver(Lookup lookup) {
        this.lookup = lookup;
    }

    private FrozenSelection frozen(FrozenTeam team) {
        return new FrozenSelection(team.ruleset, team.catalogVersion, team.presetId, team.presetVersion);
    }

    Definition resolve(MatchDocument document) {
        var home = frozen(document.home.team);
        if (!home.equals(frozen(document.away.team))) throw new IllegalArgumentException("Different frozen selections");
        var definition = lookup.definition(home);
        if (definition == null || !home.ruleset().equals(definition.selection().ruleset()))
            throw new IllegalArgumentException("Unsupported frozen selection " + home);
        return definition;
    }

    RulesSelection selection(MatchDocument document) {
        return resolve(document).selection();
    }

    RulesSession open(MatchDocument document) {
        return open(resolve(document));
    }

    RulesSession open(Definition definition) {
        var session = lookup.factory(definition.selection()).open(definition.selection(), definition.settings());
        if (!definition.selection().equals(session.selection()) || !definition.settings().equals(session.settings()))
            throw new IllegalStateException("Mismatched rules session");
        return session;
    }
}
