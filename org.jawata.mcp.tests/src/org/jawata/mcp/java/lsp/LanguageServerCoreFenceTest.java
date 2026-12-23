package org.jawata.mcp.java.lsp;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.fence.PackageFence;
import org.junit.jupiter.api.Test;

/**
 * Sprint 35a M5 — the language-neutral LSP core ({@code org.jawata.mcp.lsp}) names no JDT type and
 * no {@code org.jawata.core} type.
 *
 * <p>The check reads the compiled CLASS FILES: a class file's constant pool names every type the
 * class actually references, including ones used only inside method bodies, which an import scan of
 * the source would miss. Nested classes (names with {@code $}) are followed from the outer class's
 * own constant pool.</p>
 *
 * <p>Two positive controls scan {@code JavaLanguageAnswers}, which holds the JDT and the core
 * types on purpose: each must find its foreign reference, so the fence is shown able to fail.</p>
 */
class LanguageServerCoreFenceTest {

    private static final String[] CORE_CLASSES = {
        "org.jawata.mcp.lsp.LanguageServerConversation",
        "org.jawata.mcp.lsp.LanguageAnswers",
        "org.jawata.mcp.lsp.LspRequests",
    };

    private static final String JDT = "org/eclipse/jdt/";
    private static final String JAWATA_CORE = "org/jawata/core/";

    @Test
    void theCoreReferencesNoJdtAndNoJawataCore() {
        Map<String, List<String>> violations = new LinkedHashMap<>();
        for (String fqn : CORE_CLASSES) {
            Map<String, byte[]> classes = PackageFence.classAndNestedClasses(fqn);
            assertNotNull(classes.get(fqn), "the core class is on the classpath: " + fqn);
            for (Map.Entry<String, byte[]> one : classes.entrySet()) {
                List<String> bad = PackageFence.foreignReferences(one.getValue(), JDT, JAWATA_CORE);
                if (!bad.isEmpty()) {
                    violations.put(one.getKey(), bad);
                }
            }
        }
        assertTrue(violations.isEmpty(),
            "the LSP core must reference no org.eclipse.jdt and no org.jawata.core type, but found: "
            + violations);
    }

    @Test
    void theFenceFindsAJdtReferenceInJavaLanguageAnswers() {
        String fqn = "org.jawata.mcp.java.lsp.JavaLanguageAnswers";
        Map<String, byte[]> classes = PackageFence.classAndNestedClasses(fqn);
        assertNotNull(classes.get(fqn), "the positive control's subject is on the classpath: " + fqn);
        List<String> found = new ArrayList<>();
        for (byte[] bytes : classes.values()) {
            found.addAll(PackageFence.foreignReferences(bytes, JDT));
        }
        assertTrue(!found.isEmpty(),
            "the scan must find an org.eclipse.jdt reference in JavaLanguageAnswers, "
            + "otherwise the fence above cannot fail");
    }

    @Test
    void theFenceFindsAnOrgJawataCoreReferenceInJavaLanguageAnswers() {
        String fqn = "org.jawata.mcp.java.lsp.JavaLanguageAnswers";
        Map<String, byte[]> classes = PackageFence.classAndNestedClasses(fqn);
        assertNotNull(classes.get(fqn), "the positive control's subject is on the classpath: " + fqn);
        List<String> found = new ArrayList<>();
        for (byte[] bytes : classes.values()) {
            found.addAll(PackageFence.foreignReferences(bytes, JAWATA_CORE));
        }
        assertTrue(!found.isEmpty(),
            "the scan must find an org.jawata.core reference in JavaLanguageAnswers, "
            + "otherwise the fence above cannot fail");
    }

}
