package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/** 1.4c-1 instruction 1: the record tells a listener, once and after the file is saved, of each change it saves. */
class ProjectRecordChangedEventTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    private String fileText(Path file) throws IOException {
        return Files.readString(file);
    }

    @Test
    @DisplayName("a listener hears addSprint, addStage, mark, a plan attached and a plan advanced, each once, and after the file was saved")
    void aListenerHearsEachChangeOnceAfterTheSave() throws IOException {
        Path file = scratch.resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        List<String> heard = new ArrayList<>();
        record.onChanged(() -> {
            try {
                heard.add(fileText(file));
            } catch (IOException unreadable) {
                heard.add("unreadable: " + unreadable);
            }
        });
        PlanId plan = record.ledger().openSprint("work", "", List.of(new PlannedStep("A", "compile_workspace", JSON.createObjectNode(), null, false, false)));
        heard.clear();

        Map<String, Runnable> changes = new LinkedHashMap<>();
        changes.put("addSprint", () -> record.addSprint("28j"));
        changes.put("addStage", () -> record.sprint("28j").orElseThrow().addStage("1.4", "", "T", "from the plan", "", false, ""));
        changes.put("mark", () -> record.sprint("28j").orElseThrow().mark(Channel.HOST, "1.4"));
        changes.put("attach", () -> record.attach(plan, "28j", "1.4"));
        changes.put("advance", () -> record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true)));

        for (Map.Entry<String, Runnable> change : changes.entrySet()) {
            String before = fileText(file);
            heard.clear();

            change.getValue().run();

            assertEquals(1, heard.size(), change.getKey() + " is heard once: " + heard.size());
            assertNotEquals(before, heard.get(0), change.getKey() + ": the file the listener reads already holds the change");
            assertEquals(fileText(file), heard.get(0), change.getKey() + ": nothing is saved after the listener heard it");
        }
    }

    @Test
    @DisplayName("a listener that was removed hears nothing, and another one still does")
    void aRemovedListenerHearsNothing() {
        ProjectRecord record = ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null);
        AtomicInteger removed = new AtomicInteger();
        AtomicInteger kept = new AtomicInteger();
        Runnable remove = record.onChanged(removed::incrementAndGet);
        record.onChanged(kept::incrementAndGet);
        record.addSprint("first");
        assertEquals(1, removed.get());

        remove.run();
        record.addSprint("second");

        assertEquals(1, removed.get(), "a removed listener hears nothing more");
        assertEquals(2, kept.get(), "the other listener hears both");
    }

    @Test
    @DisplayName("a listener that throws neither stops the next listener nor undoes the change")
    void aThrowingListenerStopsNothingAndUndoesNothing() {
        ProjectRecord record = ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null);
        AtomicInteger second = new AtomicInteger();
        record.onChanged(() -> {
            throw new IllegalStateException("a listener that fails");
        });
        record.onChanged(second::incrementAndGet);

        record.addSprint("28j");

        assertEquals(1, second.get(), "the listener after the failing one is still told");
        assertTrue(record.sprint("28j").isPresent(), "the change stays");
    }
}
