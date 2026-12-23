package org.jawata.mcp.catalogue;

import org.jawata.mcp.tests.support.PackageFence;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * C8's clause, verbatim: <i>a test proves the module cannot reach a language engine</i>.
 *
 * <h2>jawata-duplicate: this IS {@code EmbedPackagePurityTest}'s mechanism, as instructed</h2>
 *
 * <p>{@code ARCHITECTURE-principal-and-verticals.md} says it five times (lines 162, 212, 387,
 * 442, 475): <i>"a purity test per fenced bundle, each a copy of {@code EmbedPackagePurityTest}'s
 * mechanism — read the compiled <b>class files'</b> constant pool rather than the imports,
 * because a constant pool names every type a method body touches, which an import scan misses —
 * and each carrying the same positive control."</i> So this is deliberately a second
 * implementation of one idea, per fence, which is what the architecture asked for.</p>
 *
 * <p><b>The first version of this file was an import scan, and a C8 audit was right to refuse
 * it.</b> Three ways it was weaker than this, each measured rather than argued:</p>
 *
 * <ol>
 *   <li>a <b>fully-qualified reference in a method body</b> needs no import line, and the
 *       catalogue's own sibling writes exactly that idiom one file over
 *       ({@code JavaEngineCoverage} spells {@code org.jawata.catalogue.Catalogue.byKey(...)}
 *       in full);</li>
 *   <li><b>{@code import static}</b> escaped it — {@code startsWith("import org.jawata.mcp.")}
 *       is false of {@code import static org.jawata.mcp.…}, confirmed by running the predicate;</li>
 *   <li>its compensating pom check read <b>one file's text</b> and could not see a
 *       {@code <dependencies>} block <b>inherited from the parent</b>, which would put JDT on
 *       this module's compile classpath while leaving the child pom clean. That check is
 *       retired here: the artifact scan is immune to inheritance by construction, because it
 *       reads what was actually compiled.</li>
 * </ol>
 *
 * <h2>A WHITELIST, which is the one change from the precedent</h2>
 *
 * <p>{@code EmbedPackagePurityTest} denies {@code org/jawata/} minus its own package. This
 * allows {@code java/} and {@code org/jawata/catalogue/} and denies everything else — so a
 * sixth third-party dependency is a violation by default rather than by being remembered. The
 * import scan it replaces had a five-prefix deny-list, and this file's own neighbour records
 * why that fails: <i>a policy expressed as names fails open the day one is added, because no
 * reference-updating refactoring touches a string literal.</i> A whitelist cannot fail open.</p>
 *
 * <h2>What it cannot see, stated rather than left to be found</h2>
 *
 * <p>The population is every CLASS FILE the module compiles to, so a nested or anonymous type is
 * scanned like any other. It read the source files until a C8 audit named that hole — a file path
 * maps to one name, so a {@code Foo$Bar.class} was compiled and never opened while the count
 * assertion still read 5. Measured when it was changed: five class files against five sources,
 * so the hole was latent rather than live.</p>
 *
 * <p>What remains outside it: a type the module loads REFLECTIVELY by a name it computes would
 * not appear in any constant pool, and no bytecode scan can see that. The module has no
 * reflection today and the manifest check below is the second fence — a reflective load still
 * needs the package resolved at runtime, which an empty {@code Import-Package} refuses.</p>
 */
class TheCatalogueCannotReachAnEngineTest {

    private static final String MODULE = "org.jawata.catalogue";

    /** The internal-name prefixes a shared table may reference. Everything else is a violation. */
    private static final List<String> ALLOWED = List.of(
            "java/",
            "org/jawata/catalogue/");

    /** The shared package fence over the whole constant pool: nothing outside {@link #ALLOWED}. */
    private static final PackageFence FENCE = new PackageFence("", ALLOWED);

    /**
     * The known-impure class the two controls below are run against.
     *
     * <p>It is the catalogue's own sibling one package over, so it is the honest subject: it
     * declares against the shared table and reaches a Java engine to do it, which is exactly what
     * a catalogue class may not do.</p>
     */
    private static final String CONTROL = "org.jawata.mcp.java.JavaEngineCoverage";

    /**
     * Where the module's classes land, repo-relative.
     *
     * <p>The build lays the reactor's output out under {@code build/}, which is why this is not
     * {@code <module>/target}. Resolved through {@link RepoFiles}, the same mechanism this
     * package uses for every other committed artifact it has to find from a runner whose working
     * directory is not the repository root.</p>
     */
    private static final String COMPILED_OUTPUT = "build/catalogue/target/classes";

