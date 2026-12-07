package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 28hb-56 (K8): a hire's record in the runtime folder is read by the hire itself and by the leads above it, and by no other hire. The audit
 * of 2026-12-06 found every session allowed: a worker could read a neighbour's brief, and an auditor the reasoning of the hire it audits.
 */
class HireRecordsTest {

    @TempDir
    Path runtime;

    @Test
    @DisplayName("a worker's record is read by the worker, by its lead and by a caller that is no hire; a hire beside it is refused, and so is any hire for a folder with no manifest and for the runtime folder itself")
    void aRecordIsReadByItsHireAndTheLeadsAboveItOnly() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        Path record = Files.createDirectories(runtime.resolve("proposal-1-ab")).resolve("proposal.md");
        Files.writeString(record, "the record of the worker");
        Files.writeString(record.resolveSibling("manifest.json"), "{\"kind\":\"proposal\",\"plan\":\"k8-worker\"}");
        Path nobodys = Files.createDirectories(runtime.resolve("heap-dump-2-cd")).resolve("dump.txt");
        Files.writeString(nobodys, "an artifact with no manifest");
        CountDownLatch release = new CountDownLatch(1);
        List<Thread> threads = new ArrayList<>();
        // the lead, the worker under it, and a hire of another lead: each on a thread of its own, as the registry keys a hire by its thread
        for (String[] hire : new String[][] {{"chief-engineer", "k8-lead", "k8-main"}, {"developer", "k8-worker", "k8-lead"}, {"developer", "k8-sibling", "k8-other-lead"}}) {
            CountDownLatch registered = new CountDownLatch(1);
            Thread thread = new Thread(() -> {
                try (HireRegistry.Registration running = hires.begin(hire[0], "k8 " + hire[1], "", hire[2], Optional.empty())) {
                    hires.planOpened(hire[1]);
                    registered.countDown();
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException ended) {
                    Thread.currentThread().interrupt();
                }
            }, hire[1]);
            thread.start();
            threads.add(thread);
            assertTrue(registered.await(10, TimeUnit.SECONDS), hire[1] + " did not register");
        }
        try {
            Optional<Path> folder = Optional.of(runtime);
            assertAll(
                () -> assertTrue(HireRecords.readableBy(hires, folder, "k8-worker", record), "the worker was refused its own record"),
                () -> assertTrue(HireRecords.readableBy(hires, folder, "k8-lead", record), "the lead was refused the record of its hire"),
                () -> assertFalse(HireRecords.readableBy(hires, folder, "k8-sibling", record), "a hire of another lead read the record"),
                () -> assertTrue(HireRecords.readableBy(hires, folder, "a-persons-client", record), "CONTROL: a caller that is no hire was bounded"),
                () -> assertFalse(HireRecords.readableBy(hires, folder, "k8-lead", nobodys), "a hire read a folder that names no hire as its owner"),
                () -> assertFalse(HireRecords.readableBy(hires, folder, "k8-lead", runtime), "a hire read the runtime folder itself, every record at once"),
                () -> assertFalse(HireRecords.readableBy(hires, Optional.empty(), "k8-lead", record), "a hire read a record with no runtime folder known"));
        } finally {
            release.countDown();
            for (Thread thread : threads) {
                thread.join(10_000);
            }
        }
    }
}
