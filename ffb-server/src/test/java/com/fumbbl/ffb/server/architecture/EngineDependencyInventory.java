package com.fumbbl.ffb.server.architecture;

import com.fumbbl.ffb.RulesCollection;
import com.fumbbl.ffb.server.injury.injuryType.InjuryTypeServer;

import com.eclipsesource.json.Json;
import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;

/** Test tooling for ADR 0015. The inventory records resolved source dependencies, including uses of an existing import. */
final class EngineDependencyInventory {
    private static final Pattern SELECTOR = Pattern.compile(
        "(?i)(?:bb2025(?:[-_].*)?|ffb-.*-bb2025-.*|rules(?:et|_?version|collection)|"
            + "engine_?version|catalog_?version|preset_?(?:id|version)|(?:human-)?exhibition-1150)");
    private static final Set<String> REGISTRATIONS = Set.of("RulesCollection", "FactoryType", "StepHook");
    private static final String PROJECT_PACKAGE = "com.fumbbl.ffb.";
    private static final String NATIVE_BINDINGS = PROJECT_PACKAGE + "engine.NativeBindings";
    private static final Set<String> NATIVE_OWNERS = Set.of(NATIVE_BINDINGS, PROJECT_PACKAGE + "FactoryManager",
        PROJECT_PACKAGE + "util.Scanner", PROJECT_PACKAGE + "server.factory.InjuryTypeServerFactory");

    enum Area {
        ENGINE, RULES, TEAMS, TEAM_RULES, APPLICATION, PRESENTATION, EDITION_PRESENTATION, PERSISTENCE, TRANSPORT, STARTUP;

        boolean allows(Area dependency, String target) {
            if (this == dependency || this == STARTUP) return true;
            return switch (this) {
                case ENGINE, STARTUP -> false;
                case RULES, TEAMS -> dependency == ENGINE;
                case TEAM_RULES -> EnumSet.of(ENGINE, TEAMS).contains(dependency);
                case APPLICATION -> EnumSet.of(ENGINE, TEAMS).contains(dependency);
                case PRESENTATION -> EnumSet.of(ENGINE, APPLICATION, TEAMS).contains(dependency);
                case EDITION_PRESENTATION -> dependency == ENGINE || dependency == PRESENTATION
                    || (dependency == RULES && target.startsWith(PROJECT_PACKAGE + "report.bb2025."));
                case PERSISTENCE -> EnumSet.of(ENGINE, APPLICATION, TEAMS).contains(dependency);
                case TRANSPORT -> EnumSet.of(APPLICATION, PRESENTATION, TEAMS).contains(dependency);
            };
        }
    }

    record Rule(Area area, Pattern pattern) { }

    record Occurrences(List<Long> lines) {
        int count() { return lines.size(); }
    }

    Path repositoryRoot() {
        Path directory = Path.of("").toAbsolutePath();
        while (directory != null && !Files.isRegularFile(directory.resolve("tools/diagnostics/engine-review/areas.json"))) {
            directory = directory.getParent();
        }
        if (directory == null) throw new IllegalStateException("Engine dependency inventory requires the reactor sources");
        return directory;
    }

    record Inventory(Map<String, Occurrences> dependencies, Set<String> nativeCandidates) { }

    Inventory reactor(Path root) throws IOException {
        List<Path> paths = new ArrayList<>();
        for (String module : List.of("ffb-common", "ffb-match-worker", "ffb-teams", "ffb-teams-bb2025", "ffb-server")) {
            try (var files = Files.walk(root.resolve(module).resolve("src/main/java"))) {
                paths.addAll(files.filter(path -> path.toString().endsWith(".java")).sorted().toList());
            }
        }
        return inventory(root, paths, rules(root));
    }

