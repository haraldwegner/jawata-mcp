package org.jawata.mcp.fence;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Sprint 35a arch-9 slice S4b — the neutral navigation tools (FindRefsTool, SearchSymbolsTool,
 * NavigationAnswers) reference no org.eclipse.jdt and no org.jawata.core name, and JavaReferencesDoor
 * lives in org.jawata.mcp.java only. The positive control shows the scan able to find a real reference.
 */
class NavigationToolsFenceTest {

    private static final String[] FORBIDDEN_FROM_NEUTRAL = { "org/eclipse/jdt/", "org/jawata/core/" };

    private static final String[] NEUTRAL_TOOLS = {
        "org.jawata.mcp.tools.FindRefsTool",
        "org.jawata.mcp.tools.SearchSymbolsTool",
        "org.jawata.mcp.tools.NavigationAnswers",
    };

    /** (a) every class of the three neutral tools, nested ones included, references no JDT or core name. */
    @Test
    void neutralNavigationToolsReferenceNoJdtOrCoreName() {
        Map<String, List<String>> violations = new LinkedHashMap<>();
        for (String fqn : NEUTRAL_TOOLS) {
            Map<String, byte[]> classes = PackageFence.classAndNestedClasses(fqn);
            assertNotNull(classes.get(fqn), "the neutral tool is on the classpath: " + fqn);
            for (Map.Entry<String, byte[]> entry : classes.entrySet()) {
                List<String> bad = PackageFence.foreignReferences(entry.getValue(), FORBIDDEN_FROM_NEUTRAL);
                if (!bad.isEmpty()) {
                    violations.put(entry.getKey(), bad);
                }
            }
        }
        assertTrue(violations.isEmpty(),
            "the neutral navigation tools must reference no org.eclipse.jdt or org.jawata.core name, "
            + "but found: " + violations);
    }

    /** (b) positive control: JavaSymbolNavigation's classes together reference both JDT and core. */
    @Test
    void positiveControlFindsJdtAndCoreReferences() {
        String fqn = "org.jawata.mcp.java.JavaSymbolNavigation";
        Map<String, byte[]> classes = PackageFence.classAndNestedClasses(fqn);
        assertNotNull(classes.get(fqn), "the control's subject is on the classpath: " + fqn);
        List<String> jdt = new ArrayList<>();
        List<String> core = new ArrayList<>();
        for (byte[] bytes : classes.values()) {
            jdt.addAll(PackageFence.foreignReferences(bytes, "org/eclipse/jdt/"));
            core.addAll(PackageFence.foreignReferences(bytes, "org/jawata/core/"));
        }
        assertFalse(jdt.isEmpty(), "the scan must find an org/eclipse/jdt/ reference in JavaSymbolNavigation");
        assertFalse(core.isEmpty(), "the scan must find an org/jawata/core/ reference in JavaSymbolNavigation");
    }

    /** (c) JavaReferencesDoor is readable in org.jawata.mcp.java and absent from org.jawata.mcp.tools. */
    @Test
    void javaReferencesDoorLivesInTheJavaPackageOnly() {
        assertNotNull(PackageFence.classBytes("org.jawata.mcp.java.JavaReferencesDoor"),
            "org.jawata.mcp.java.JavaReferencesDoor must be readable");
        assertNull(PackageFence.classBytes("org.jawata.mcp.tools.JavaReferencesDoor"),
            "classBytes answers null for a class that does not load, so org.jawata.mcp.tools.JavaReferencesDoor is absent");
    }
}
