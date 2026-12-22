package com.fumbbl.ffb.server.architecture;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EngineDependencyBoundaryTest {
    private static final String INVENTORY = "engine-dependency-exceptions.tsv";

    @Test
    void engineDependenciesAndSelectorsMatchTheReviewedInventory() throws IOException {
        Path root = EngineDependencyInventory.repositoryRoot();
        var inventory = EngineDependencyInventory.reactor(root);
        Path baseline = root.resolve("ffb-server/src/test/resources/" + INVENTORY);
        var expected = new TreeMap<String, Integer>();
        if (Files.isRegularFile(baseline)) {
            for (String line : Files.readAllLines(baseline)) {
                String[] fields = line.split("\t", 2);
                assertEquals(2, fields.length, line);
                assertTrue(expected.put(fields[1], Integer.parseInt(fields[0])) == null, line);
            }
        }
        List<String> changes = differences(expected, inventory);
        if (changes.isEmpty()) return;

        Path proposed = Path.of("target", INVENTORY);
        Files.createDirectories(proposed.getParent());
        Files.writeString(proposed, format(inventory));
        assertTrue(changes.isEmpty(), () -> "Review new uses and retire removed exceptions. Measured inventory: "
            + proposed.toAbsolutePath() + "\n" + String.join("\n", changes.stream().limit(30).toList())
            + "\nChanged inventory entries: " + changes.size());
    }

    @Test
    void equalCountReplacementOfAnAlreadyImportedTypeInAnotherMemberIsRejected(@TempDir Path root) throws IOException {
        Path engine = root.resolve("Engine.java");
        Path edition = write(root.resolve("Edition.java"), """
            package com.fumbbl.ffb.proof.rules;
            public class Edition { public void select() {} }
            """);
        List<EngineDependencyInventory.Rule> areas = List.of(
            new EngineDependencyInventory.Rule(EngineDependencyInventory.Area.RULES, Pattern.compile("\\.rules\\.")),
            new EngineDependencyInventory.Rule(EngineDependencyInventory.Area.ENGINE, Pattern.compile("\\.engine\\.")));
        String source = """
            package com.fumbbl.ffb.proof.engine;
            import com.fumbbl.ffb.proof.rules.Edition;
            public class Engine {
                void oldDecision(Edition edition) { OLD }
                void newDecision(Edition edition) { NEW }
            }
            """;
        write(engine, source.replace("OLD", "edition.select();").replace("NEW", ""));
        var expected = counts(EngineDependencyInventory.scan(root, List.of(engine, edition), areas));

        write(engine, source.replace("OLD", "").replace("NEW", "edition.select();"));
        var replacement = EngineDependencyInventory.scan(root, List.of(engine, edition), areas);
        assertEquals(total(expected), total(counts(replacement)), "The global exception count really stays equal");
        var changes = differences(expected, replacement);
        assertEquals(2, changes.size(), changes.toString());
        assertTrue(changes.stream().anyMatch(line -> line.contains("NEW") && line.contains("newDecision")
            && line.contains("Edition#select()")), changes.toString());
        assertTrue(changes.stream().anyMatch(line -> line.contains("RETIRE") && line.contains("oldDecision")), changes.toString());
    }

    @Test
    void registrationsAndLiteralSelectorsAreComparedByMemberOperationAndValue(@TempDir Path root) throws IOException {
        Path engine = root.resolve("Engine.java");
        String source = """
            package com.fumbbl.ffb.proof.engine;
            @interface RulesCollection { String value(); }
            @RulesCollection("EDITION")
            public class Engine {
                String select() { return "EDITION"; }
            }
            """;
        List<EngineDependencyInventory.Rule> rules = List.of(new EngineDependencyInventory.Rule(
            EngineDependencyInventory.Area.ENGINE, Pattern.compile("\\.engine\\.")));
        write(engine, source.replace("EDITION", "BB2025"));
        var expected = counts(EngineDependencyInventory.scan(root, List.of(engine), rules));

        write(engine, "\n\n" + source.replace("EDITION", "BB2025"));
        assertTrue(differences(expected, EngineDependencyInventory.scan(root, List.of(engine), rules)).isEmpty(),
            "Line relocation within the same member does not create an exception");

        write(engine, source.replace("EDITION", "bb2025-alternate"));
        var edited = EngineDependencyInventory.scan(root, List.of(engine), rules);
        assertEquals(total(expected), total(counts(edited)));
        var changes = differences(expected, edited);
        assertTrue(changes.stream().anyMatch(line -> line.contains("NEW") && line.contains("\tregistration\t")), changes.toString());
        assertTrue(changes.stream().anyMatch(line -> line.contains("NEW") && line.contains("select()\tliteral return\t")),
            changes.toString());
    }

    private static List<String> differences(Map<String, Integer> expected,
        Map<String, EngineDependencyInventory.Occurrences> current) {
        var keys = new TreeSet<>(expected.keySet());
        keys.addAll(current.keySet());
        List<String> differences = new ArrayList<>();
        for (String key : keys) {
            int before = expected.getOrDefault(key, 0);
            var occurrence = current.get(key);
            int after = occurrence == null ? 0 : occurrence.count();
            if (before == after) continue;
            differences.add((after > before ? "NEW " : "RETIRE ") + before + " -> " + after + " " + key
                + (occurrence == null ? "" : " at lines " + occurrence.lines()));
        }
        return differences;
    }

    private static String format(Map<String, EngineDependencyInventory.Occurrences> current) {
        StringBuilder text = new StringBuilder();
        current.forEach((key, value) -> text.append(value.count()).append('\t').append(key).append('\n'));
        return text.toString();
    }

    private static Map<String, Integer> counts(Map<String, EngineDependencyInventory.Occurrences> current) {
        var counts = new TreeMap<String, Integer>();
        current.forEach((key, value) -> counts.put(key, value.count()));
        return counts;
    }

    private static int total(Map<String, Integer> counts) {
        return counts.values().stream().mapToInt(Integer::intValue).sum();
    }

    private static Path write(Path path, String text) throws IOException {
        return Files.writeString(path, text);
    }
}
