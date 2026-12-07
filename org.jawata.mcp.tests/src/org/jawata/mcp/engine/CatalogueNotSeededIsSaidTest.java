package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

import org.jawata.mcp.ResidentDegradationTestHooks;
import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.knowledge.CatalogueOrigin;
import org.jawata.mcp.knowledge.CatalogueSources;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.H2StoreTestHooks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 28h-bugfixes 2b_0 S2 (b) (ledger 28hb-61): when the knowledge store does not answer while the engine seeds the catalogues, the
 * engine says which catalogue was not seeded and why, and goes on starting. {@code StoreCallersRefuseByNameTest} holds that the
 * seeder throws the store's own error; nothing held that the engine, which catches it, writes it down rather than swallowing it.
 */
class CatalogueNotSeededIsSaidTest {

    private static final String NOT_ANSWERING = "the store did not answer within 10 seconds";

    @TempDir
    Path scratch;

    private JawataEngine engine;
    private H2ExperienceStore stuck;
    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void cleanUp() {
        release.countDown();
        if (stuck != null) {
            H2StoreTestHooks.answerAgain(stuck);
            stuck.close();
        }
        if (engine != null) {
            engine.stop();
        }
        EngineEnvironment.hostedBy(null, null);
        EngineState.current().reset();
        ResidentDegradationTestHooks.clear();
        org.jawata.mcp.knowledge.EmbeddingServiceTestHooks.forgetTheSharedService();
    }

    @Test
    @DisplayName("a store that does not answer at seeding: every catalogue is named as not seeded, with the store's own error, and the start goes on")
    void aCatalogueThatWasNotSeededIsNamed() {
        engine = JawataEngine.assemble(new FakeHost(scratch.resolve("engine"), Map.of(
            SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true")));
        stuck = H2ExperienceStore.openMemory();
        H2StoreTestHooks.holdPooledReads(stuck, release);

        PrintStream originalErr = System.err;
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
        try {
            engine.seedCatalogue(stuck);
        } finally {
            System.setErr(originalErr);
        }

        String said = err.toString(StandardCharsets.UTF_8);
        for (CatalogueOrigin origin : CatalogueSources.all()) {
            assertTrue(said.contains("Catalogue namespace '" + origin.namespace() + "' NOT seeded"),
                "the engine did not say that catalogue " + origin.namespace() + " was not seeded; it said: " + said);
        }
        assertTrue(said.contains(NOT_ANSWERING), "the warning does not carry the store's own error; it said: " + said);
    }
}
