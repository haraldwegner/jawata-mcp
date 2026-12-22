package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.jawata.mcp.java.JavaProvider;
import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.ChangePaths;
import org.jawata.spi.lang.EditingRule;
import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.ProviderContext;
import org.jawata.spi.lang.SymbolAnchors;
import org.jawata.spi.lang.TestRuntime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * One owner answers what a role may do per language and renders the language half for the studio's hook (sprint 35a, M2b, slice 1): the
 * rule comes from the language's provider, the role's own tool list never shrinks with the language.
 */
class RoleToolsTest {

    private static final String JAVA_GOLDEN = "{\"version\":1,\"editors\":[\"Edit\",\"MultiEdit\",\"NotebookEdit\",\"Write\"],\"languages\":["
        + "{\"language\":\"java\",\"extensions\":[\".classpath\",\".java\",\"MANIFEST.MF\",\"build.gradle\",\"pom.xml\"],"
        + "\"ownEditor\":\"AUTHORING_ONLY\",\"ownReaders\":\"THROUGH_JAWATA\",\"shellWritesWatched\":true}]}";

    private static LanguageProvider javaProvider() {
        return new JavaProvider(() -> null);
    }

    /** A stand-in that implements only what the interface forces, so its editing rule is the interface's default. */
    private static LanguageProvider bare(String language) {
        return new LanguageProvider() {
            @Override
            public String language() {
                return language;
            }

            @Override
            public BuildVerdict verdict(ProviderContext context) {
                return null;
            }

            @Override
            public ChangePaths paths(ProviderContext context) {
                return null;
            }

            @Override
            public SymbolAnchors anchors(ProviderContext context) {
                return null;
            }

            @Override
            public Optional<TestRuntime> tests(ProviderContext context) {
                return Optional.empty();
            }
        };
    }

    private static LanguageProvider standIn(String language, Set<String> extensions, EditingRule rule) {
        LanguageProvider base = bare(language);
        return new LanguageProvider() {
            @Override
            public String language() {
                return language;
            }

            @Override
            public Set<String> sourceExtensions() {
                return extensions;
            }

            @Override
            public EditingRule editing() {
                return rule;
            }

            @Override
            public BuildVerdict verdict(ProviderContext context) {
                return base.verdict(context);
            }

            @Override
            public ChangePaths paths(ProviderContext context) {
                return base.paths(context);
            }

            @Override
            public SymbolAnchors anchors(ProviderContext context) {
                return base.anchors(context);
            }

            @Override
            public Optional<TestRuntime> tests(ProviderContext context) {
                return base.tests(context);
            }
        };
    }

    @Test
    @DisplayName("A Java provider's editing rule equals today's: authoring only, reads through jawata, shell writes watched")
    void javaEditingRulesEqualToday() {
        EditingRule rule = javaProvider().editing();
        assertAll(
            () -> assertEquals(EditingRule.JAVA, rule),
            () -> assertEquals(EditingRule.OwnEditor.AUTHORING_ONLY, EditingRule.JAVA.ownEditor()),
            () -> assertEquals(EditingRule.OwnReaders.THROUGH_JAWATA, EditingRule.JAVA.ownReaders()),
            () -> assertTrue(EditingRule.JAVA.shellWritesWatched()));
    }

    @Test
    @DisplayName("A provider that implements nothing of editing has the free rule")
    void aProviderWithDefaultEditingIsFree() {
        EditingRule rule = bare("cpp").editing();
        assertAll(
            () -> assertEquals(EditingRule.FREE, rule),
            () -> assertEquals(EditingRule.OwnEditor.FREE, rule.ownEditor()),
            () -> assertEquals(EditingRule.OwnReaders.FREE, rule.ownReaders()),
            () -> assertEquals(false, rule.shellWritesWatched()));
    }

    @Test
    @DisplayName("The render of the Java provider alone is the golden JSON")
    void renderOfJavaIsTheGolden() {
        assertEquals(JAVA_GOLDEN, new RoleTools(List.of(javaProvider())).render());
    }

