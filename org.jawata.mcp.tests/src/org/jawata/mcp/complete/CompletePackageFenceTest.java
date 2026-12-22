package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.jawata.mcp.tests.support.PackageFence;
import org.junit.jupiter.api.Test;

/**
 * The outward fence of the {@code complete} package (step 3.1, slice A): no class of the package
 * may reference a jawata name outside it. The list below holds every class of the package; a
 * class added later forces an edit here.
 */
class CompletePackageFenceTest {

    private static final String PACKAGE = "org/jawata/mcp/complete/";

    private static final List<String> CLASSES = List.of(
        "org.jawata.mcp.complete.NameFeed",
        "org.jawata.mcp.complete.HisMessages",
        "org.jawata.mcp.complete.WordSource",
        "org.jawata.mcp.complete.Dictionary",
        "org.jawata.mcp.complete.ProjectNames",
        "org.jawata.mcp.complete.HisWordCounts",
        "org.jawata.mcp.complete.NextWords");

    private static PackageFence fence() {
        return new PackageFence("org/jawata/", List.of(PACKAGE));
    }

    @Test
    void theClassListHoldsSevenClasses() {
        assertEquals(7, CLASSES.size());
    }

    @Test
    void everyListedClassLoadsAsBytes() {
        for (String fqn : CLASSES) {
            assertNotNull(PackageFence.classBytes(fqn), "class must be on the test classpath: " + fqn);
        }
    }

    @Test
    void noClassOfThePackageReferencesAJawataNameOutsideIt() {
        for (String fqn : CLASSES) {
            byte[] bytes = PackageFence.classBytes(fqn);
            assertNotNull(bytes, "class must be on the test classpath: " + fqn);
            List<String> foreign = fence().foreignReferencesOf(bytes, fqn.replace('.', '/'));
            assertTrue(foreign.isEmpty(), fqn + " refers to a jawata name outside the package: " + foreign);
        }
    }

    @Test
    void thePositiveControlSaysForeignForATranscriptStoreReference() {
        byte[] text = "org/jawata/mcp/knowledge/TranscriptStore".getBytes(StandardCharsets.ISO_8859_1);
        assertEquals(List.of("org/jawata/mcp/knowledge/TranscriptStore"), fence().foreignReferences(text));
    }
}
