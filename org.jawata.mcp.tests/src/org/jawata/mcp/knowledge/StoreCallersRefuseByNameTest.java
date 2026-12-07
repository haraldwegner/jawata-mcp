package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import org.jawata.mcp.knowledge.StoreReadLimit.StoreNotAnsweringException;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ExperienceTool;
import org.jawata.spi.lang.SymbolAnchors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h-bugfixes K10 (z191): the ten places that read the whole store and have no handling of their own for a store that does not answer
 * (the C2 audit of 2026-12-06 listed them). Out of each of them a store that does not answer must come as a refusal that names it, never
 * as an empty result, which would read as "nothing is there". One test per place, asked through the outermost door that takes a store a
 * test can supply: the {@code experience} tool where the place is behind one of its kinds, the class's own method where it is not.
 */
class StoreCallersRefuseByNameTest {

    private static final String NOT_ANSWERING = "the store did not answer within 10 seconds";
    private static final ObjectMapper JSON = new ObjectMapper();

    private H2ExperienceStore real;
    /** How many full reads the stand-in store was asked for, the refused ones included. */
    private final AtomicInteger fullReads = new AtomicInteger();

    @BeforeEach
    void open() {
        real = H2ExperienceStore.openMemory();
    }

    @AfterEach
    void close() {
        real.close();
    }

