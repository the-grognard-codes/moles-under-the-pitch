package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.Weather;
import com.fumbbl.ffb.engine.RulesSelection;
import com.fumbbl.ffb.factory.SkillFactory;
import com.fumbbl.ffb.kickoff.KickoffResult;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.net.commands.ServerCommandModelSync;
import com.fumbbl.ffb.server.GameState;

import com.eclipsesource.json.JsonObject;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/** Only Presentation sees the presenter lookup. Other consumers get bound providers. */
public final class MatchPresentation {
    public interface Lookup {
        Providers find(RulesSelection selection);
    }

    public interface Splash {
        enum KickoffSide { KICKING, RECEIVING, NEUTRAL }
        record KickoffPresentation(String code, KickoffSide side) { }

        KickoffPresentation kickoffPresentation(KickoffResult result);
        String weatherReminder(Weather weather);
        boolean isChangingWeather(String code);
        JsonObject replayCatalogue();
    }

    public interface Markers {
        JsonObject project(Player<?> player);
    }

    public interface Rolls {
        void decorate(ServerCommandModelSync command, JsonObject publicSync);
        void finish(List<JsonObject> syncs);
    }

    public record Providers(Splash splash, Function<SkillFactory, Markers> markers, Function<GameState, Rolls> rolls) {
        public Providers {
            Objects.requireNonNull(splash);
            Objects.requireNonNull(markers);
            Objects.requireNonNull(rolls);
        }
    }

    private final Lookup lookup;

    public MatchPresentation(Lookup lookup) {
        this.lookup = lookup;
    }

    public Providers bind(RulesSelection selection) {
        Providers providers = lookup.find(selection);
        if (providers == null) throw new IllegalArgumentException("Unsupported presentation " + selection);
        return providers;
    }
}
