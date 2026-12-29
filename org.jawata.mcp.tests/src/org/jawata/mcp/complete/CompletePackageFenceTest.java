package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.jawata.mcp.catalogue.RepoFiles;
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
        "org.jawata.mcp.complete.NextWords",
        "org.jawata.mcp.complete.RankedWords",
        "org.jawata.mcp.complete.ByteLevelBpe",
        "org.jawata.mcp.complete.ByteLevelBpe$1",
        "org.jawata.mcp.complete.CompletionModel",
        "org.jawata.mcp.complete.Gpt2LogitSource",
        "org.jawata.mcp.complete.Gpt2LogitSource$Block",
        "org.jawata.mcp.complete.LogitSource",
        "org.jawata.mcp.complete.ModelWords",
        "org.jawata.mcp.complete.ModelWords$1",
        "org.jawata.mcp.complete.ModelWords$Phrase",
        "org.jawata.mcp.complete.ModelWords$Scored",
        "org.jawata.mcp.complete.CompletionModelSlot");

    private static PackageFence fence() {
        return new PackageFence("org/jawata/", List.of(PACKAGE,
            "org/jawata/mcp/embed/CompletionWeights",
            "org/jawata/mcp/embed/Linear",
            "org/jawata/mcp/embed/LayerNorm",
            "org/jawata/mcp/embed/Activation",
            "org/jawata/mcp/embed/MatMul",
            "org/jawata/mcp/embed/MatMuls"));
    }

    @Test
    void theClassListHoldsEveryClassOfThePackage() {
        assertEquals(19, CLASSES.size());
    }

    /**
     * The negative control: EmbeddingService, a production class outside the package, references
     * MiniLmEmbedder, which the allow-list does not allow, so the fence must name it.
     */
    @Test
    void theFenceSeesAMiniLmEmbedderReference() {
        byte[] bytes = bytesOf("org/jawata/mcp/knowledge/EmbeddingService");
        assertNotNull(bytes, "EmbeddingService must be on the test classpath");
        List<String> foreign = fence().foreignReferences(bytes);
        assertTrue(foreign.contains("org/jawata/mcp/embed/MiniLmEmbedder"),
            "the fence did not name MiniLmEmbedder: " + foreign);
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

    /** Where the engine bundle's main classes land, repo-relative (the same output the catalogue reach test reads for its module). */
    private static final String ENGINE_OUTPUT = "build/mcp/target/classes";

    private static final String DOOR = "org/jawata/mcp/agent/CompletionDoor";

    /** Every compiled main class of the engine bundle outside the package, as internal names, nested and anonymous ones included. */
    private static List<String> engineClassesOutsideThePackage() {
        Path classes = RepoFiles.sourceOf(ENGINE_OUTPUT);
        assertNotNull(classes, "could not find the engine's compiled output at " + ENGINE_OUTPUT + ": the scan would be vacuous");
        Path root = classes.resolve("org/jawata/mcp");
        List<String> out = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.filter(f -> f.toString().endsWith(".class")).sorted().toList()) {
                String rel = classes.relativize(p).toString().replace(File.separatorChar, '/');
                String internal = rel.substring(0, rel.length() - ".class".length());
                if (!internal.startsWith(PACKAGE)) {
                    out.add(internal);
                }
            }
        } catch (IOException e) {
            throw new AssertionError("could not enumerate the engine's classes under " + root, e);
        }
        return List.copyOf(out);
    }

    private static byte[] bytesOf(String internalName) {
        return PackageFence.classBytes(internalName.replace('/', '.'));
    }

    @Test
    void theEnginePopulationIsNotEmptyAndHoldsTheDoor() {
        List<String> classes = engineClassesOutsideThePackage();
        assertTrue(classes.size() > 100, "the engine population was " + classes.size());
        assertTrue(classes.contains(DOOR), "the door is among the engine's classes");
    }

    @Test
    void noClassOutsideThePackageRefersToItExceptTheDoor() {
        PackageFence reach = new PackageFence(PACKAGE, List.of());
        List<String> offenders = new ArrayList<>();
        for (String internal : engineClassesOutsideThePackage()) {
            byte[] bytes = bytesOf(internal);
            assertNotNull(bytes, "class must be on the test classpath: " + internal);
            boolean door = internal.equals(DOOR) || internal.startsWith(DOOR + "$");
            if (!door && !reach.foreignReferences(bytes).isEmpty()) {
                offenders.add(internal + " refers to " + reach.foreignReferences(bytes));
            }
        }
        assertTrue(offenders.isEmpty(), "only CompletionDoor may refer to the package: " + offenders);
    }

    @Test
    void thePositiveControlSeesTheDoorsReferenceToThePackage() {
        PackageFence reach = new PackageFence(PACKAGE, List.of());
        byte[] door = bytesOf(DOOR);
        assertNotNull(door, "the door must be on the test classpath");
        List<String> referred = reach.foreignReferences(door);
        assertTrue(referred.stream().anyMatch(name -> name.equals(PACKAGE + "NextWords")), "the scanner reports the door's reference: " + referred);
    }

    @Test
    void thePositiveControlSaysForeignForATranscriptStoreReference() {
        byte[] text = "org/jawata/mcp/knowledge/TranscriptStore".getBytes(StandardCharsets.ISO_8859_1);
        assertEquals(List.of("org/jawata/mcp/knowledge/TranscriptStore"), fence().foreignReferences(text));
    }
}
