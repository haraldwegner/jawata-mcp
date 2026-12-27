package org.jawata.mcp.fence;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.jawata.cpp.CppProvider;
import org.junit.jupiter.api.Test;

/** The shared package fence: class bytes, constant-pool references, and a bundle's own classes. */
class PackageFenceTest {

    @Test
    void classBytesReadsAClassOfAnotherBundleAndAnswersNullForAMissingOne() {
        assertNotNull(PackageFence.classBytes("org.jawata.cpp.CppProvider"));
        assertNull(PackageFence.classBytes("org.jawata.cpp.NoSuchClassAnywhere"));
    }

    @Test
    void foreignReferencesFindsAnSpiReferenceAndNoJdtReferenceInCppProvider() {
        byte[] bytes = PackageFence.classBytes("org.jawata.cpp.CppProvider");
        assertFalse(PackageFence.foreignReferences(bytes, "org/jawata/spi/lang/").isEmpty(),
            "CppProvider implements the LanguageProvider contract, so its pool names org/jawata/spi/lang/");
        assertTrue(PackageFence.foreignReferences(bytes, "org/eclipse/jdt/").isEmpty(),
            "CppProvider must name no org/eclipse/jdt/ type");
    }

    @Test
    void classesOfBundleListsTheCppBundleOwnClassesOnlyNotTheFragmentsOnes() {
        List<String> names = PackageFence.classesOfBundle(CppProvider.class);
        assertTrue(names.contains("org.jawata.cpp.CppProvider"), "the bundle holds CppProvider: " + names);
        assertTrue(names.contains("org.jawata.cpp.CppBuildVerdict"), "the bundle holds CppBuildVerdict");
        assertTrue(names.contains("org.jawata.cpp.CppChangePaths"), "the bundle holds CppChangePaths");
        assertTrue(names.contains("org.jawata.cpp.CppSymbolAnchors"), "the bundle holds CppSymbolAnchors");
        for (String name : names) {
            assertFalse(name.endsWith("CppProviderTest"),
                "a test fragment's class is not the bundle's own: " + name);
        }
    }
}
