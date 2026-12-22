package org.jawata.mcp;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A third-party package that org.jawata.mcp's sources use must be named in its Import-Package.
 *
 * <p>The sibling check {@link EveryCrossBundlePackageIsImportedTest} judges only org.jawata
 * packages, and says why: third-party packages reach a bundle through the platform, and a
 * missing one was assumed to fail at build time. It does not: a class of the bundle that names
 * a jackson type the manifest does not import builds, passes every test in the fragment suite
 * (the fragment shares its host's classloader), and fails only at boot with
 * {@code NoClassDefFoundError}. This class judges the one bundle whose sources use jackson,
 * org.jawata.mcp, and nothing else.
 *
 * <p>The package of a used name is the segments before the first segment that starts with a
 * capital letter, so a nested type maps to its package. Comments and string literals are blanked
 * with {@link EveryCrossBundlePackageIsImportedTest#codeOnly(String)} before the scan.
 */
class EveryThirdPartyPackageIsImportedTest {

    private static final String BUNDLE = "org.jawata.mcp";
    private static final String JACKSON = "com.fasterxml.jackson.";
    private static final Pattern USE = Pattern.compile("\\b(com\\.fasterxml\\.jackson\\.[a-zA-Z0-9_.]+)");

    /** The package of a used name: the segments before the first segment starting with a capital letter. */
    static String packageOf(String name) {
        StringBuilder pkg = new StringBuilder();
        for (String segment : name.split("\\.")) {
            if (!segment.isEmpty() && Character.isUpperCase(segment.charAt(0))) {
                break;
            }
            if (pkg.length() > 0) {
                pkg.append('.');
            }
            pkg.append(segment);
        }
        return pkg.toString();
    }

    /** The packages referenced and not imported: the rule, as a pure function. */
    static Set<String> missingFrom(Set<String> referenced, Set<String> imported) {
        Set<String> missing = new TreeSet<>(referenced);
        missing.removeAll(imported);
        return missing;
    }

    /** The jackson packages named in an OSGi header: each clause's name before its first ';', a quoted comma does not split. */
    static Set<String> jacksonPackagesIn(String header) {
        Set<String> names = new LinkedHashSet<>();
        if (header == null) {
            return names;
        }
        StringBuilder clause = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i <= header.length(); i++) {
            char c = i < header.length() ? header.charAt(i) : ',';
            if (c == '"') {
                quoted = !quoted;
            }
            if (c == ',' && !quoted) {
                String name = clause.toString().split(";")[0].trim();
                if (name.startsWith(JACKSON)) {
                    names.add(name);
                }
                clause.setLength(0);
            } else {
                clause.append(c);
            }
        }
        return names;
    }

    /** The jackson packages the sources under {@code src} use, by import or by a fully-qualified name. */
    static Set<String> jacksonPackagesUsedIn(Path src) throws IOException {
        Set<String> found = new TreeSet<>();
        if (!Files.isDirectory(src)) {
            return found;
        }
        try (Stream<Path> files = Files.walk(src)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String code = EveryCrossBundlePackageIsImportedTest.codeOnly(
                        Files.readString(file, StandardCharsets.UTF_8));
                Matcher m = USE.matcher(code);
                while (m.find()) {
                    String pkg = packageOf(m.group(1));
                    if (!pkg.isEmpty()) {
                        found.add(pkg);
                    }
                }
            }
        }
        return found;
    }

    @Test
    @DisplayName("the package of a used name is the segments before the first capitalised one")
    void packageOfTakesTheSegmentsBeforeTheType() {
        assertEquals("com.fasterxml.jackson.core.type",
                packageOf("com.fasterxml.jackson.core.type.TypeReference"));
        assertEquals("com.fasterxml.jackson.databind.node",
                packageOf("com.fasterxml.jackson.databind.node.ObjectNode.Inner"));
    }

    @Test
    @DisplayName("the rule itself: only a referenced package that is not imported is missing, with an empty-import control")
    void thePredicateDiscriminates() {
        Set<String> referenced = Set.of("com.fasterxml.jackson.core.type", "com.fasterxml.jackson.databind");
        assertEquals(Set.of("com.fasterxml.jackson.core.type"),
                missingFrom(referenced, Set.of("com.fasterxml.jackson.databind")));
        // CONTROL: with nothing imported, every referenced package is missing, so the assertion above is not trivially empty.
        assertEquals(referenced, missingFrom(referenced, Set.of()));
    }

    @Test
    @DisplayName("proof of life: the scan of org.jawata.mcp/src finds at least databind and databind.node")
    void theScanFindsWhatTheSourcesUse() throws IOException {
        Path repo = EveryCrossBundlePackageIsImportedTest.repoRoot();
        Set<String> used = jacksonPackagesUsedIn(repo.resolve(BUNDLE).resolve("src"));
        assertTrue(used.containsAll(List.of("com.fasterxml.jackson.databind", "com.fasterxml.jackson.databind.node")),
                "PROOF OF LIFE: the scan of " + BUNDLE + "/src found " + used
                        + " — a scan that finds nothing would make the real check below pass without reading a source");
    }

    @Test
    @DisplayName("the real check: every jackson package org.jawata.mcp uses is named in its Import-Package")
    void everyJacksonPackageUsedIsImported() throws Exception {
        Path repo = EveryCrossBundlePackageIsImportedTest.repoRoot();
        Path manifestPath = repo.resolve(BUNDLE).resolve("META-INF/MANIFEST.MF");
        Manifest manifest;
        try (InputStream in = Files.newInputStream(manifestPath)) {
            manifest = new Manifest(in);
        }
        Set<String> imported = jacksonPackagesIn(manifest.getMainAttributes().getValue("Import-Package"));
        Set<String> used = jacksonPackagesUsedIn(repo.resolve(BUNDLE).resolve("src"));
        Set<String> missing = missingFrom(used, imported);
        assertTrue(missing.isEmpty(),
                BUNDLE + "'s sources use " + missing + " from com.fasterxml.jackson, and its Import-Package in "
                        + manifestPath + " does not name " + (missing.size() == 1 ? "it" : "them")
                        + ". Add each to Import-Package in that manifest, then run mvn clean: a manifest-only edit"
                        + " does not rebuild the jar, so the fix would ship stale.");
    }
}
