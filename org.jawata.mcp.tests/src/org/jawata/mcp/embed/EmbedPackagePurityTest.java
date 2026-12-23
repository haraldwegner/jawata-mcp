package org.jawata.mcp.embed;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.tests.support.PackageFence;
import org.junit.jupiter.api.Test;

/**
 * Sprint 27 D1 — the {@code embed} package must stay PURE: it may depend on the
 * JDK and on nothing else in jawata.
 *
 * <p>Purity is a load-bearing architectural claim, not tidiness. The dependency
 * direction {@code embed ← knowledge ← learn ← tools} is what lets the embedder
 * be tested, reasoned about and replaced in isolation, and what keeps a model
 * swap from reaching into the store or the choke. A single convenience import
 * would quietly invert it, so the rule is asserted rather than documented.</p>
 *
 * <p>The check reads the compiled CLASS FILES rather than the sources: a class
 * file's constant pool names every type the class actually references,
 * including ones used only inside method bodies, which an import-scan of the
 * source would miss entirely.</p>
 */
class EmbedPackagePurityTest {

    private static final String[] EMBED_CLASSES = {
        "org.jawata.mcp.embed.WordPieceTokenizer",
        "org.jawata.mcp.embed.MatMul",
        "org.jawata.mcp.embed.ScalarMatMul",
        "org.jawata.mcp.embed.MatMuls",
        // VectorApiMatMul IS included even though it is only LINKABLE on a JVM
        // launched with the incubator module: this check reads the class file
        // as a resource and never loads the class, so its bytes are inspectable
        // on any JVM. Excluding it would have left the one backend most likely
        // to reach for a shortcut unchecked.
        "org.jawata.mcp.embed.VectorApiMatMul",
        "org.jawata.mcp.embed.SafeTensors",
        "org.jawata.mcp.embed.EmbedderIdentity",
        "org.jawata.mcp.embed.MiniLmEmbedder",
    };

    @Test
    void no_embed_class_references_any_other_jawata_package() throws Exception {
        Map<String, List<String>> violations = new LinkedHashMap<>();
        for (String fqn : EMBED_CLASSES) {
            byte[] bytes = PackageFence.classBytes(fqn);
            assertNotNull(bytes, "class must be on the test classpath: " + fqn);
            List<String> bad = new PackageFence("org/jawata/", List.of("org/jawata/mcp/embed/")).foreignReferences(bytes);
            if (!bad.isEmpty()) {
                violations.put(fqn, bad);
            }
        }
        assertTrue(violations.isEmpty(),
            "the embed package must depend on nothing else in jawata, but found: " + violations);
    }

    @Test
    void the_purity_check_can_actually_fail() {
        // A check that cannot fail proves nothing. This class itself lives in
        // the embed PACKAGE but is a test and does reference other jawata code
        // via the classes under test - so scanning a known-impure class must
        // report something. Here we use a store class as the positive control.
        byte[] bytes = PackageFence.classBytes("org.jawata.mcp.knowledge.ExperienceRetrieval");
        // Deliberately NOT a silent skip. A control that quietly opts out when
        // it cannot find its subject turns the gate above into a test that can
        // only pass - the exact shape of hollow gate this project has been
        // burned by. If the control cannot run, the checkpoint must know.
        assertNotNull(bytes, "purity CONTROL could not load its subject class; "
            + "the purity assertion above would be unverified");
        // THE SUBJECT'S OWN NAME IS EXCLUDED, and leaving it in made this control VACUOUS.
        // `org/jawata/mcp/knowledge/ExperienceRetrieval` is in every copy of that class's own
        // file and is not in `org/jawata/mcp/embed/`, so the rule reported it as foreign: this
        // assertion passed on the subject's own name and would have passed with every genuine
        // cross-package reference deleted. It proved the scanner emits a token, not that it
        // detects a foreign package.
        //
        // Found by a C8 audit on this file's own COPY — the catalogue fence the architecture
        // instructed to be built from this mechanism — and closed here as a class rather than
        // only there, because copying the mechanism faithfully had copied the hole.
        //
        // MEASURED ON THE ARTIFACT THIS TEST ACTUALLY LOADS: under this rule the subject
        // carries THIRTY-ONE genuine foreign references beside its own name, so the control
        // stays green and becomes discriminating. Read off
        // build/dist/target/dist/bundles/org.jawata.mcp-4.3.3.jar, 53180 bytes.
        //
        // AND THE FIRST VERSION OF THIS SENTENCE SAID SIX, which a round-3 audit caught. Six is
        // what the same scan returns for
        // org.jawata.mcp/target/classes/.../ExperienceRetrieval.class — 16695 bytes, dated
        // 2026-07-12, a dormant PDE output directory that is on no suite's classpath. So the one
        // sentence justifying this repair's safety was measured against a three-month-old
        // artifact, under the word MEASURED, in a commit set that twice lectures on running new
        // test code against stale jars. The repair was sound; its proof was not taken.
        String ownName = "org/jawata/mcp/knowledge/ExperienceRetrieval";
        List<String> found = new PackageFence("org/jawata/", List.of("org/jawata/mcp/embed/")).foreignReferences(bytes).stream()
            .filter(r -> !r.startsWith(ownName))
            .toList();
        assertTrue(!found.isEmpty(),
            "the scanner must detect cross-package jawata references OTHER THAN the control "
            + "subject's own class name, otherwise the purity assertion above is vacuous");
        System.out.println("[EmbedPackagePurityTest] control saw " + found.size()
            + " foreign refs, e.g. " + found.get(0));
    }

}