    @Test
    @DisplayName("no compiled catalogue class references anything but the JDK and itself")
    void noCompiledClassReachesAnEngine() {
        List<String> classes = moduleClasses();
        // PROOF OF LIFE: with an empty population every violation map below is empty and this
        // whole check certifies a module it never read.
        assertFalse(classes.isEmpty(), "derived no classes from " + COMPILED_OUTPUT);

        Map<String, List<String>> violations = new LinkedHashMap<>();
        for (String fqn : classes) {
            byte[] bytes = PackageFence.classBytes(fqn);
            assertNotNull(bytes, "class must be on the test classpath: " + fqn);
            List<String> bad = FENCE.foreignReferences(bytes);
            if (!bad.isEmpty()) {
                violations.put(fqn, bad);
            }
        }
        assertAll(
                () -> assertEquals(
                        Map.of(),
                        violations,
                        "the shared catalogue references something outside the JDK and itself."
                                + " The whole point of promoting this table out of the test tree"
                                + " is that a second language can declare against it; a row that"
                                + " needs a Java engine to be read is Java's table again"),
                () -> assertEquals(
                        5,
                        classes.size(),
                        "the module's COMPILED type count moved. That is not a failure in itself"
                                + " — but a new type is a new chance to reach an engine, and this"
                                + " number is the one thing a drifting population cannot fake:"
                                + " " + classes));
    }

    @Test
    @DisplayName("the scanner can actually fail — a known-impure class must be reported")
    void thePurityCheckCanActuallyFail() {
        // A CHECK THAT CANNOT FAIL PROVES NOTHING, which is the precedent's own wording and the
        // half the import-scan version never had: gut its five-prefix list and all three of its
        // assertions still passed. This control is carried, not performed once by hand and
        // written into a commit message.
        byte[] bytes = PackageFence.classBytes(CONTROL);
        // Deliberately NOT a silent skip. A control that opts out when it cannot find its
        // subject turns the assertion above into one that can only pass.
        assertNotNull(
                bytes,
                "purity CONTROL could not load its subject class, so the assertion above is"
                        + " unverified rather than passing");
        // THE SUBJECT'S OWN NAME IS EXCLUDED, which is what a C8 audit refused the first version
        // over: `org/jawata/mcp/catalogue/JavaEngineCoverage` is in every copy of its own class
        // file and matches no allowed prefix, so this read as a pass with every engine reference
        // deleted.
        //
        // WHAT SURVIVES THE FILTER IS SIX: org/jawata/mcp/refactoring/RefactoringChangeCache,
        // org/jawata/mcp/tools/{AbstractTool,FrontDoor,RefactoringDoors},
        // org/jawata/core/IJdtService and org/jawata/mcp/knowledge/ExperienceStore — four
        // distinct prefixes, which is what the discriminating mutation has to whitelist.
        //
        // THIS COMMENT HAS BEEN WRONG TWICE AND THE SECOND TIME IS THE INSTRUCTIVE ONE. It first
        // named FIVE, omitting exactly the two that make the prefix count four rather than two —
        // reproducing as prose the incompleteness that had made the first mutation attempt a
        // false negative. Corrected to SEVEN including OperationRegistry... in the very commit
        // that DELETED the reference to it, by removing the dead registry parameter from the
        // subject. So a sentence whose whole point was "measured on the shipped class rather
        // than listed from memory" was listed from memory of a class the same commit changed.
        //
        // The rule that would have caught both: a count about an artifact is re-taken AFTER the
        // edit that changes the artifact, not before it and not from the sentence it replaces.
        //
        // One of the SIX is a STORE rather than an engine, so the assertion message below is
        // narrower than the needle: what the fence forbids is any reference outside the JDK and
        // the catalogue itself, which is wider than "an engine" and is the property that makes
        // the table shareable.
        List<String> found = FENCE.foreignReferencesOf(bytes, CONTROL.replace('.', '/'));
        assertFalse(
                found.isEmpty(),
                "the scanner must report the engine references of a class that genuinely has"
                        + " them — JavaEngineCoverage reaches RefactoringDoors and the refactoring"
                        + " package by design — otherwise the purity assertion above is vacuous");
    }

