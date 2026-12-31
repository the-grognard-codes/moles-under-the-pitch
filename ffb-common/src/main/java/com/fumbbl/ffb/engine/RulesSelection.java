package com.fumbbl.ffb.engine;

/** Exact identities shared by the session and its presenters. No implicit latest version. */
public record RulesSelection(String ruleset, int rulesVersion, String mode, int modeVersion) {
    public RulesSelection {
        if (ruleset.isBlank() || rulesVersion < 1 || mode.isBlank() || modeVersion < 1)
            throw new IllegalArgumentException("Invalid rules selection");
    }
}
