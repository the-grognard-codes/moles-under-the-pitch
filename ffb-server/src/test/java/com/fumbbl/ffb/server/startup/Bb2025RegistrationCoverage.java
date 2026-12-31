package com.fumbbl.ffb.server.startup;

import com.fumbbl.ffb.server.injury.injuryType.InjuryTypeBombWithModifier;
import com.fumbbl.ffb.server.injury.injuryType.InjuryTypeFoul;
import com.fumbbl.ffb.server.injury.injuryType.InjuryTypeFoulForSpp;
import com.fumbbl.ffb.server.injury.injuryType.InjuryTypeKTMInjury;
import com.fumbbl.ffb.server.injury.injuryType.InjuryTypePilingOnKnockedOut;
import com.fumbbl.ffb.server.injury.injuryType.InjuryTypeStab;
import com.fumbbl.ffb.server.injury.injuryType.InjuryTypeStabForSpp;
import com.fumbbl.ffb.server.injury.injuryType.InjuryTypeThrowARockStalling;
import com.fumbbl.ffb.server.step.action.block.StepDropFallingPlayers;
import com.fumbbl.ffb.server.step.action.pass.StepHandOver;

import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Compare the compiler's production declarations with the package-private startup inventory. */
public final class Bb2025RegistrationCoverage {
    public void verify(Set<String> candidates) {
        var unbound = new TreeSet<>(candidates);
        for (var entry : new Bb2025Inventory().entries()) {
            unbound.remove(entry.implementation().getCanonicalName());
        }
        assertEquals(Set.of(
            // BB2025 supplies both defaults in place of these generic Steps.
            StepDropFallingPlayers.class.getCanonicalName(), StepHandOver.class.getCanonicalName(),
            // Restore selects the plain Bomb and ThrowARock handlers for these shared keys.
            InjuryTypeBombWithModifier.class.getCanonicalName(), InjuryTypeThrowARockStalling.class.getCanonicalName(),
            // These constructors require live action flags or a Step.
            InjuryTypeFoul.class.getCanonicalName(), InjuryTypeFoulForSpp.class.getCanonicalName(),
            InjuryTypeStab.class.getCanonicalName(), InjuryTypeStabForSpp.class.getCanonicalName(),
            InjuryTypePilingOnKnockedOut.class.getCanonicalName(),
            // This internal handler has no public restore constructor.
            InjuryTypeKTMInjury.class.getCanonicalName()
        ), unbound, "Register each concrete rules class or document its exclusion");
    }
}
