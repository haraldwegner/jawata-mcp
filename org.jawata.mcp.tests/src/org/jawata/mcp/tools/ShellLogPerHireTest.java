package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h z31: the shell writes a log per hire. Each command a hired worker hands to the shell leaves one line when it starts and one when it
 * ends, under the hire's plan id, in the folder named by the system property {@link ShellToolTest#HIRE_LOG_PROPERTY}.
 */
class ShellLogPerHireTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path dir;

    private final CountDownLatch end = new CountDownLatch(1);
    private final List<Thread> held = new ArrayList<>();

    @AfterEach
    void endTheHires() throws InterruptedException {
        end.countDown();
        for (Thread thread : held) {
            thread.join(5_000);
        }
    }

    @Test
    @DisplayName("28h z31: two hires write two files, each holding only its own commands")
    void twoHiresWriteTwoFiles(@TempDir Path logs) throws Exception {
        running("developer", "plan-z31-first");
        running("developer", "plan-z31-second");

        withLogFolder(logs, () -> {
            asCaller("plan-z31-first", command("echo first-only"));
            asCaller("plan-z31-second", command("echo second-only"));
        });

        Path first = logs.resolve("plan-z31-first.log");
        Path second = logs.resolve("plan-z31-second.log");
        assertAll(
            () -> assertTrue(Files.exists(first), "no log for the first hire in " + logs),
            () -> assertTrue(Files.exists(second), "no log for the second hire in " + logs),
            () -> assertTrue(Files.readString(first).contains("first-only"), "the first log lacks its command"),
            () -> assertFalse(Files.readString(first).contains("second-only"), "the first log holds the second hire's command"),
            () -> assertTrue(Files.readString(second).contains("second-only"), "the second log lacks its command"),
            () -> assertFalse(Files.readString(second).contains("first-only"), "the second log holds the first hire's command"));
    }

    @Test
    @DisplayName("28h z31: a command the shell refuses is logged as refused, with the reason")
    void aRefusedCommandIsLoggedAsRefused(@TempDir Path logs) throws Exception {
        running("developer", "plan-z31-refused");

        withLogFolder(logs, () -> asCaller("plan-z31-refused", command("echo x > Foo.java")));

        String text = Files.readString(logs.resolve("plan-z31-refused.log"));
        assertAll(
            () -> assertTrue(text.contains("refused"), "the refusal is not in the log: " + text),
            () -> assertTrue(text.contains("JAVA_BY_JAWATA"), "the reason of the refusal is not in the log: " + text),
            () -> assertTrue(text.contains("Foo.java"), "the refused command is not in the log: " + text));
    }

    @Test
    @DisplayName("28h z31: a caller that is not a hire writes no log file")
    void aCallerThatIsNotAHireWritesNoLog(@TempDir Path logs) {
        // CONTROL: this passes before the log exists; it pins that no log is written for a caller the registry does not hold as a hire
        withLogFolder(logs, () -> asCaller("z31-log-nobody-registered", command("echo hi")));

        String[] written = logs.toFile().list();
        assertEquals(0, written == null ? 0 : written.length, "a caller that is not a hire wrote a log: " + List.of(written == null ? new String[0] : written));
    }

    @Test
    @DisplayName("28h z31: a background command's start and its end share one job number in the hire's log")
    void aBackgroundStartAndEndShareOneJobNumber(@TempDir Path logs) throws Exception {
        running("developer", "plan-z31-background");

        withLogFolder(logs, () -> asCaller("plan-z31-background", background("exit 4")));

        Path log = logs.resolve("plan-z31-background.log");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while ((!Files.exists(log) || !Files.readString(log).contains("ended")) && System.nanoTime() < deadline) {
            Thread.sleep(100);
        }
        List<String> lines = Files.exists(log) ? Files.readAllLines(log) : List.of();
        assertEquals(2, lines.size(), "a background command is not logged once at its start and once at its end: " + lines);
        String startJob = jobOf(lines.get(0));
        String endJob = jobOf(lines.get(1));
        assertAll(
            () -> assertTrue(lines.get(0).contains("started"), lines.get(0)),
            () -> assertTrue(lines.get(1).contains("ended"), lines.get(1)),
            () -> assertEquals(startJob, endJob, "the start and the end carry different job numbers: " + lines));
    }

    @Test
    @DisplayName("FX-E3: a run of many tests refused for too little memory is logged as refused, with the code and the figures it refused on")
    void aRefusalForTooLittleMemoryIsLogged(@TempDir Path logs) throws Exception {
        running("tester", "plan-fxe3-memory");

        ToolResponse answer = withLogFolderAnswering(logs, () -> CallerIdentity.supplied("plan-fxe3-memory").speaking(
            () -> new ShellTool(() -> OptionalLong.of(10), java.util.Map.of()).execute(command("bash build/run-suite.sh"))));

        String text = Files.readString(logs.resolve("plan-fxe3-memory.log"));
        assertAll(
            () -> assertEquals("TOO_LITTLE_MEMORY", answer.getError().getCode()),
            () -> assertTrue(text.contains("refused"), "the refusal is not in the log: " + text),
            () -> assertTrue(text.contains("TOO_LITTLE_MEMORY"), "the refusal's code is not in the log: " + text),
            () -> assertTrue(text.contains("10 MB") && text.contains("1024 MB"), "the figures it refused on are not in the log: " + text),
            () -> assertTrue(text.contains("run-suite.sh"), "the refused command is not in the log: " + text));
    }

    private static ToolResponse withLogFolderAnswering(Path logs, java.util.function.Supplier<ToolResponse> body) {
        ToolResponse[] answer = new ToolResponse[1];
        withLogFolder(logs, () -> answer[0] = body.get());
        return answer[0];
    }

    private static String jobOf(String line) {
        int at = line.indexOf("job=");
        assertTrue(at >= 0, "no job number in " + line);
        int end = line.indexOf(' ', at);
        return end < 0 ? line.substring(at) : line.substring(at, end);
    }

    private static void withLogFolder(Path logs, Runnable body) {
        String before = System.getProperty(ShellToolTest.HIRE_LOG_PROPERTY);
        System.setProperty(ShellToolTest.HIRE_LOG_PROPERTY, logs.toString());
        try {
            body.run();
        } finally {
            if (before == null) {
                System.clearProperty(ShellToolTest.HIRE_LOG_PROPERTY);
            } else {
                System.setProperty(ShellToolTest.HIRE_LOG_PROPERTY, before);
            }
        }
    }

    private ToolResponse asCaller(String callerId, ObjectNode args) {
        return CallerIdentity.supplied(callerId).speaking(() -> new ShellTool(() -> OptionalLong.empty(), java.util.Map.of()).execute(args));
    }

    private ObjectNode command(String line) {
        return JSON.createObjectNode().put("command", line).put("folder", dir.toString());
    }

    private ObjectNode background(String line) {
        return command(line).put("background", true);
    }

    /** A hire of this seat the registry holds as running, with this plan id, until the test ends. */
    private void running(String seat, String planId) throws InterruptedException {
        CountDownLatch registered = new CountDownLatch(1);
        Thread thread = new Thread(() -> {
            try (HireRegistry.Registration hire = HireRegistry.shared().begin(seat, "z31 " + planId, "", "", Optional.empty())) {
                HireRegistry.shared().planOpened(planId);
                registered.countDown();
                end.await();
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        thread.setDaemon(true);
        held.add(thread);
        thread.start();
        assertTrue(registered.await(5, TimeUnit.SECONDS), "the " + seat + " hire did not register as running");
    }
}
