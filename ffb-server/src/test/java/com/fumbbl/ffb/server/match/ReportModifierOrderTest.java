package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.injury.context.InjuryContext;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.modifiers.StaticArmourModifier;
import com.fumbbl.ffb.modifiers.StaticInjuryModifier;
import com.fumbbl.ffb.modifiers.VariableInjuryModifierAttacker;
import com.fumbbl.ffb.modifiers.bb2025.CasualtyModifier;
import com.fumbbl.ffb.option.GameOptionId;
import com.fumbbl.ffb.option.GameOptionString;
import com.fumbbl.ffb.report.bb2025.ReportInjury;
import com.fumbbl.ffb.report.logcontrol.SkipInjuryParts;
import com.fumbbl.ffb.server.startup.StartupFixture;

import com.eclipsesource.json.JsonArray;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ReportModifierOrderTest {
    @Test
    void newReportsAndCopiesUseWireNameOrderRegardlessOfSetIteration() {
        for (int attempt = 0; attempt < 100; attempt++) {
            var context = new InjuryContext();
            assertModifiers(context, "[]", "[]", "[]");

            context.addArmorModifier(new StaticArmourModifier("Armour B", 1, false));
            context.addInjuryModifier(new StaticInjuryModifier("Thick Skull", 0, false));
            context.casualtyModifiers.add(new CasualtyModifier("Casualty B", 1));
            assertModifiers(context, "[\"Armour B\"]", "[\"Thick Skull\"]", "[\"Casualty B\"]");

            context.addArmorModifier(new StaticArmourModifier("Armour A", 1, false));
            context.addInjuryModifier(new VariableInjuryModifierAttacker("Mighty Blow", false));
            context.casualtyModifiers.add(new CasualtyModifier("Casualty A", 1));
            assertModifiers(context, "[\"Armour A\",\"Armour B\"]", "[\"Mighty Blow\",\"Thick Skull\"]",
                "[\"Casualty A\",\"Casualty B\"]");
        }
    }

    private void assertModifiers(InjuryContext context, String armor, String injury, String casualty) {
        var report = new ReportInjury().init(context, SkipInjuryParts.NONE);
        var json = report.toJsonValue();
        assertEquals(armor, json.get("armorModifiers").toString());
        assertEquals(injury, json.get("injuryModifiers").toString());
        assertEquals(casualty, json.get("casualtyModifiers").toString());
        assertEquals(json, report.transform(null).toJsonValue());
    }

    @Test
    void historicalReportsKeepEitherInjuryOrderThroughDecodeAndTransform() {
        var game = new Game(null, new StartupFixture().factories());
        game.getOptions().addOption(new GameOptionString(GameOptionId.RULESVERSION).setValue("BB2025"));
        game.initializeRules();
        var context = new InjuryContext();
        context.setInjuryRoll(new int[] {1, 6});
        for (var order : new JsonArray[] {new JsonArray().add("Mighty Blow").add("Thick Skull"),
            new JsonArray().add("Thick Skull").add("Mighty Blow")}) {
            var stored = new ReportInjury().init(context, SkipInjuryParts.NONE).toJsonValue()
                .set("injuryModifiers", order);
            String original = stored.toString();
            var decoded = new ReportInjury().initFrom(game.getRules(), stored);
            assertEquals(original, decoded.toJsonValue().toString());
            assertEquals(original, decoded.transform(game.getRules()).toJsonValue().toString());
            assertEquals(original, stored.toString());
        }
    }
}
