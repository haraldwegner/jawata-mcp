package org.jawata.mcp;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.Manifest;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every OSGi component descriptor of org.jawata.mcp must be named in its Service-Component header.
 *
 * <p>A descriptor that is shipped in OSGI-INF but not named in the manifest header is never
 * started: the engine's face does not answer, and nothing fails at build time. The screens face
 * lost its header entry in a merge resolution and went unnoticed until the studio got a 404.
 * This check reads the manifest and the descriptor folder and names each descriptor the header
 * leaves out.
 */
class EveryComponentDescriptorIsNamedInTheManifestTest {

    private static final String BUNDLE = "org.jawata.mcp";
    private static final String HEADER = "Service-Component";
    private static final String FOLDER = "OSGI-INF";

    @Test
    @DisplayName("every descriptor in OSGI-INF is named in the Service-Component header")
    void everyDescriptorIsNamedInTheHeader() throws IOException {
        Path bundle = EveryCrossBundlePackageIsImportedTest.repoRoot().resolve(BUNDLE);
        Set<String> descriptors = descriptorNames(bundle.resolve("resources").resolve(FOLDER));
        Set<String> named = headerEntries(manifestHeader(bundle.resolve("META-INF").resolve("MANIFEST.MF")));
        List<String> missing = missingFrom(descriptors, named);
        assertTrue(missing.isEmpty(),
            "Service-Component of " + BUNDLE + " does not name: " + missing);
    }

    @Test
    @DisplayName("the check reads real inputs: at least 5 descriptors and at least 4 header entries")
    void proofOfLife() throws IOException {
        Path bundle = EveryCrossBundlePackageIsImportedTest.repoRoot().resolve(BUNDLE);
        Set<String> descriptors = descriptorNames(bundle.resolve("resources").resolve(FOLDER));
        Set<String> named = headerEntries(manifestHeader(bundle.resolve("META-INF").resolve("MANIFEST.MF")));
        assertTrue(descriptors.size() >= 5, "descriptors found: " + descriptors);
        assertTrue(named.size() >= 4, "header entries found: " + named);
    }

    @Test
    @DisplayName("the rule names exactly the one descriptor a four-entry header leaves out")
    void ruleNamesTheMissingDescriptorOnly() {
        Set<String> five = new TreeSet<>(List.of(
            "org.jawata.mcp.java.JavaProvider.xml",
            "org.jawata.mcp.agent.AgentFace.xml",
            "org.jawata.mcp.java.lsp.LspFace.xml",
            "org.jawata.mcp.java.dap.DapFace.xml",
            "org.jawata.mcp.screens.ScreensFace.xml"));
        String fourEntries = "OSGI-INF/org.jawata.mcp.java.JavaProvider.xml,"
            + "OSGI-INF/org.jawata.mcp.agent.AgentFace.xml,"
            + "OSGI-INF/org.jawata.mcp.java.lsp.LspFace.xml,"
            + "OSGI-INF/org.jawata.mcp.java.dap.DapFace.xml";
        assertEquals(List.of("OSGI-INF/org.jawata.mcp.screens.ScreensFace.xml"),
            missingFrom(five, headerEntries(fourEntries)));
        assertEquals(List.of(),
            missingFrom(five, headerEntries(fourEntries + ",OSGI-INF/org.jawata.mcp.screens.ScreensFace.xml")));
    }

    /** The names of the .xml files in a folder, without their folder. */
    static Set<String> descriptorNames(Path folder) throws IOException {
        Set<String> names = new TreeSet<>();
        try (Stream<Path> files = Files.list(folder)) {
            files.filter(Files::isRegularFile)
                .map(p -> p.getFileName().toString())
                .filter(n -> n.endsWith(".xml"))
                .forEach(names::add);
        }
        return names;
    }

    /** The Service-Component header of a manifest, its continuation lines joined; null if absent. */
    static String manifestHeader(Path manifest) throws IOException {
        try (InputStream in = Files.newInputStream(manifest)) {
            return new Manifest(in).getMainAttributes().getValue(HEADER);
        }
    }

    /** The comma-separated entries of a header value, trimmed; empty for a null header. */
    static Set<String> headerEntries(String header) {
        Set<String> entries = new TreeSet<>();
        if (header == null) {
            return entries;
        }
        for (String part : header.split(",")) {
            String entry = part.trim();
            if (!entry.isEmpty()) {
                entries.add(entry);
            }
        }
        return entries;
    }

    /** The rule: each descriptor name whose OSGI-INF/ entry the header does not name. */
    static List<String> missingFrom(Set<String> descriptorNames, Set<String> headerEntries) {
        List<String> missing = new ArrayList<>();
        for (String name : descriptorNames) {
            String entry = FOLDER + "/" + name;
            if (!headerEntries.contains(entry)) {
                missing.add(entry);
            }
        }
        return missing;
    }
}
