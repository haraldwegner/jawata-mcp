package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.jawata.mcp.fixtures.InertShippedTools;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28i, R1.1 stage 5 repair, finding 15 (M5, option b): the registry stamps {@code meta.searched} on the answer of a tool that
 * DECLARES it ({@link Tool#stampsWhatItSearched}), not on the answer of a tool whose NAME {@link ToolRegistry#isReadOnly} holds read-only.
 *
 * <p>This guard holds, for every shipped tool of the Java language that needs a project, which of two lists it is on: the tools
 * that are read-only in effect (their execute body writes no source file, project file, store or running-process state, read in
 * M5 and recorded in the evidence) and the tools that are not. A tool on neither list fails the test, so a new or renamed tool
 * stays unclassified for no longer than the next run. The tools whose declaration is true, asked with the arguments of a plain
 * call, must be exactly the first list.</p>
 */
public class EveryReadOnlyLanguageToolIsInTheRegistrysReadOnlySetTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * Read-only in effect: searching, reading, diagnosing and compiling. {@code find_quality_issue} is on it for a plain call; its
     * argument baseline=save writes a snapshot under the project's .jawata folder (FindQualityIssueTool.java:1073-1074), and the tool
     * declares {@code false} for that call (pinned in EveryPublishedJavaToolAnswersNotApplicableTest).
     */
    public static final Set<String> READ_ONLY_IN_EFFECT = Set.of(
        "search_symbols", "go_to_definition", "find_references", "inspect", "analyze", "get_at_position",
        "get_diagnostics", "validate_syntax", "get_call_hierarchy", "find_field_writes", "find_tests",
        "find_pattern_usages", "find_string_literals", "find_duplicate_code", "find_modernization",
        "compile_workspace", "find_quality_issue");

    /** Not read-only in effect: each writes source, a project file, a store or process state, or has an action that does. */
    private static final Set<String> NOT_READ_ONLY = Set.of(
        "load_project", "rename_symbol", "organize_imports", "delete_anonymous_implementation",
        "extract", "inline", "move", "hierarchy", "generate", "refactor_to_pattern", "change_method_signature", "data",
        "apply_cleanup", "run_tests", "debug", "profile", "refresh_workspace", "apply_null_annotations", "dependency",
        "format", "quick_fix", "refactoring");

    @Test
    @DisplayName("every Java tool that needs a project is on exactly one of the two lists, and the tools that declare they stamp what they searched are exactly the read-only ones")
    void everyJavaToolIsClassifiedAndTheDeclarationsAgree() {
        List<Tool> javaTools = InertShippedTools.tools().stream().filter(tool -> tool.languages().contains("java")).toList();

        List<String> unclassified = new ArrayList<>();
        List<String> onBoth = new ArrayList<>();
        for (Tool tool : javaTools) {
            if (!tool.requiresProject()) {
                continue;
            }
            boolean yes = READ_ONLY_IN_EFFECT.contains(tool.getName());
            boolean no = NOT_READ_ONLY.contains(tool.getName());
            if (yes && no) {
                onBoth.add(tool.getName());
            } else if (!yes && !no) {
                unclassified.add(tool.getName());
            }
        }
        Set<String> declaring = new TreeSet<>();
        for (Tool tool : javaTools) {
            if (tool.stampsWhatItSearched(JSON.createObjectNode())) {
                declaring.add(tool.getName());
            }
        }

        assertTrue(unclassified.isEmpty(), "Java tools on neither list: " + unclassified);
        assertTrue(onBoth.isEmpty(), "Java tools on both lists: " + onBoth);
        assertEquals(new TreeSet<>(READ_ONLY_IN_EFFECT), declaring,
            "the tools that declare stampsWhatItSearched (plain arguments) must be exactly the read-only-in-effect list; "
                + "a new or renamed tool fails until it is classified");
    }

    @Test
    @DisplayName("ToolRegistry.isReadOnly is NOT the stamp's source: it stays as it is for the published order and the readOnlyHint, which the golden and ReadOnlyHintAnnotationTest pin")
    void theRegistrysNameSetIsNotWhereTheStampComesFrom() {
        Tool compile = InertShippedTools.tools().stream().filter(tool -> tool.getName().equals("compile_workspace")).findFirst().orElseThrow();
        Tool quality = InertShippedTools.tools().stream().filter(tool -> tool.getName().equals("find_quality_issue")).findFirst().orElseThrow();

        assertFalse(ToolRegistry.isReadOnly("compile_workspace"),
            "compile_workspace stays out of the name set: the golden and ReadOnlyHintAnnotationTest pin it there");
        assertTrue(compile.stampsWhatItSearched(JSON.createObjectNode()), "and it still declares that it stamps what it searched");
        assertTrue(ToolRegistry.isReadOnly("find_quality_issue"), "find_quality_issue stays held by the prefix find_");
        assertFalse(quality.stampsWhatItSearched(JSON.createObjectNode().put("baseline", "save")),
            "and it declares it does not, for the call that writes a baseline");
    }

    @Test
    @DisplayName("every name on the two lists is a Java tool the product ships")
    void everyListedNameIsAShippedJavaTool() {
        Set<String> shipped = new TreeSet<>();
        for (Tool tool : InertShippedTools.tools()) {
            if (tool.languages().contains("java")) {
                shipped.add(tool.getName());
            }
        }
        Set<String> stale = new TreeSet<>(READ_ONLY_IN_EFFECT);
        stale.addAll(NOT_READ_ONLY);
        stale.removeAll(shipped);
        assertTrue(stale.isEmpty(), "listed names that no shipped Java tool has: " + stale);
    }
}