    List<Rule> rules(Path root) throws IOException {
        List<Rule> rules = new ArrayList<>();
        // The specific edition and startup boundaries refine the existing engine-review area map.
        rules.add(new Rule(Area.STARTUP, Pattern.compile(
            "^com\\.fumbbl\\.ffb\\.server\\.(?:FantasyFootballServer|startup\\..+|local\\.LocalAcceptanceBootstrap)$")));
        rules.add(new Rule(Area.TEAM_RULES, Pattern.compile("\\.server\\.team\\.bb2025\\.")));
        for (var row : Json.parse(Files.readString(root.resolve("tools/diagnostics/engine-review/areas.json"))).asArray()) {
            var rule = row.asObject();
            Area area = switch (rule.get("area").asString()) {
                case "shared engine" -> Area.ENGINE;
                case "rules" -> Area.RULES;
                case "teams" -> Area.TEAMS;
                case "match application" -> Area.APPLICATION;
                case "presentation" -> Area.PRESENTATION;
                case "persistence" -> Area.PERSISTENCE;
                case "transport" -> Area.TRANSPORT;
                default -> throw new IllegalArgumentException("Unmapped engine area " + rule.get("area"));
            };
            rules.add(new Rule(area, Pattern.compile(rule.get("pattern").asString())));
        }
        return List.copyOf(rules);
    }

    Map<String, Occurrences> scan(Path root, List<Path> paths, List<Rule> rules) throws IOException {
        return inventory(root, paths, rules).dependencies();
    }

