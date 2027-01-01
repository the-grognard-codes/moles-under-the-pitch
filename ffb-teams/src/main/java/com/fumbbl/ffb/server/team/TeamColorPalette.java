package com.fumbbl.ffb.server.team;

import com.eclipsesource.json.JsonObject;

import java.util.Set;

/** Versioned palette decoder for saved and frozen teams. */
public final class TeamColorPalette {
    public TeamColors decode(JsonObject value) {
        if (value.size() != 3 || !Set.copyOf(value.names()).equals(Set.of("version", "primary", "secondary"))
            || value.getInt("version", -1) != 1) throw new IllegalArgumentException("Invalid team colors");
        return new TeamColors(value.getString("primary", null), value.getString("secondary", null));
    }
}
