package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.engine.PlaySettings;
import com.fumbbl.ffb.engine.RulesSelection;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Private writer identity. A different build may implement the same contracts. */
record MatchProvenance(String engineVersion, String writerBuild, RulesSelection selection, String configurationId) {
    static final String ENGINE = "engineVersion";
    private static final String CURRENT_BUILD = readBuild();

    private static String readBuild() {
        try (var resource = MatchProvenance.class.getResourceAsStream("/match/writer-build")) {
            if (resource == null) throw new IllegalStateException("Missing match writer build");
            return new String(resource.readAllBytes(), StandardCharsets.US_ASCII).strip();
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read match writer build", failure);
        }
    }

    MatchProvenance {
        if (engineVersion.isBlank() || engineVersion.length() > 100 || !writerBuild.matches("[0-9a-f]{64}")
            || !configurationId.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Invalid match provenance");
    }

    MatchProvenance(RulesSelection selection, PlaySettings settings, MatchDocument document) {
        this(CompletedMatch.ENGINE_VERSION, CURRENT_BUILD, selection, configuration(settings, document));
    }

    private static String configuration(PlaySettings settings, MatchDocument document) {
        if (document.configuration != null) return new JsonDigest().sha256(document.configuration.encode());
        // Checkpoint 4 originally identified the exhibition settings and preset only.
        var team = document.home.team;
        JsonArray flags = new JsonArray();
        for (var flag : settings.flags())
            flags.add(new JsonObject().add("option", flag.id().getName()).add("enabled", flag.enabled()));
        return new JsonDigest().sha256(new JsonObject()
            .add("catalog", team.catalogVersion).add("preset", team.presetId).add("presetRevision", team.presetVersion)
            .add("width", settings.width()).add("height", settings.height()).add("players", settings.players())
            .add("minimumLine", settings.minimumLine()).add("maximumWide", settings.maximumWide())
            .add("turnsPerHalf", settings.turnsPerHalf()).add("flags", flags));
    }

    MatchProvenance(JsonObject saved) {
        this(saved.get(ENGINE).asString(), saved.get("writerBuild").asString(),
            new RulesSelection(saved.get("rulesetId").asString(), saved.get("rulesetVersion").asInt(),
                saved.get("mode").asString(), saved.get("modeVersion").asInt()),
            saved.get("configurationId").asString());
    }

    JsonObject write(JsonObject target) {
        return target.add(ENGINE, engineVersion).add("writerBuild", writerBuild)
            .add("rulesetId", selection.ruleset()).add("rulesetVersion", selection.rulesVersion())
            .add("mode", selection.mode()).add("modeVersion", selection.modeVersion())
            .add("configurationId", configurationId);
    }

    MatchProvenance writtenHere() {
        return new MatchProvenance(engineVersion, CURRENT_BUILD, selection, configurationId);
    }

    void requireBinding(MatchRulesResolver.Definition definition, MatchDocument document) {
        if (!selection.equals(definition.selection()) || !configurationId.equals(configuration(definition.settings(), document)))
            throw new MatchService.Failure("RECOVERY_UNSUPPORTED");
    }
}
