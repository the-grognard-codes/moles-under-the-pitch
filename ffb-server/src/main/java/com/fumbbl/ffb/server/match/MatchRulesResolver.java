package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.engine.PlaySettings;
import com.fumbbl.ffb.engine.RulesSelection;
import com.fumbbl.ffb.option.GameOptionId;
import com.fumbbl.ffb.server.engine.RulesSession;
import com.fumbbl.ffb.server.team.Competition;
import com.fumbbl.ffb.server.team.TeamEntry;

import java.util.List;
import java.util.Objects;

/** Maps the existing frozen identities to an exact definition on activation and cold restore. */
public final class MatchRulesResolver {
    public record FrozenSelection(String ruleset, String catalogVersion, String preset, String presetVersion) { }

    public record Definition(RulesSelection selection, PlaySettings settings) {
        public static Definition exhibitionV1(String ruleset) {
            return new Definition(new RulesSelection(ruleset, 1, "standard", 1), new PlaySettings(26, 15, 11, 3, 2, 8, List.of(
                new PlaySettings.Flag(GameOptionId.USE_PREDEFINED_INDUCEMENTS, true),
                new PlaySettings.Flag(GameOptionId.INDUCEMENT_PRAYERS_AVAILABLE_FOR_UNDERDOG, false),
                new PlaySettings.Flag(GameOptionId.OVERTIME, false),
                new PlaySettings.Flag(GameOptionId.ASK_FOR_KICK_AFTER_ROLL, true))));
        }

        public Definition {
            Objects.requireNonNull(selection);
            Objects.requireNonNull(settings);
        }
    }

    public interface Lookup {
        Definition definition(FrozenSelection frozen);
        Competition limits(FrozenSelection frozen);
        RulesSession.Factory factory(RulesSelection selection);
    }

    private final Lookup lookup;

    public MatchRulesResolver(Lookup lookup) {
        this.lookup = lookup;
    }

    public MatchAdmission admission(TeamEntry<?, ?> catalog) {
        var competition = catalog.exhibition();
        var key = competition.catalog();
        var identity = new FrozenSelection(key.ruleset(), key.version(), competition.preset(), key.version());
        var definition = lookup.definition(identity);
        if (definition == null || lookup.factory(definition.selection()) == null)
            throw new IllegalArgumentException("Missing admission definition " + identity);
        return new MatchAdmission(catalog, definition);
    }

    private FrozenSelection frozen(FrozenTeam team) {
        return new FrozenSelection(team.ruleset, team.catalogVersion, team.presetId, team.presetVersion);
    }

    Definition resolve(MatchDocument document) {
        var definition = recordedDefinition(document);
        if (lookup.factory(definition.selection()) == null) throw new MatchService.Failure("RECOVERY_UNSUPPORTED");
        return definition;
    }

    Definition recordedDefinition(MatchDocument document) {
        var home = frozen(document.home.team);
        if (!home.equals(frozen(document.away.team))) throw new IllegalArgumentException("Different frozen selections");
        var definition = lookup.definition(home);
        if (definition == null || !home.ruleset().equals(definition.selection().ruleset()))
            throw new MatchService.Failure("RECOVERY_UNSUPPORTED");
        if (document.configuration == null) {
            if (!definition.equals(Definition.exhibitionV1(home.ruleset())))
                throw new MatchService.Failure("RECOVERY_UNSUPPORTED");
            return definition;
        }
        var limits = lookup.limits(home);
        if (limits == null || !home.equals(document.configuration.identity()) || !definition.equals(document.configuration.definition()))
            throw new MatchService.Failure("RECOVERY_UNSUPPORTED");
        try {
            document.configuration.competition().requireWithin(limits);
        } catch (IllegalArgumentException unsupported) {
            throw new MatchService.Failure("RECOVERY_UNSUPPORTED");
        }
        return document.configuration.definition();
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
