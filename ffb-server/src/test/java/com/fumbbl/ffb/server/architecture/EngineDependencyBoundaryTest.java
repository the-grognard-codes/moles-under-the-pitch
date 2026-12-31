package com.fumbbl.ffb.server.architecture;

import com.fumbbl.ffb.server.startup.Bb2025RegistrationCoverage;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathFactory;
import javax.xml.xpath.XPathNodes;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EngineDependencyBoundaryTest {
    private static final String INVENTORY = "engine-dependency-exceptions.tsv";
    private static final String SOURCE_HEADER = "# ";
    private final EngineDependencyInventory scanner = new EngineDependencyInventory();

    @Test
    void writerBuildCoversEveryReactorModulePackagedInTheServerJar() throws Exception {
        Path root = scanner.repositoryRoot();
        var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        var parser = factory.newDocumentBuilder();
        var reactor = parser.parse(root.resolve("pom.xml").toFile());
        var server = parser.parse(root.resolve("ffb-server/pom.xml").toFile());
        var xpath = XPathFactory.newInstance().newXPath();
        var shaded = xpath.evaluateExpression(
            "//plugin[artifactId='maven-shade-plugin']//artifactSet/includes/include", server, XPathNodes.class);
        assertTrue(shaded.size() > 0, "Expected explicit server JAR includes");
        var artifacts = new TreeSet<String>();
        for (var include : shaded) artifacts.add(include.getTextContent().strip());

        var expected = new TreeSet<>(Set.of("pom.xml"));
        String group = xpath.evaluate("/project/groupId", reactor);
        for (var module : xpath.evaluateExpression("/project/modules/module", reactor, XPathNodes.class)) {
            String directory = module.getTextContent().strip();
            var pom = parser.parse(root.resolve(directory).resolve("pom.xml").toFile());
            String artifact = xpath.evaluate("/project/artifactId", pom);
            if (directory.equals("ffb-server") || artifacts.contains(group + ":" + artifact)) {
                expected.add(directory + "/pom.xml");
                expected.add(directory + "/src/main/**");
            }
        }
        var inputs = new TreeSet<String>();
        for (var name : xpath.evaluateExpression(
            "//execution[id='match-writer-build']//checksum/fileset/include/@name", server, XPathNodes.class)) {
            inputs.add(name.getNodeValue());
        }
        assertEquals(expected, inputs, "Match writer fingerprint inputs");
    }

    @Test
    void engineDependenciesAndSelectorsMatchTheReviewedInventory() throws IOException {
        Path root = scanner.repositoryRoot();
        var reactor = scanner.reactor(root);
        new Bb2025RegistrationCoverage().verify(reactor.nativeCandidates());
        var inventory = reactor.dependencies();
        var leaks = inventory.keySet().stream().filter(key -> key.contains("\tlookup access\t")
            || key.contains("\tstartup access\t")).toList();
        assertTrue(leaks.isEmpty(), leaks::toString);
        Path baseline = root.resolve("ffb-server/src/test/resources/" + INVENTORY);
        List<String> changes = differences(readBaseline(baseline), inventory);
        if (changes.isEmpty()) {
            assertEquals(Files.readString(baseline), format(inventory), "The generated layout round-trips the inventory");
            return;
        }

        Path proposed = Path.of("target", INVENTORY);
        Files.createDirectories(proposed.getParent());
        Files.writeString(proposed, format(inventory));
        assertTrue(changes.isEmpty(), () -> "Review new uses and retire removed exceptions. Measured inventory: "
            + proposed.toAbsolutePath() + "\n" + String.join("\n", changes.stream().limit(30).toList())
            + "\nChanged inventory entries: " + changes.size());
    }

    private static Map<String, Integer> readBaseline(Path baseline) throws IOException {
        if (!Files.isRegularFile(baseline)) return Map.of();

        var expected = new TreeMap<String, Integer>();
        String source = null;
        for (String line : Files.readAllLines(baseline)) {
            if (line.startsWith(SOURCE_HEADER)) {
                source = line.substring(SOURCE_HEADER.length());
                continue;
            }
            String[] fields = line.split("\t", 2);
            assertTrue(source != null && fields.length == 2, line);
            assertTrue(expected.put(source + "\t" + fields[1], Integer.parseInt(fields[0])) == null, line);
        }
        return expected;
    }

    @Test
    void unregisteredConcreteRulesAreDetectedIndependentlyOfTheExceptionList(@TempDir Path root) throws IOException {
        Path source = write(root.resolve("NewBehaviour.java"), """
            package com.fumbbl.ffb.server.skillbehaviour.bb2025;
            import com.fumbbl.ffb.RulesCollection;
            @RulesCollection abstract class Base {}
            @RulesCollection public class NewBehaviour extends Base {
                @com.fumbbl.ffb.RulesCollection static class Nested {}
            }
            """);
        var result = scanner.inventory(root, List.of(source), scanner.rules(scanner.repositoryRoot()));
        String name = "com.fumbbl.ffb.server.skillbehaviour.bb2025.NewBehaviour";
        assertEquals(Set.of(name, name + ".Nested"), result.nativeCandidates());
    }

    @Test
    void lookupOwnershipAlsoAppliesInsideTheSameAreaAndToQualifiedNames(@TempDir Path root) throws IOException {
        Path consumer = write(root.resolve("Consumer.java"), """
            package com.fumbbl.ffb.server.match;
            public class Consumer {
                MatchRulesResolver.Lookup sessions;
                MatchPresentation.Lookup presenters;
                MatchPresentation bypass = new MatchPresentation(selection -> null);
                com.fumbbl.ffb.server.team.TeamCatalogs.Lookup<?> catalogs;
                com.fumbbl.ffb.server.startup.EngineStartup startup;
                com.fumbbl.ffb.engine.NativeBindings bindings;
                com.fumbbl.ffb.engine.NativeBindings.Key nativeKey;
                void inspect(com.fumbbl.ffb.model.Game game) {
                    var manager = game.getRules().getFactoryManager();
                    manager.bindings().family(com.fumbbl.ffb.server.step.IStep.class);
                    java.util.function.Supplier<?> read = manager::bindings;
                }
            }
            """);
        var uses = scanner.scan(root, List.of(consumer), scanner.rules(scanner.repositoryRoot()));
        var lookups = uses.keySet().stream().filter(key -> key.contains("\tlookup access\t")).toList();
        assertEquals(8, lookups.size(), lookups::toString);
        String inspect = "Consumer.java\tConsumer/inspect(com.fumbbl.ffb.model.Game)\tlookup access\t";
        assertEquals(2, uses.get(inspect + "com.fumbbl.ffb.FactoryManager#bindings()").count());
        assertTrue(lookups.contains(inspect + "com.fumbbl.ffb.engine.NativeBindings#family(java.lang.Class<?>)"));
        assertEquals(1, uses.keySet().stream().filter(key -> key.contains("\tstartup access\t")).count());
    }

    @Test
    void sharedTeamsCannotUseEditionValidationOrTheMatchApplication(@TempDir Path root) throws IOException {
        Path service = write(root.resolve("TeamService.java"), """
            package com.fumbbl.ffb.server.team;
            import com.fumbbl.ffb.server.team.bb2025.Validator;
            import com.fumbbl.ffb.server.match.Application;
            public class TeamService { Validator validator; Application application; }
            """);
        Path validator = write(root.resolve("Validator.java"), """
            package com.fumbbl.ffb.server.team.bb2025;
            public class Validator {}
            """);
        Path application = write(root.resolve("Application.java"), """
            package com.fumbbl.ffb.server.match;
            public class Application {}
            """);
        var uses = scanner.scan(root, List.of(service, validator, application), scanner.rules(scanner.repositoryRoot()));
        assertEquals(Map.of(
            "TeamService.java\t<imports>\timport\tcom.fumbbl.ffb.server.team.bb2025.Validator", 1,
            "TeamService.java\tTeamService/validator\ttype\tcom.fumbbl.ffb.server.team.bb2025.Validator", 1,
            "TeamService.java\t<imports>\timport\tcom.fumbbl.ffb.server.match.Application", 1,
            "TeamService.java\tTeamService/application\ttype\tcom.fumbbl.ffb.server.match.Application", 1
        ), counts(uses));
    }

    @Test
    void editionPresentersCanReadReportsButCannotInspectSteps(@TempDir Path root) throws IOException {
        Path report = write(root.resolve("ReportDodgeRoll.java"), """
            package com.fumbbl.ffb.report.bb2025;
            public record ReportDodgeRoll(int roll) {}
            """);
        Path step = write(root.resolve("StepBlockRoll.java"), """
            package com.fumbbl.ffb.server.step.bb2025.block;
            public class StepBlockRoll { public int[] getRerollDieIndexes() { return null; } }
            """);
        Path projection = write(root.resolve("SkillMarkerProjection.java"), """
            package com.fumbbl.ffb.server.match.bb2025;
            import com.fumbbl.ffb.report.bb2025.ReportDodgeRoll;
            import com.fumbbl.ffb.server.step.bb2025.block.StepBlockRoll;
            public class SkillMarkerProjection {
                int read(ReportDodgeRoll report) { return report.roll(); }
                int[] inspect(StepBlockRoll step) { return step.getRerollDieIndexes(); }
            }
            """);
        Path splash = write(root.resolve("MatchSplashRules.java"), """
            package com.fumbbl.ffb.server.match.bb2025;
            import com.fumbbl.ffb.report.bb2025.ReportDodgeRoll;
            public class MatchSplashRules {
                int read(ReportDodgeRoll report) { return report.roll(); }
                DecisionPeriodEnd cleanup;
            }
            """);
        Path cleanup = write(root.resolve("DecisionPeriodEnd.java"), """
            package com.fumbbl.ffb.server.match.bb2025;
            import com.fumbbl.ffb.server.step.bb2025.block.StepBlockRoll;
            public class DecisionPeriodEnd {
                StepBlockRoll step;
                MatchSplashRules presenter;
            }
            """);
        var uses = scanner.scan(root, List.of(report, step, projection, splash, cleanup), scanner.rules(scanner.repositoryRoot()));
        String block = "com.fumbbl.ffb.server.step.bb2025.block.StepBlockRoll";
        String inspect = "SkillMarkerProjection.java\tSkillMarkerProjection/inspect(" + block + ")\t";
        assertEquals(Map.of(
            "SkillMarkerProjection.java\t<imports>\timport\t" + block, 1,
            inspect + "type\t" + block, 1,
            inspect + "call\t" + block + "#getRerollDieIndexes()", 1,
            "MatchSplashRules.java\tMatchSplashRules/cleanup\ttype\tcom.fumbbl.ffb.server.match.bb2025.DecisionPeriodEnd", 1,
            "DecisionPeriodEnd.java\tDecisionPeriodEnd/presenter\ttype\tcom.fumbbl.ffb.server.match.bb2025.MatchSplashRules", 1
        ), counts(uses));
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
        var expected = counts(scanner.scan(root, List.of(engine, edition), areas));

        write(engine, source.replace("OLD", "").replace("NEW", "edition.select();"));
        var replacement = scanner.scan(root, List.of(engine, edition), areas);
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
        var expected = counts(scanner.scan(root, List.of(engine), rules));

        write(engine, "\n\n" + source.replace("EDITION", "BB2025"));
        assertTrue(differences(expected, scanner.scan(root, List.of(engine), rules)).isEmpty(),
            "Line relocation within the same member does not create an exception");

        write(engine, source.replace("EDITION", "bb2025-alternate"));
        var edited = scanner.scan(root, List.of(engine), rules);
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
        String previousSource = null;
        for (var entry : current.entrySet()) {
            String key = entry.getKey();
            int endOfSource = key.indexOf('\t');
            String source = key.substring(0, endOfSource);
            if (!source.equals(previousSource)) {
                text.append(SOURCE_HEADER).append(source).append('\n');
                previousSource = source;
            }
            text.append(entry.getValue().count()).append('\t').append(key, endOfSource + 1, key.length()).append('\n');
        }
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
