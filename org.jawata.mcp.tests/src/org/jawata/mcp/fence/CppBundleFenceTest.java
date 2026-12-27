package org.jawata.mcp.fence;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jawata.core.IJdtService;
import org.jawata.cpp.CppProvider;
import org.jawata.mcp.execution.RoleTools;
import org.jawata.spi.lang.LanguageProvider;
import org.junit.jupiter.api.Test;

/**
 * Sprint 35a M6 — the C++ bundle is fenced both ways: org.jawata.cpp references no org.jawata.core,
 * JDT, org.jawata.mcp.java or org.jawata.mcp.tools name, and no engine bundle references org.jawata.cpp.
 * The positive controls show each scan able to find a real reference.
 */
class CppBundleFenceTest {

    private static final String[] FORBIDDEN_FROM_CPP = {
        "org/jawata/core/", "org/eclipse/jdt/", "org/jawata/mcp/java/", "org/jawata/mcp/tools/",
    };

    private static final String CPP_PREFIX = "org/jawata/cpp/";

    /** (a) every class of the C++ bundle, nested ones included, references none of the forbidden names. */
    @Test
    void everyCppBundleClassReferencesNoCoreJdtJavaOrToolsName() {
        Map<String, List<String>> violations = new LinkedHashMap<>();
        for (String name : PackageFence.classesOfBundle(CppProvider.class)) {
            byte[] bytes = PackageFence.classBytes(name);
            assertTrue(bytes != null, "the bundle's own class is readable: " + name);
            List<String> bad = PackageFence.foreignReferences(bytes, FORBIDDEN_FROM_CPP);
            if (!bad.isEmpty()) {
                violations.put(name, bad);
            }
        }
        assertTrue(violations.isEmpty(),
            "org.jawata.cpp must reference no org.jawata.core, org.eclipse.jdt, org.jawata.mcp.java or "
            + "org.jawata.mcp.tools name, but found: " + violations);
    }

    /** (b) no class of the engine's bundles, nor of the spi or core bundles, references org/jawata/cpp/. */
    @Test
    void noEngineBundleClassReferencesTheCppBundle() {
        Map<String, List<String>> violations = new LinkedHashMap<>();
        Class<?>[] members = { RoleTools.class, LanguageProvider.class, IJdtService.class };
        for (Class<?> member : members) {
            for (String name : PackageFence.classesOfBundle(member)) {
                List<String> bad = PackageFence.foreignReferences(PackageFence.classBytes(name), CPP_PREFIX);
                if (!bad.isEmpty()) {
                    violations.put(member.getName() + " bundle, class " + name, bad);
                }
            }
        }
        assertTrue(violations.isEmpty(),
            "no engine, spi or core class may reference org/jawata/cpp/, but found: " + violations);
    }

    /** (c) the scans are shown able to find a real reference: JDT and core in JavaLanguageAnswers, spi in CppProvider. */
    @Test
    void positiveControlsFindTheirReferences() {
        String fqn = "org.jawata.mcp.java.lsp.JavaLanguageAnswers";
        Map<String, byte[]> classes = PackageFence.classAndNestedClasses(fqn);
        assertTrue(classes.get(fqn) != null, "the control's subject is on the classpath: " + fqn);
        List<String> jdt = new ArrayList<>();
        List<String> core = new ArrayList<>();
        for (byte[] bytes : classes.values()) {
            jdt.addAll(PackageFence.foreignReferences(bytes, "org/eclipse/jdt/"));
            core.addAll(PackageFence.foreignReferences(bytes, "org/jawata/core/"));
        }
        assertFalse(jdt.isEmpty(), "the scan must find an org/eclipse/jdt/ reference in JavaLanguageAnswers");
        assertFalse(core.isEmpty(), "the scan must find an org/jawata/core/ reference in JavaLanguageAnswers");

        List<String> spi = PackageFence.foreignReferences(
            PackageFence.classBytes("org.jawata.cpp.CppProvider"), "org/jawata/spi/lang/");
        assertFalse(spi.isEmpty(), "the scan must find an org/jawata/spi/lang/ reference in CppProvider");
    }

    /** (d) the class list of RoleTools' bundle is the bundle's own, and a scan of it finds spi references. */
    @Test
    void theEngineClassListIsItsOwnAndScansFindSpiReferences() {
        List<String> names = PackageFence.classesOfBundle(RoleTools.class);
        assertTrue(names.contains("org.jawata.mcp.execution.RoleTools"),
            "the engine's class list holds RoleTools");
        for (String name : names) {
            assertFalse(name.startsWith("org.jawata.mcp.fence."),
                "the fence's own test classes are not the engine's: " + name);
            assertFalse(name.startsWith("org.jawata.cpp."),
                "the C++ bundle's classes are not the engine's: " + name);
        }
        List<String> hits = new ArrayList<>();
        for (String name : names) {
            hits.addAll(PackageFence.foreignReferences(PackageFence.classBytes(name), "org/jawata/spi/lang/"));
        }
        assertFalse(hits.isEmpty(), "a scan of the engine's classes must find org/jawata/spi/lang/ references");
    }
}
