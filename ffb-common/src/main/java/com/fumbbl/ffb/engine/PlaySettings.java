package com.fumbbl.ffb.engine;

import com.fumbbl.ffb.model.GameOptions;
import com.fumbbl.ffb.option.GameOptionBoolean;
import com.fumbbl.ffb.option.GameOptionId;
import com.fumbbl.ffb.option.GameOptionString;

import java.util.Arrays;
import java.util.List;

/** Immutable play inputs only. Roster prices and competition eligibility stay with Teams. */
public record PlaySettings(int width, int height, int players, int minimumLine, int maximumWide,
                           int turnsPerHalf, List<Flag> flags) {
    public record Flag(GameOptionId id, boolean enabled) { }

    public PlaySettings {
        flags = List.copyOf(flags);
        if (width < 2 || height < 1 || players < 1 || minimumLine < 0 || minimumLine > players
            || maximumWide < 0 || maximumWide > players || turnsPerHalf < 1
            || flags.stream().map(Flag::id).distinct().count() != flags.size()) {
            throw new IllegalArgumentException("Invalid play settings");
        }
    }

    public void apply(String ruleset, GameOptions options) {
        options.addOption(new GameOptionString(GameOptionId.RULESVERSION).setValue(ruleset));
        for (Flag flag : flags) options.addOption(new GameOptionBoolean(flag.id()).setValue(flag.enabled()));
    }

    public void verify(String ruleset, GameOptions options) {
        var explicit = Arrays.stream(options.getOptions()).map(option -> option.getId()).toList();
        if (!explicit.contains(GameOptionId.RULESVERSION) || flags.stream().anyMatch(flag -> !explicit.contains(flag.id())))
            throw new IllegalArgumentException("Missing native rules or play settings");
        require(options, GameOptionId.RULESVERSION, ruleset);
        require(options, GameOptionId.MAX_PLAYERS_ON_FIELD, Integer.toString(players));
        require(options, GameOptionId.MIN_PLAYERS_ON_LOS, Integer.toString(minimumLine));
        require(options, GameOptionId.MAX_PLAYERS_IN_WIDE_ZONE, Integer.toString(maximumWide));
        for (Flag flag : flags) require(options, flag.id(), Boolean.toString(flag.enabled()));
    }

    private void require(GameOptions options, GameOptionId id, String expected) {
        if (!expected.equals(options.getOptionWithDefault(id).getValueAsString()))
            throw new IllegalArgumentException("Inconsistent native game option " + id);
    }
}
