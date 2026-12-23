package org.jawata.mcp.java.lsp;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
            Map<String, byte[]> classes = classAndNestedClasses(fqn);
            assertNotNull(classes.get(fqn), "the core class is on the classpath: " + fqn);
            for (Map.Entry<String, byte[]> one : classes.entrySet()) {
                List<String> bad = foreignReferences(one.getValue(), JDT, JAWATA_CORE);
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
        Map<String, byte[]> classes = classAndNestedClasses(fqn);
        assertNotNull(classes.get(fqn), "the positive control's subject is on the classpath: " + fqn);
        List<String> found = new ArrayList<>();
        for (byte[] bytes : classes.values()) {
            found.addAll(foreignReferences(bytes, JDT));
        }
        assertTrue(!found.isEmpty(),
            "the scan must find an org.eclipse.jdt reference in JavaLanguageAnswers, "
            + "otherwise the fence above cannot fail");
    }

    @Test
    void theFenceFindsAnOrgJawataCoreReferenceInJavaLanguageAnswers() {
        String fqn = "org.jawata.mcp.java.lsp.JavaLanguageAnswers";
        Map<String, byte[]> classes = classAndNestedClasses(fqn);
        assertNotNull(classes.get(fqn), "the positive control's subject is on the classpath: " + fqn);
        List<String> found = new ArrayList<>();
        for (byte[] bytes : classes.values()) {
            found.addAll(foreignReferences(bytes, JAWATA_CORE));
        }
        assertTrue(!found.isEmpty(),
            "the scan must find an org.jawata.core reference in JavaLanguageAnswers, "
            + "otherwise the fence above cannot fail");
    }

    /** The class's bytes and those of every nested class it names ({@code Name$...}), by name. */
    private static Map<String, byte[]> classAndNestedClasses(String fqn) {
        Map<String, byte[]> found = new LinkedHashMap<>();
        Set<String> seen = new LinkedHashSet<>();
        Deque<String> todo = new ArrayDeque<>();
        todo.add(fqn);
        while (!todo.isEmpty()) {
            String name = todo.poll();
            if (!seen.add(name)) {
                continue;
            }
            byte[] bytes = classBytes(name);
            if (bytes == null) {
                continue;
            }
            found.put(name, bytes);
            String blob = new String(bytes, StandardCharsets.ISO_8859_1);
            String needle = fqn.replace('.', '/') + "$";
            int at = blob.indexOf(needle);
            while (at >= 0) {
                int end = at;
                while (end < blob.length() && isTypeChar(blob.charAt(end))) {
                    end++;
                }
                todo.add(blob.substring(at, end).replace('/', '.'));
                at = blob.indexOf(needle, at + 1);
            }
        }
        return found;
    }

    private static byte[] classBytes(String fqn) {
        String path = "/" + fqn.replace('.', '/') + ".class";
        try (InputStream in = LanguageServerCoreFenceTest.class.getResourceAsStream(path)) {
            if (in == null) {
                return null;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    /** Every name in the constant pool that starts with one of the prefixes. */
    private static List<String> foreignReferences(byte[] bytes, String... prefixes) {
        String blob = new String(bytes, StandardCharsets.ISO_8859_1);
        List<String> found = new ArrayList<>();
        for (String needle : prefixes) {
            int at = blob.indexOf(needle);
            while (at >= 0) {
                int end = at;
                while (end < blob.length() && isTypeChar(blob.charAt(end))) {
                    end++;
                }
                String ref = blob.substring(at, end);
                if (!found.contains(ref)) {
                    found.add(ref);
                }
                at = blob.indexOf(needle, at + 1);
            }
        }
        return found;
    }

    private static boolean isTypeChar(char c) {
        return Character.isLetterOrDigit(c) || c == '/' || c == '_' || c == '$';
    }
}