    /** A store that answers from the real one, except that its full read does not answer from the {@code from}-th one on. */
    private ExperienceStore notAnsweringFromRead(int from) {
        fullReads.set(0);
        return (ExperienceStore) Proxy.newProxyInstance(ExperienceStore.class.getClassLoader(), new Class<?>[] {ExperienceStore.class},
            (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) {
                    return switch (method.getName()) {
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == (args == null ? null : args[0]);
                        default -> "a store whose full read does not answer";
                    };
                }
                if ("all".equals(method.getName()) && fullReads.incrementAndGet() >= from) {
                    throw new StoreNotAnsweringException(NOT_ANSWERING);
                }
                try {
                    return method.invoke(real, args == null ? new Object[0] : args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            });
    }

    private static ToolResponse ask(ExperienceStore store, String kind, Consumer<ObjectNode> more) {
        ObjectNode args = JSON.createObjectNode().put("kind", kind);
        more.accept(args);
        return new ExperienceTool(() -> null, store).execute(args);
    }

    private static void assertRefusedByName(ToolResponse answered) {
        assertFalse(answered.isSuccess(), () -> "a store that did not answer came back as an answer: " + answered.getData());
        assertEquals("STORE_NOT_ANSWERING", answered.getError().getCode(), () -> String.valueOf(answered.getError()));
        assertTrue(answered.getError().getMessage().contains(NOT_ANSWERING), () -> answered.getError().getMessage());
    }

    @Test
    @DisplayName("K10 CatalogueSeeder#seed: seeding a catalogue over a store that does not answer throws the store's own error, and no count of rows seeded")
    void seedingACatalogue() {
        ExperienceStore stuck = notAnsweringFromRead(2);

        StoreNotAnsweringException refused = assertThrows(StoreNotAnsweringException.class,
            () -> CatalogueSeeder.seed(stuck, "catalogue:k10/", List.of(), -1, false, "k10", List.of("catalogue:k10-old/")));

        assertEquals(NOT_ANSWERING, refused.getMessage());
        assertEquals(2, fullReads.get(), "CONTROL: the read that was refused is the seeding's own, after the one for the old spellings");
    }

    @Test
    @DisplayName("K10 CatalogueSeeder#migrateRetiredPrefixes: clearing a catalogue's old spellings over a store that does not answer throws the store's own error")
    void clearingACataloguesOldSpellings() {
        ExperienceStore stuck = notAnsweringFromRead(1);

        StoreNotAnsweringException refused = assertThrows(StoreNotAnsweringException.class,
            () -> CatalogueSeeder.seed(stuck, "catalogue:k10/", List.of(), -1, false, "k10", List.of("catalogue:k10-old/")));

        assertEquals(NOT_ANSWERING, refused.getMessage());
        assertEquals(1, fullReads.get(), "CONTROL: the read that was refused is the first, the one for the old spellings");
    }

    @Test
    @DisplayName("K10 ExperienceMaintenance#refresh: the refresh kind is refused by name, and the refresh after a load reports the error and no counts")
    void refreshing() {
        assertRefusedByName(ask(notAnsweringFromRead(1), "refresh", args -> { }));

        Map<String, Object> afterALoad = new ExperienceTool(() -> null, notAnsweringFromRead(1)).autoRefresh();

        assertTrue(String.valueOf(afterALoad.get("error")).contains(NOT_ANSWERING), afterALoad::toString);
        assertEquals(1, afterALoad.size(), "the report of a refresh that read nothing carries counts: " + afterALoad);
    }

    @Test
    @DisplayName("K10 ExperienceMaintenance#backfillAutoAnchors: anchoring the unanchored entries over a store that does not answer throws the store's own error, and no report of zero checked")
    void anchoringTheUnanchored() {
        SymbolAnchors anchors = new SymbolAnchors() {
            @Override
            public Optional<String> anchorFor(String freeText) {
                return Optional.empty();
            }

            @Override
            public Map<String, Object> pointer(String symbol) {
                return Map.of("symbol", symbol);
            }
        };
        ExperienceMaintenance maintenance = new ExperienceMaintenance(notAnsweringFromRead(1), fqn -> null, List::of, () -> anchors);

        StoreNotAnsweringException refused = assertThrows(StoreNotAnsweringException.class, maintenance::backfillAutoAnchors);

        assertEquals(NOT_ANSWERING, refused.getMessage());
    }

    @Test
    @DisplayName("K10 ExperienceMaintenance#dedup: the dedup kind over a store that does not answer is refused by name, and reports no empty list of groups")
    void lookingForDuplicates() {
        assertRefusedByName(ask(notAnsweringFromRead(1), "dedup", args -> { }));
        assertRefusedByName(ask(notAnsweringFromRead(1), "dedup", args -> args.put("confirm", true)));
    }

    @Test
    @DisplayName("K10 StoreCorpus#build: the snapshot recall ranks over is not built from a store that does not answer, and a recall says so")
    void buildingTheSnapshotRecallReads() {
        StoreNotAnsweringException refused = assertThrows(StoreNotAnsweringException.class, () -> StoreCorpus.of(notAnsweringFromRead(1)));
        assertEquals(NOT_ANSWERING, refused.getMessage());

        ToolResponse recalled = ask(notAnsweringFromRead(1), "recall", args -> args.put("lane", "experience").put("symptom", "the store does not answer"));

        String said = recalled.isSuccess() ? String.valueOf(recalled.getData()) : String.valueOf(recalled.getError());
        assertTrue(said.contains("NOT consulted") || said.contains(NOT_ANSWERING), "a recall over a store that did not answer does not say so: " + said);
    }

    @Test
    @DisplayName("K10 FormMigration#run: migrate_form over a store that does not answer is refused by name, as a dry run and as the write")
    void migratingTheForm() {
        assertRefusedByName(ask(notAnsweringFromRead(1), "migrate_form", args -> { }));
        assertRefusedByName(ask(notAnsweringFromRead(1), "migrate_form", args -> args.put("confirm", true)));
    }

    @Test
    @DisplayName("K10 StoreQuality#scan: the quality scan's own read of a store that does not answer throws the store's own error, and no report of zero findings")
    void scanningTheQuality() {
        // Asked at the class and not through review_sweep: that kind reads the usage ledger first, which needs a real database behind
        // the store, so a stand-in store never reaches the scan there.
        ExperienceStore stuck = notAnsweringFromRead(2);

        StoreNotAnsweringException refused = assertThrows(StoreNotAnsweringException.class, () -> StoreQuality.scan(stuck, 10));

        assertEquals(NOT_ANSWERING, refused.getMessage());
        assertEquals(2, fullReads.get(), "CONTROL: the read that was refused is the scan's own, after the migration plan's");
    }

    @Test
    @DisplayName("2b_0 S2 (b) review_sweep: the sweep over a real store whose reads do not answer is refused by name, and no report of zero findings")
    void sweepingForReview() {
        // The whole kind, over the real database with every pooled read held: the usage ledger it reads first is served by the same
        // store, which a stand-in store cannot do (scanningTheQuality above).
        CountDownLatch release = new CountDownLatch(1);
        H2StoreTestHooks.holdPooledReads(real, release);
        try {
            assertRefusedByName(ask(real, "review_sweep", args -> { }));
        } finally {
            release.countDown();
            H2StoreTestHooks.answerAgain(real);
        }
    }

    @Test
    @DisplayName("K10 ExperienceTool#wipeAndImport: wipe_and_import over a store that does not answer is refused by name and removes nothing")
    void wipingAndImporting(@TempDir Path stories) {
        real.put(ExperienceEntry.of(SymbolFact.of("lesson", "a recorded lesson no file can restore", Confidence.MEDIUM).build())
            .status(ExperienceEntry.ACCEPTED).build());

        ToolResponse answered = ask(notAnsweringFromRead(1), "wipe_and_import", args -> args.put("confirm", true).put("path", stories.toString()));

        assertRefusedByName(answered);
        assertEquals(1L, real.count(), "the refused rebuild removed a row");
        assertTrue(real.tombstonedRefs().isEmpty(), () -> "the refused rebuild marked sources as removed: " + real.tombstonedRefs());
    }

    @Test
    @DisplayName("K10 RecoveringExperienceStore#all: the fallback store's full read that does not answer throws the store's own error after the limit, and no empty list")
    void theFallbackStoresFullRead() {
        RecoveringExperienceStore recovering = new RecoveringExperienceStore("K10: a store that could not be opened", () -> {
            throw new IllegalStateException("still not open");
        }, 60_000);
        H2ExperienceStore fallback = (H2ExperienceStore) recovering.currentDelegate();
        CountDownLatch release = new CountDownLatch(1);
        fallback.beforePoolOffer = () -> {
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        try {
            StoreNotAnsweringException refused = assertThrows(StoreNotAnsweringException.class, recovering::all);

            assertEquals(NOT_ANSWERING, refused.getMessage());
        } finally {
            release.countDown();
            fallback.beforePoolOffer = () -> { };
            recovering.close();
        }
    }
}