    Inventory inventory(Path root, List<Path> paths, List<Rule> rules) throws IOException {
        var compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) throw new IllegalStateException("The inventory needs a JDK");
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        var classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        try (var files = compiler.getStandardFileManager(diagnostics, null, java.nio.charset.StandardCharsets.UTF_8)) {
            var task = (JavacTask) compiler.getTask(null, files, diagnostics,
                List.of("-proc:none", "--release", "21", "-classpath", classpath), null, files.getJavaFileObjectsFromPaths(paths));
            List<CompilationUnitTree> units = new ArrayList<>();
            task.parse().forEach(units::add);
            task.analyze();
            var errors = diagnostics.getDiagnostics().stream().filter(item -> item.getKind() == Diagnostic.Kind.ERROR).toList();
            if (!errors.isEmpty()) throw new IllegalStateException("Unresolved engine inventory:\n" + errors);

            Map<String, Area> types = new HashMap<>();
            Trees trees = Trees.instance(task);
            for (var unit : units) {
                for (var declaration : unit.getTypeDecls()) {
                    if (trees.getElement(TreePath.getPath(unit, declaration)) instanceof TypeElement type) {
                        String name = type.getQualifiedName().toString();
                        Area area = rules.stream().filter(rule -> rule.pattern().matcher(name).find()).findFirst().orElseThrow(
                            () -> new IllegalStateException("No area for " + name)).area();
                        // Let areas.json distinguish the presenters from rules such as DecisionPeriodEnd.
                        if (area == Area.PRESENTATION && name.startsWith(PROJECT_PACKAGE + "server.match.bb2025.")) {
                            area = Area.EDITION_PRESENTATION;
                        }
                        types.put(name, area);
                    }
                }
            }
            var result = new Inventory(new TreeMap<>(), new TreeSet<>());
            for (var unit : units) {
                var path = root.relativize(Path.of(unit.getSourceFile().toUri())).toString().replace('\\', '/');
                new Scanner(trees, unit, path, types, result).scan(unit, "<imports>");
            }
            return result;
        }
    }

    private static final class Scanner extends TreePathScanner<Void, String> {
        private final Trees trees;
        private final CompilationUnitTree unit;
        private final String path;
        private final Area source;
        private final String owner;
        private final Map<String, Area> types;
        private final Inventory result;

        Scanner(Trees trees, CompilationUnitTree unit, String path, Map<String, Area> types, Inventory result) {
            this.trees = trees;
            this.unit = unit;
            this.path = path;
            this.types = types;
            this.result = result;
            String primary = path.substring(path.lastIndexOf('/') + 1, path.length() - ".java".length());
            owner = unit.getPackageName() + "." + primary;
            this.source = types.get(owner);
            if (source == null) throw new IllegalStateException("No primary type in " + path);
        }

        @Override public Void visitClass(ClassTree node, String member) {
            if (trees.getElement(getCurrentPath()) instanceof TypeElement type
                && !type.getModifiers().contains(Modifier.ABSTRACT)
                && (type.getAnnotation(RulesCollection.class) != null || isInjuryHandler(type))) {
                result.nativeCandidates().add(type.getQualifiedName().toString());
            }
            String name = node.getSimpleName().length() == 0 ? "<anonymous>" : node.getSimpleName().toString();
            return super.visitClass(node, member.equals("<imports>") ? name : member + "/" + name);
        }

        // Injury handlers have no RulesCollection annotation and can inherit through intermediate classes.
        private boolean isInjuryHandler(TypeElement type) {
            while (type.getSuperclass() instanceof DeclaredType parent) {
                type = (TypeElement) parent.asElement();
                if (type.getQualifiedName().contentEquals(InjuryTypeServer.class.getCanonicalName())) return true;
            }
            return false;
        }

        @Override public Void visitMethod(MethodTree node, String member) {
            Element element = trees.getElement(getCurrentPath());
            return super.visitMethod(node, member + "/" + (element == null ? node.getName() : element));
        }

        @Override public Void visitVariable(VariableTree node, String member) {
            Element element = trees.getElement(getCurrentPath());
            boolean field = element != null && (element.getKind().isField() || element.getKind() == ElementKind.RECORD_COMPONENT);
            return super.visitVariable(node, field ? member + "/" + node.getName() : member);
        }

        @Override public Void visitImport(ImportTree node, String member) {
            String name = node.getQualifiedIdentifier().toString();
            if (!name.startsWith(PROJECT_PACKAGE)) return null;
            checkLookup(node, member, name);
            Area owner = area(name);
            if (owner == null && name.endsWith(".*")) {
                String prefix = name.substring(0, name.length() - 1);
                boolean crossesBoundary = types.entrySet().stream().anyMatch(type ->
                    type.getKey().startsWith(prefix) && type.getKey().lastIndexOf('.') == prefix.length() - 1
                        && !source.allows(type.getValue(), type.getKey()));
                if (crossesBoundary) record(node, member, "import", name);
            } else if (owner != null && !source.allows(owner, name)) {
                record(node, member, node.isStatic() ? "static import" : "import", name);
            }
            return null;
        }

        @Override public Void visitIdentifier(IdentifierTree node, String member) {
            reference(node, member);
            return super.visitIdentifier(node, member);
        }

        @Override public Void visitMemberSelect(MemberSelectTree node, String member) {
            reference(node, member);
            return super.visitMemberSelect(node, member);
        }

        @Override public Void visitMethodInvocation(MethodInvocationTree node, String member) {
            call(node, member, "call");
            return super.visitMethodInvocation(node, member);
        }

        @Override public Void visitNewClass(NewClassTree node, String member) {
            call(node, member, "construct");
            return super.visitNewClass(node, member);
        }

        @Override public Void visitMemberReference(MemberReferenceTree node, String member) {
            call(node, member, "method reference");
            return super.visitMemberReference(node, member);
        }

        @Override public Void visitAnnotation(AnnotationTree node, String member) {
            String name = node.getAnnotationType().toString();
            if (REGISTRATIONS.contains(name.substring(name.lastIndexOf('.') + 1))) {
                record(node, member, "registration", node.toString().replaceAll("\\s+", " "));
            }
            return super.visitAnnotation(node, member);
        }

        @Override public Void visitLiteral(LiteralTree node, String member) {
            if (node.getValue() instanceof String value && SELECTOR.matcher(value).matches()) {
                var parentPath = getCurrentPath().getParentPath();
                Tree parent = parentPath.getLeaf();
                String operation = "literal " + parent.getKind().name().toLowerCase(Locale.ROOT);
                if (parent instanceof MethodInvocationTree invocation && invocation.getArguments().contains(node)
                    && trees.getElement(parentPath) instanceof ExecutableElement method) {
                    operation = "literal argument " + (invocation.getArguments().indexOf(node) + 1)
                        + " to " + method.getEnclosingElement() + "#" + method;
                }
                record(node, member, operation, value);
            }
            return super.visitLiteral(node, member);
        }

        private void reference(Tree node, String member) {
            Element element = trees.getElement(getCurrentPath());
            if (element instanceof TypeElement type) {
                Tree.Kind parent = getCurrentPath().getParentPath().getLeaf().getKind();
                if (parent == Tree.Kind.MEMBER_SELECT
                    && trees.getElement(getCurrentPath().getParentPath()) instanceof TypeElement) return;
                String operation = switch (parent) {
                    case TYPE_CAST -> "cast";
                    case INSTANCE_OF, BINDING_PATTERN -> "type test";
                    default -> "type";
                };
                dependency(node, member, operation, type.getQualifiedName().toString());
            } else if (element != null && element.getKind().isField() && !element.getSimpleName().contentEquals("class")
                && element.getEnclosingElement() instanceof TypeElement owner) {
                String name = owner.getQualifiedName().toString();
                String target = name + "#" + element.getSimpleName();
                if (name.equals("com.fumbbl.ffb.RulesCollection.Rules") && element.getKind() == ElementKind.ENUM_CONSTANT
                    && !insideAnnotation()) {
                    record(node, member, "ruleset selection", target);
                }
                dependency(node, member, "field", target);
            }
        }

        private boolean insideAnnotation() {
            for (TreePath parent = getCurrentPath().getParentPath(); parent != null; parent = parent.getParentPath()) {
                if (parent.getLeaf() instanceof AnnotationTree) return true;
                if (parent.getLeaf() instanceof MethodTree || parent.getLeaf() instanceof ClassTree) return false;
            }
            return false;
        }

        private void call(Tree node, String member, String operation) {
            if (trees.getElement(getCurrentPath()) instanceof ExecutableElement method
                && method.getEnclosingElement() instanceof TypeElement owner) {
                dependency(node, member, operation, owner.getQualifiedName() + "#" + method);
                // A lambda or method reference can inject a lookup without naming its interface.
                if (method.getKind() == ElementKind.CONSTRUCTOR && source != Area.STARTUP) {
                    for (var parameter : method.getParameters()) {
                        if (parameter.asType() instanceof DeclaredType declared
                            && declared.asElement() instanceof TypeElement type && type.getSimpleName().contentEquals("Lookup"))
                            checkLookup(node, member, type.getQualifiedName().toString());
                    }
                }
            }
        }

        private Area area(String target) {
            String candidate = target.split("#", 2)[0];
            Area found = types.get(candidate);
            while (found == null && candidate.lastIndexOf('.') >= 0) {
                candidate = candidate.substring(0, candidate.lastIndexOf('.'));
                found = types.get(candidate);
            }
            return found;
        }

        private void dependency(Tree node, String member, String operation, String target) {
            checkLookup(node, member, target);
            Area owner = area(target);
            if (owner != null && !source.allows(owner, target)) record(node, member, operation, target);
        }

        private void checkLookup(Tree node, String member, String target) {
            if (source == Area.STARTUP || !target.startsWith(PROJECT_PACKAGE)) return;
            String type = target.split("#", 2)[0];
            if (type.equals(NATIVE_BINDINGS) || type.startsWith(NATIVE_BINDINGS + ".")
                || target.equals(PROJECT_PACKAGE + "FactoryManager#bindings()")) {
                if (!NATIVE_OWNERS.contains(owner)) record(node, member, "lookup access", target);
                return;
            }
            if (!type.startsWith(PROJECT_PACKAGE + "server.")) return;
            if (type.startsWith(PROJECT_PACKAGE + "server.startup.")) {
                record(node, member, "startup access", target);
                return;
            }
            for (String service : List.of("match.MatchRulesResolver", "match.MatchPresentation", "team.TeamCatalogs")) {
                String permitted = PROJECT_PACKAGE + "server." + service;
                if (type.equals(permitted + ".Lookup") && !owner.equals(permitted))
                    record(node, member, "lookup access", target);
            }
        }

        private void record(Tree node, String member, String operation, String target) {
            long offset = trees.getSourcePositions().getStartPosition(unit, node);
            if (offset < 0) return; // The attributed tree also contains compiler-generated members.
            String key = String.join("\t", path, member, operation, target);
            var occurrences = result.dependencies().computeIfAbsent(key, ignored -> new Occurrences(new ArrayList<>()));
            occurrences.lines().add(unit.getLineMap().getLineNumber(offset));
        }
    }
}