    @Test
    @DisplayName("The render lists every bound language sorted by name, each with its sorted extensions and its rule")
    void renderListsEveryBoundLanguageSortedByName() {
        LanguageProvider cpp = standIn("cpp", Set.of(".h", ".cpp"), EditingRule.FREE);
        String rendered = new RoleTools(List.of(javaProvider(), cpp)).render();
        String cppObject = "{\"language\":\"cpp\",\"extensions\":[\".cpp\",\".h\"],\"ownEditor\":\"FREE\",\"ownReaders\":\"FREE\",\"shellWritesWatched\":false}";
        assertAll(
            () -> assertTrue(rendered.contains(cppObject), "the cpp object is missing or differs: " + rendered),
            () -> assertTrue(rendered.indexOf(cppObject) < rendered.indexOf("{\"language\":\"java\""), "cpp is not before java: " + rendered));
    }

    @Test
    @DisplayName("Two languages with different rules on one extension are refused naming the extension; equal rules are not")
    void renderRefusesTwoLanguagesWithDifferentRulesOnOneExtension() {
        LanguageProvider a = standIn("a", Set.of(".x"), EditingRule.FREE);
        LanguageProvider b = standIn("b", Set.of(".x"), EditingRule.JAVA);
        LanguageProvider sameAsA = standIn("b", Set.of(".x"), EditingRule.FREE);
        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> new RoleTools(List.of(a, b)).render());
        assertAll(
            () -> assertTrue(refused.getMessage().contains(".x"), "the message does not name the extension: " + refused.getMessage()),
            () -> assertDoesNotThrow(() -> new RoleTools(List.of(a, sameAsA)).render()));
    }

    @Test
    @DisplayName("The program's own editor is refused a role that holds none, checked in shape for Java, free elsewhere")
    void ownEditorAnswersByRoleAndLanguage() {
        RoleTools roles = new RoleTools(List.of(javaProvider(), standIn("cpp", Set.of(".cpp"), EditingRule.FREE)));
        List<String> noEditor = List.of("inspect");
        List<String> withEditor = List.of("inspect", "Edit");
        assertAll(
            () -> assertEquals(RoleTools.OwnEditor.REFUSED, roles.ownEditor(noEditor, "java")),
            () -> assertEquals(RoleTools.OwnEditor.REFUSED, roles.ownEditor(noEditor, "cpp")),
            () -> assertEquals(RoleTools.OwnEditor.REFUSED, roles.ownEditor(noEditor, "zzz")),
            () -> assertEquals(RoleTools.OwnEditor.SHAPE_CHECKED, roles.ownEditor(withEditor, "java")),
            () -> assertEquals(RoleTools.OwnEditor.FREE, roles.ownEditor(withEditor, "cpp")),
            () -> assertEquals(RoleTools.OwnEditor.FREE, roles.ownEditor(withEditor, "zzz")));
    }

    @Test
    @DisplayName("The program's own readers go through jawata where the language's rule says so, and are free elsewhere")
    void ownReadersFollowTheRule() {
        RoleTools roles = new RoleTools(List.of(javaProvider(), standIn("cpp", Set.of(".cpp"), EditingRule.FREE)));
        List<String> reader = List.of("inspect", "Read");
        assertAll(
            () -> assertEquals(RoleTools.OwnReaders.THROUGH_JAWATA, roles.ownReaders(reader, "java")),
            () -> assertEquals(RoleTools.OwnReaders.FREE, roles.ownReaders(reader, "cpp")),
            () -> assertEquals(RoleTools.OwnReaders.FREE, roles.ownReaders(reader, "zzz")));
    }

    @Test
    @DisplayName("The role's own tool list is the same for every language")
    void toolsNeverShrinkWithTheLanguage() {
        List<String> list = List.of("inspect", "hire", "shell", "Edit");
        assertAll(
            () -> assertEquals(list, RoleTools.tools(list, "java")),
            () -> assertEquals(list, RoleTools.tools(list, "cpp")),
            () -> assertEquals(list, RoleTools.tools(list, "zzz")),
            () -> assertEquals(list, RoleTools.tools(list, null)));
    }

    @Test
    @DisplayName("The main seat's own editors in Single mode are Edit, Write and MultiEdit")
    void mainEditorsAreTheThreeMainHoldsInSingle() {
        assertEquals(List.of("Edit", "Write", "MultiEdit"), RoleTools.mainEditors());
    }

    /** The four editor names a class file's constant pool may hold: a whole Utf8 entry equal to one of them. */
    private static final Set<String> EDITOR_NAMES = Set.of("Edit", "Write", "MultiEdit", "NotebookEdit");

    /** The editor names one class file's constant pool holds as whole Utf8 entries; other tags are skipped by their sizes. */
    private static Set<String> editorNamesIn(byte[] bytes) throws java.io.IOException {
        java.io.DataInputStream in = new java.io.DataInputStream(new java.io.ByteArrayInputStream(bytes));
        in.readInt();
        in.readUnsignedShort();
        in.readUnsignedShort();
        int count = in.readUnsignedShort();
        Set<String> found = new java.util.HashSet<>();
        for (int i = 1; i < count; i++) {
            int tag = in.readUnsignedByte();
            switch (tag) {
                case 1 -> {
                    String text = in.readUTF();
                    if (EDITOR_NAMES.contains(text)) {
                        found.add(text);
                    }
                }
                case 3, 4 -> in.readInt();
                case 5, 6 -> {
                    in.readLong();
                    i++;
                }
                case 7, 8, 16, 19, 20 -> in.readUnsignedShort();
                case 9, 10, 11, 12, 17, 18 -> in.readInt();
                case 15 -> {
                    in.readUnsignedByte();
                    in.readUnsignedShort();
                }
                default -> throw new java.io.IOException("unknown constant pool tag " + tag);
            }
        }
        return found;
    }

    /** The production classes of the bundle ProgramOwnTools is compiled into: how many were scanned, and per outer class the editor names it holds. */
    private record Scan(int scanned, java.util.Map<String, Set<String>> namesByOuterClass) {
    }

    private static Scan scanProductionClasses() throws Exception {
        java.nio.file.Path where = java.nio.file.Path.of(
            org.jawata.mcp.execution.ProgramOwnTools.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        java.util.Map<String, Set<String>> names = new java.util.TreeMap<>();
        int[] scanned = {0};
        java.util.function.BiConsumer<String, byte[]> consider = (fileName, bytes) -> {
            try {
                String outer = fileName.substring(0, fileName.length() - ".class".length());
                int dollar = outer.indexOf('$');
                if (dollar > 0) {
                    outer = outer.substring(0, dollar);
                }
                scanned[0]++;
                names.computeIfAbsent(outer, k -> new java.util.HashSet<>()).addAll(editorNamesIn(bytes));
            } catch (java.io.IOException e) {
                throw new AssertionError("cannot read the constant pool of " + fileName, e);
            }
        };
        if (java.nio.file.Files.isDirectory(where)) {
            try (java.util.stream.Stream<java.nio.file.Path> files = java.nio.file.Files.walk(where)) {
                for (java.nio.file.Path file : files.filter(f -> f.toString().endsWith(".class")).toList()) {
                    consider.accept(file.getFileName().toString(), java.nio.file.Files.readAllBytes(file));
                }
            }
        } else {
            try (java.util.jar.JarFile jar = new java.util.jar.JarFile(where.toFile())) {
                for (java.util.jar.JarEntry entry : java.util.Collections.list(jar.entries())) {
                    String name = entry.getName();
                    if (name.endsWith(".class") && !name.startsWith("META-INF/")) {
                        String simple = name.substring(name.lastIndexOf('/') + 1);
                        consider.accept(simple, jar.getInputStream(entry).readAllBytes());
                    }
                }
            }
        }
        return new Scan(scanned[0], names);
    }

    @Test
    @DisplayName("the editor names occur only in ProgramOwnTools among the production classes; the baseline is the six named classes")
    void editorNamesOccurOnlyInProgramOwnTools() throws Exception {
        Scan scan = scanProductionClasses();
        Set<String> baseline = Set.of("HiredRun", "RunEffects", "Instructions", "BriefCheck", "AcpBrainSession", "ProgramRoleTable");
        Set<String> offenders = new java.util.HashSet<>();
        scan.namesByOuterClass().forEach((outer, held) -> {
            if (!outer.equals("ProgramOwnTools") && !held.isEmpty()) {
                offenders.add(outer);
            }
        });
        Set<String> extra = new java.util.HashSet<>(offenders);
        extra.removeAll(baseline);
        Set<String> missing = new java.util.HashSet<>(baseline);
        missing.removeAll(offenders);
        assertAll(
            () -> assertTrue(scan.scanned() > 100, "only " + scan.scanned() + " classes were scanned"),
            () -> assertEquals(EDITOR_NAMES, scan.namesByOuterClass().get("ProgramOwnTools"),
                "ProgramOwnTools must hold all four editor names"),
            () -> assertTrue(extra.isEmpty() && missing.isEmpty(),
                "classes outside the baseline that hold an editor name: " + extra
                    + "; baseline classes that no longer hold one: " + missing));
    }

    @Test
    @DisplayName("with no language bound, every role holds today's list: main's Team and Single lists, and the 21 consult tools")
    void noLanguageBoundEveryRoleHoldsTodaysList() {
        List<String> allowlist = List.of("inspect", "hire", "shell", "Edit", "WebSearch");
        assertAll(
            () -> assertEquals(List.of("inspect", "hire", "WebSearch"), PrincipalGrant.mainTools(allowlist, Mode.TEAM)),
            () -> assertEquals(List.of("inspect", "hire", "shell", "Edit", "WebSearch", "Write", "MultiEdit"),
                PrincipalGrant.mainTools(allowlist, Mode.SINGLE)));
        List<String> consult = List.of("analyze", "compile_workspace", "get_diagnostics", "find_duplicate_code", "find_field_writes",
            "find_modernization", "find_pattern_usages", "find_quality_issue", "find_references", "find_string_literals", "find_tests",
            "get_at_position", "get_call_hierarchy", "go_to_definition", "health_check", "inspect", "search_symbols", "validate_syntax",
            "lookup", "files", "experience");
        for (String name : consult) {
            assertTrue(ConsultAccess.reads(name), "consult must read " + name);
        }
        assertAll(
            () -> org.junit.jupiter.api.Assertions.assertFalse(ConsultAccess.reads("shell")),
            () -> org.junit.jupiter.api.Assertions.assertFalse(ConsultAccess.reads("Edit")),
            () -> org.junit.jupiter.api.Assertions.assertFalse(ConsultAccess.reads("hire")));
    }

    @Test
    @DisplayName("holdsEditor asks the owner: a list holding Edit holds an editor, a list of readers alone does not")
    void holdsEditorAsksTheOwner() {
        assertAll(
            () -> assertTrue(RoleTools.holdsEditor(List.of("inspect", "Edit"))),
            () -> org.junit.jupiter.api.Assertions.assertFalse(RoleTools.holdsEditor(List.of("inspect"))));
    }

    @Test
    @DisplayName("The consult tools are today's twenty-one")
    void consultToolsAreTodaysTwentyOne() {
        Set<String> expected = Set.of("analyze", "compile_workspace", "get_diagnostics", "find_duplicate_code", "find_field_writes",
            "find_modernization", "find_pattern_usages", "find_quality_issue", "find_references", "find_string_literals", "find_tests",
            "get_at_position", "get_call_hierarchy", "go_to_definition", "health_check", "inspect", "search_symbols", "validate_syntax",
            "lookup", "files", "experience");
        assertAll(
            () -> assertEquals(21, expected.size()),
            () -> assertEquals(expected, RoleTools.consultTools()));
    }
}
