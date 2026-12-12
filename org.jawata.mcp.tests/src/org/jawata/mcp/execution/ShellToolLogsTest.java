package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ShellTool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * FX-E3 (the audit of 2d): a hire's shell log that cannot be written is not swallowed. The log that failed cannot carry its own
 * failure, so the reason goes to the engine's own log (java.util.logging, as {@code HireRegistry#tellOne} does for a listener that
 * failed), and the command is still run and answered.
 */
class ShellToolLogsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String HIRE_LOG_PROPERTY = "jawata.hire.shell.log";

    @TempDir
    Path dir;

    private final CountDownLatch end = new CountDownLatch(1);
    private Thread held;

    @AfterEach
    void endTheHire() throws InterruptedException {
        end.countDown();
        if (held != null) {
            held.join(5_000);
        }
    }

    @Test
    @DisplayName("FX-E3: a log write that fails leaves a line in the engine's log carrying the failure's reason, and the command is still answered")
    void aLogWriteThatFailsLeavesALineWithItsReason() throws Exception {
        // a regular file where the hire's log folder should be: creating the folder fails
        Path notAFolder = Files.writeString(dir.resolve("not-a-folder"), "x");
        running("developer", "plan-fxe3-logfails");
        Logger engine = Logger.getLogger(ShellTool.class.getName());
        List<LogRecord> seen = new CopyOnWriteArrayList<>();
        Handler listening = new Handler() {
            @Override
            public void publish(LogRecord record) {
                seen.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Level before = engine.getLevel();
        engine.addHandler(listening);
        engine.setLevel(Level.ALL);
        String property = System.getProperty(HIRE_LOG_PROPERTY);
        System.setProperty(HIRE_LOG_PROPERTY, notAFolder.toString());
        ToolResponse answer;
        try {
            answer = CallerIdentity.supplied("plan-fxe3-logfails").speaking(() -> new ShellTool().execute(command("exit 0")));
        } finally {
            if (property == null) {
                System.clearProperty(HIRE_LOG_PROPERTY);
            } else {
                System.setProperty(HIRE_LOG_PROPERTY, property);
            }
            engine.removeHandler(listening);
            engine.setLevel(before);
        }

        boolean reasonLogged = seen.stream().anyMatch(record -> record.getLevel().intValue() >= Level.WARNING.intValue()
            && record.getMessage().contains("plan-fxe3-logfails")
            && record.getMessage().contains(notAFolder.toString())
            && record.getMessage().contains("could not be written"));
        assertTrue(answer.isSuccess(), "a log that cannot be written stopped the command");
        assertTrue(reasonLogged, "no line in the engine's log names the plan, the place and the reason: "
            + seen.stream().map(LogRecord::getMessage).toList());
        assertEquals(Integer.valueOf(0), ((java.util.Map<?, ?>) answer.getData()).get("exitCode"));
    }

    private ObjectNode command(String line) {
        return JSON.createObjectNode().put("command", line).put("folder", dir.toString());
    }

    /** A hire of this seat the registry holds as running, with this plan id, until the test ends. */
    private void running(String seat, String planId) throws InterruptedException {
        CountDownLatch registered = new CountDownLatch(1);
        held = new Thread(() -> {
            try (HireRegistry.Registration hire = HireRegistry.shared().begin(seat, "fxe3 " + planId, "", "", Optional.empty())) {
                HireRegistry.shared().planOpened(planId);
                registered.countDown();
                end.await();
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        held.setDaemon(true);
        held.start();
        assertTrue(registered.await(5, TimeUnit.SECONDS), "the " + seat + " hire did not register as running");
    }
}
