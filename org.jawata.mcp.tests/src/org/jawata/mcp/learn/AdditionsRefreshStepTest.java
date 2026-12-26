package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectSnapshot.RunBlock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 28i round 1.2, arch-2: the raw-document additions are counted by the step that brings the document in, {@code found} and the person's REFRESH
 * order, and by no reader. The snapshot is read here as the route reads it: an appended addition is not counted until the REFRESH order is given.
 */
class AdditionsRefreshStepTest {

    private static final RunBlock NO_CHAT = new RunBlock(null, false, "team");

    @TempDir
    Path folder;

    private final ProjectRecord record = recordAt(Instant.parse("2026-12-12T09:00:00Z"));

    private static ProjectRecord recordAt(Instant now) {
        PlanLedger ledger = new PlanLedger();
        return new ProjectRecord(ledger, ledger.getPlanRecordFile(), Clock.fixed(now, ZoneOffset.UTC));
    }

    /** A sprint entered through the nine-argument {@code found}, whose spec is signed on 2026-12-10 by its status line. */
    private Sprint found(String name, String rawPath) throws IOException {
        Path spec = folder.resolve("spec-" + name + ".md");
        Files.writeString(spec, "> **STATUS: signed 2026-12-10 at GATE 1.**\nline two\n");
        Answer entered = record.found(name, new ProjectRecord.Documents(rawPath, "", spec.toString(), "", ""), List.of(), List.of(), List.of(),
            List.of(), List.of(), List.of(), List.of());
        assertTrue(entered.applied(), "found: " + entered);
        Answer imported = record.importSprint(Channel.HOST, name);
        assertTrue(imported.applied(), "import: " + imported.reason());
        return record.sprint(name).orElseThrow();
    }

    private String rawWith(String name, String... days) throws IOException {
        StringBuilder text = new StringBuilder("# Raw\n## Appendix B\n");
        for (String day : days) {
            text.append("### ").append(day).append(", entry\n");
        }
        Path file = folder.resolve("raw-" + name + ".md");
        Files.writeString(file, text.toString());
        return file.toString();
    }

    private void appendRaw(String rawPath, String day) throws IOException {
        Files.writeString(Path.of(rawPath), "### " + day + ", appended\n", StandardOpenOption.APPEND);
    }

    /** The additions of a sprint as the snapshot the route answers shows them. */
    private int additionsInSnapshot(String name) {
        JsonNode snapshot = ProjectSnapshot.of(record, NO_CHAT);
        for (JsonNode row : snapshot.path("sprints")) {
            if (row.path("name").asText().equals(name)) {
                return row.path("additions").asInt(-1);
            }
        }
        throw new AssertionError("no sprint row named " + name + " in " + snapshot.path("sprints"));
    }

    @Test
    void anAdditionAppendedAfterFoundIsNotCountedByTheReaderUntilTheRefreshOrderIsGiven() throws IOException {
        String raw = rawWith("a", "2026-12-11");
        found("a", raw);
        appendRaw(raw, "2026-12-12");
        assertEquals(1, additionsInSnapshot("a"), "the first snapshot read counts the appended addition");
        assertEquals(1, additionsInSnapshot("a"), "the second snapshot read counts the appended addition");

        Answer given = record.giveOrder(Channel.HOST, "REFRESH", "");
        assertTrue(given.applied(), "give_order REFRESH: " + given.reason());
        assertEquals(2, additionsInSnapshot("a"), "the snapshot after the REFRESH order does not count the addition");
    }

    @Test
    void aSecondRefreshOrderWhileOneIsAskedStillAnswersAsBeforeAndRecounts() throws IOException {
        String raw = rawWith("b", "2026-12-11");
        found("b", raw);
        appendRaw(raw, "2026-12-12");
        assertTrue(record.giveOrder(Channel.HOST, "REFRESH", "").applied(), "the first REFRESH order");
        appendRaw(raw, "2026-12-13");

        Answer again = record.giveOrder(Channel.HOST, "REFRESH", "");
        assertTrue(again.applied(), "a second REFRESH while one is asked: " + again.reason());
        assertTrue(again.reason().startsWith("a refresh is already asked: order "), "the answer names the asked order: " + again.reason());
        assertEquals(3, additionsInSnapshot("b"), "the second give does not recount the additions");
    }

    @Test
    void foundCountsTheAdditionsThatExistWhenItRuns() throws IOException {
        String raw = rawWith("c", "2026-12-11", "2026-12-12");
        Path spec = folder.resolve("spec-c.md");
        Files.writeString(spec, "> **STATUS: signed 2026-12-10 at GATE 1.**\nline two\n");
        Answer entered = record.found("c", new ProjectRecord.Documents(raw, "", spec.toString(), "", ""), List.of(), List.of(), List.of(),
            List.of(), List.of(), List.of(), List.of());
        assertTrue(entered.applied(), "found: " + entered);
        assertEquals(2, record.rawAdditions(record.sprint("c").orElseThrow()), "found counts the additions that exist when it runs");
    }
}
