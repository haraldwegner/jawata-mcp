package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.RenameSymbolTool;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h-bugfixes H27 (d), his design of 2026-12-05: writers run side by side, each inside the files it claimed. A write outside them is
 * refused naming the claim, whether a jawata tool or the brain's own editor makes it; the hire's lead widens the claim, and only while no
 * other running hire holds the file. Each refusal has its control, the same write inside the claim, which goes through.
 */
class AHireWritesOnlyInsideItsClaimsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    /** A hire registered on a thread of its own (the registry keys a hire by its thread), holding its claims until closed. */
    private static final class Held implements AutoCloseable {
        private final CountDownLatch registered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final AtomicReference<Optional<String>> refused = new AtomicReference<>();
        private final Thread thread;

        Held(String planId, String leadId, List<String> claims) throws InterruptedException {
            thread = new Thread(() -> {
                try (HireRegistry.Registration hire = HireRegistry.shared().begin("developer", "h27d " + planId, "", leadId, Optional.empty())) {
                    HireRegistry.shared().planOpened(planId);
                    refused.set(hire.claim(claims));
                    registered.countDown();
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException ended) {
                    Thread.currentThread().interrupt();
                }
            }, "h27d-" + planId);
            thread.start();
            assertTrue(registered.await(10, TimeUnit.SECONDS), "the stand-in hire did not register");
        }

        @Override
        public void close() throws InterruptedException {
            release.countDown();
            thread.join(10_000);
        }
    }

    @Test
    void aWriteOutsideTheClaimsIsRefusedNamingTheClaim() throws Exception {
        try (Held hire = new Held("plan-h27d-a", "lead-h27d-a", List.of("/ws/app/src/a"))) {
            Optional<String> outside = HireRegistry.shared().writeRefusal("plan-h27d-a", List.of(Path.of("/ws/app/src/b/Theirs.java")));
            Optional<String> inside = HireRegistry.shared().writeRefusal("plan-h27d-a", List.of(Path.of("/ws/app/src/a/Mine.java")));
            Optional<String> noHire = HireRegistry.shared().writeRefusal("a-persons-client", List.of(Path.of("/ws/app/src/b/Theirs.java")));

            assertAll(
                () -> assertTrue(outside.isPresent(), "a write outside the claims went through"),
                () -> assertTrue(outside.orElse("").contains("/ws/app/src/a") && outside.orElse("").contains("widen"),
                    "the refusal does not name the claim and the way to widen it: " + outside),
                () -> assertTrue(inside.isEmpty(), "CONTROL: a write inside the claims was refused: " + inside),
                () -> assertTrue(noHire.isEmpty(), "CONTROL: a caller that is no hire was bounded: " + noHire));
        }
    }

    @Test
    void theLeadWidensTheClaimOnlyWhileNoOtherHireHoldsTheFile() throws Exception {
        try (Held hire = new Held("plan-h27d-b", "lead-h27d-b", List.of("/ws/app/src/a"));
                Held other = new Held("plan-h27d-other", "lead-h27d-other", List.of("/ws/app/src/c/Held.java"))) {
            Optional<String> byAStranger = HireRegistry.shared().widen("someone-else", "plan-h27d-b", List.of("/ws/app/src/b/Theirs.java"));
            Optional<String> overlapping = HireRegistry.shared().widen("lead-h27d-b", "plan-h27d-b", List.of("/ws/app/src/c/Held.java"));
            Optional<String> widened = HireRegistry.shared().widen("lead-h27d-b", "plan-h27d-b", List.of("/ws/app/src/b/Theirs.java"));
            Optional<String> afterwards = HireRegistry.shared().writeRefusal("plan-h27d-b", List.of(Path.of("/ws/app/src/b/Theirs.java")));

            assertAll(
                () -> assertTrue(byAStranger.isPresent(), "a caller that is not the hire's lead widened its claim"),
                () -> assertTrue(overlapping.orElse("").contains("plan-h27d-other"),
                    "a widening onto a file another running hire holds was not refused naming the holder: " + overlapping),
                () -> assertTrue(widened.isEmpty(), "CONTROL: the lead's widening onto a free file was refused: " + widened),
                () -> assertTrue(afterwards.isEmpty(), "the widened file is still refused: " + afterwards));
        }
    }

    @Test
    void theBrainsOwnEditorIsRefusedOutsideTheClaims() throws Exception {
        try (Held hire = new Held("plan-h27d-c", "lead-h27d-c", List.of("/ws/app/src/a"))) {
            Optional<String> outside = AcpBrainSession.outsideTheClaims(
                JSON.readTree("{\"kind\":\"edit\",\"title\":\"Edit\",\"rawInput\":{\"file_path\":\"/ws/app/src/b/Theirs.java\"}}"), "plan-h27d-c", null);
            Optional<String> relativeInside = AcpBrainSession.outsideTheClaims(
                JSON.readTree("{\"kind\":\"edit\",\"title\":\"Write\",\"rawInput\":{\"file_path\":\"src/a/Mine.java\"}}"), "plan-h27d-c",
                Path.of("/ws/app"));
            Optional<String> aRead = AcpBrainSession.outsideTheClaims(
                JSON.readTree("{\"kind\":\"read\",\"title\":\"Read\",\"rawInput\":{\"file_path\":\"/ws/app/src/b/Theirs.java\"}}"), "plan-h27d-c", null);

            assertAll(
                () -> assertTrue(outside.isPresent(), "the brain's own edit outside the claims was let through"),
                () -> assertTrue(relativeInside.isEmpty(), "CONTROL: an edit inside the claims, named relative to the brain's folder, was refused: "
                    + relativeInside),
                () -> assertTrue(aRead.isEmpty(), "CONTROL: a read was judged as a write: " + aRead));
        }
    }

    @Test
    void aWriteTheBrainMadeWithoutAskingIsCaughtWhenTheHireEnds() throws Exception {
        try (Held hire = new Held("plan-h27d-f", "lead-h27d-f", List.of("/ws/app/src/a"))) {
            List<String> outside = HiredRun.writesOutsideTheClaims("plan-h27d-f", List.of(
                new ToolCall("Edit", JSON.readTree("{\"file_path\":\"/ws/app/src/b/Theirs.java\"}")),
                new ToolCall("Write", JSON.readTree("{\"file_path\":\"src/a/Mine.java\"}")),
                new ToolCall("Read", JSON.readTree("{\"file_path\":\"/ws/app/src/c/Read.java\"}"))), Path.of("/ws/app"));

            assertAll(
                () -> assertTrue(outside.size() == 1 && outside.get(0).contains("/ws/app/src/b/Theirs.java"),
                    "the edit outside the claims was not named, or a write inside them or a read was: " + outside));
        }
    }

    @Test
    void aJawataRefactoringOutsideTheClaimsWritesNothing() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        Path root = service.getProjectRoot().toAbsolutePath().normalize();
        Path calculator = root.resolve("src/main/java/com/example/Calculator.java");
        String before = Files.readString(calculator);
        String elsewhere = root.resolve("pom.xml").toString().replace('\\', '/');
        String sources = root.resolve("src").toString().replace('\\', '/');

        ToolResponse refused;
        ToolResponse allowed;
        try (Held hire = new Held("plan-h27d-d", "lead-h27d-d", List.of(elsewhere))) {
            refused = CallerIdentity.supplied("plan-h27d-d").speaking(() -> rename(service, "times"));
        }
        String afterRefusal = Files.readString(calculator);
        try (Held hire = new Held("plan-h27d-e", "lead-h27d-e", List.of(sources))) {
            allowed = CallerIdentity.supplied("plan-h27d-e").speaking(() -> rename(service, "times"));
        }

        assertAll(
            () -> assertFalse(refused.isSuccess(), "a rename outside the hire's claims was applied"),
            () -> assertTrue(String.valueOf(refused.getError()).contains("outside the files this hire claimed"),
                "the refusal does not say why: " + refused.getError()),
            () -> assertTrue(afterRefusal.equals(before), "the refused rename wrote the file"),
            () -> assertTrue(allowed.isSuccess(), "CONTROL: the rename inside the claims was refused: " + allowed.getError()));
    }

    private static ToolResponse rename(JdtServiceImpl service, String newName) {
        ObjectNode args = JSON.createObjectNode();
        args.put("symbol", "com.example.Calculator#multiply");
        args.put("newName", newName);
        return new RenameSymbolTool(() -> service, new RefactoringChangeCache(), () -> null).execute(args);
    }
}