    @Test
    @DisplayName("the scanner sees a type the import block does not name — the mechanism itself")
    void theScannerSeesWhatAnImportScanCannot() throws IOException {
        // REWRITTEN AFTER A C8 AUDIT, because the previous version's claim was false twice over
        // and its needle was satisfied by the subject's own class name.
        //
        //   - its DisplayName promised "a static import", and the subject has none: twelve
        //     imports, not one of them static;
        //   - its other promised shape, the fully-qualified body reference, is to
        //     org.jawata.catalogue.Catalogue — which the WHITELIST covers, so it can never
        //     appear in a disallowed list at all;
        //   - and `anyMatch(startsWith("org/jawata/mcp/"))` is true of
        //     `org/jawata/mcp/catalogue/JavaEngineCoverage`, the subject itself.
        //
        // The mechanism is still real and this is what demonstrates it, both halves measured:
        // the pool NAMES org/jawata/catalogue/Catalogue, and the source's import block does NOT
        // — it imports CatalogueRow and Refactorings only. So an import scan misses a type the
        // pool sees, on the real idiom, with nothing inferred.
        byte[] bytes = PackageFence.classBytes(CONTROL);
        assertNotNull(bytes, "the subject must be on the classpath");
        Path source = RepoFiles.sourceOf(
                "org.jawata.mcp/src/" + CONTROL.replace('.', '/') + ".java");
        assertNotNull(source, "the subject's source must be readable to check its import block");
        String text = Files.readString(source);
        List<String> pool = FENCE.allReferences(bytes);

        assertAll(
                // EXACT equality, not containment: `.../Catalogue` is a prefix of
                // `.../CatalogueRow`, so a substring test would be answered by the row type.
                () -> assertTrue(
                        pool.contains("org/jawata/catalogue/Catalogue"),
                        "the constant pool must name the type reached fully qualified in a method"
                                + " body, which is the whole reason this fence reads the pool;"
                                + " pool: " + pool),
                () -> assertFalse(
                        text.contains("import org.jawata.catalogue.Catalogue;"),
                        "the subject has gained an import for Catalogue, so an import scan would"
                                + " now see it too and this no longer demonstrates the difference"
                                + " — point it at a type that is still body-only"),
                // PROOF OF LIFE on the import half: the block is real and this test is reading
                // it, so the absence above is an absence rather than an unread file.
                () -> assertTrue(
                        text.contains("import org.jawata.catalogue.CatalogueRow;"),
                        "PROOF OF LIFE: the import block must be readable, or the assertion above"
                                + " is true of a file this test failed to find"));
    }

    @Test
    @DisplayName("the MANIFEST declares no Import-Package, so OSGi would refuse one at resolve time")
    void theManifestImportsNothing() throws IOException {
        // KEPT, where the pom text check was retired, and the difference is ownership. A bundle
        // descriptor is the contract between our jar and Equinox, which ships on someone else's
        // cadence — so a hand-maintained manifest is the persisted-schema case, not a guard over
        // a fact we own. The pom's effective model IS ours, and the artifact scan above reads
        // its outcome rather than its text.
        Path manifest = moduleRoot().resolve("META-INF/MANIFEST.MF");
        assertTrue(Files.exists(manifest), "looked for the module's manifest at " + manifest);
        String text = Files.readString(manifest);

        assertAll(
                () -> assertFalse(
                        text.contains("Import-Package"),
                        "the catalogue bundle has gained an Import-Package, so at resolve time a"
                                + " class could load from whatever happens to export it"),
                () -> assertFalse(
                        text.contains("Require-Bundle"),
                        "a Require-Bundle reaches a whole bundle rather than a package, which is"
                                + " the broader form of the same door"),
                () -> assertTrue(
                        text.contains("Export-Package: " + MODULE),
                        "PROOF OF LIFE: the bundle must still EXPORT its own package, or the two"
                                + " assertions above would be true of something useless"));
    }

    /**
     * Every type the module COMPILES TO — nested and anonymous ones included.
     *
     * <p>This derived the population from SOURCE FILES until a C8 audit named the hole: a file
     * path maps to exactly one name, so a nested or anonymous class is compiled to a
     * {@code Foo$Bar.class} that the population never reaches and the scan never opens — while
     * the count assertion beside it still read 5, which is the very case the old comment named
     * as its reason for existing. It counted FILES and its message claimed TYPES.</p>
     *
     * <p>The compiled set has no such gap: it IS what ships, {@code $} names and all. Measured
     * at the time of writing — five class files against five sources, so the hole was latent
     * rather than live, which is why nothing had failed.</p>
     *
     * <p>An ABSENT output directory FAILS rather than skips, for this file's own stated reason:
     * a control that opts out when it cannot find its subject turns the assertion it guards into
     * one that can only pass.</p>
     */
    private static List<String> moduleClasses() {
        Path classes = RepoFiles.sourceOf(COMPILED_OUTPUT);
        assertNotNull(
                classes,
                "could not find the catalogue module's compiled output at " + COMPILED_OUTPUT
                        + " — the population would be empty and every assertion over it vacuous");
        Path pkg = classes.resolve(MODULE.replace('.', '/'));
        List<String> out = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(pkg)) {
            for (Path p : walk.filter(f -> f.toString().endsWith(".class")).sorted().toList()) {
                String rel = classes.relativize(p).toString();
                out.add(rel.substring(0, rel.length() - ".class".length())
                        .replace(java.io.File.separatorChar, '.'));
            }
        } catch (IOException e) {
            throw new AssertionError("could not enumerate the module's classes under " + pkg, e);
        }
        return List.copyOf(out);
    }

    /** The module's own directory, found by walking up from wherever the runner started. */
    private static Path moduleRoot() {
        return RepoFiles.root().resolve(MODULE);
    }

}
