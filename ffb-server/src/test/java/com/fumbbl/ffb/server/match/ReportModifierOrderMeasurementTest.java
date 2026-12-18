package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.injury.context.InjuryContext;
import com.fumbbl.ffb.modifiers.StaticArmourModifier;
import com.fumbbl.ffb.modifiers.StaticInjuryModifier;
import com.fumbbl.ffb.modifiers.VariableInjuryModifierAttacker;
import com.fumbbl.ffb.modifiers.bb2025.CasualtyModifier;
import com.fumbbl.ffb.report.bb2025.ReportInjury;
import com.fumbbl.ffb.report.logcontrol.SkipInjuryParts;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Opt-in measurement for #787. Count emitted orders without assuming which one is correct. */
class ReportModifierOrderMeasurementTest {
    @Test
    void measureReportOrderForIdenticalModifierInputs() {
        var inputs = Map.of("armorModifiers", Set.of("Armour A", "Armour B"),
            "injuryModifiers", Set.of("Mighty Blow", "Thick Skull"),
            "casualtyModifiers", Set.of("Casualty A", "Casualty B"));
        Map<String, Map<List<String>, Integer>> orders = new LinkedHashMap<>();
        for (int attempt = 0; attempt < 100; attempt++) {
            var context = new InjuryContext();
            context.addInjuryModifier(new VariableInjuryModifierAttacker("Mighty Blow", false));
            context.addInjuryModifier(new StaticInjuryModifier("Thick Skull", 0, false));
            context.addArmorModifier(new StaticArmourModifier("Armour A", 1, false));
            context.addArmorModifier(new StaticArmourModifier("Armour B", 1, false));
            context.casualtyModifiers.add(new CasualtyModifier("Casualty A", 1));
            context.casualtyModifiers.add(new CasualtyModifier("Casualty B", 1));
            var report = new ReportInjury().init(context, SkipInjuryParts.NONE).toJsonValue();
            inputs.forEach((field, names) -> {
                var values = report.get(field).asArray();
                assertEquals(2, values.size());
                var order = List.of(values.get(0).asString(), values.get(1).asString());
                assertEquals(names, Set.copyOf(order));
                orders.computeIfAbsent(field, key -> new LinkedHashMap<>()).merge(order, 1, Integer::sum);
            });
        }
        orders.forEach((field, counts) -> System.out.println(field + " " + counts));
    }
}
